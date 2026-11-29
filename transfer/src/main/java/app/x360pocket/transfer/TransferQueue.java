package app.x360pocket.transfer;

import java.io.Closeable;
import java.io.FilterInputStream;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Fila de transferências entre endpoints. O padrão é um trabalho por vez, em ordem de chegada.
 *
 * <ul>
 *   <li>Pastas inteiras: o trabalho é expandido em arquivos (planejamento) e as pastas vazias são criadas.</li>
 *   <li>Grava em "nome.x360part" e só renomeia ao terminar e conferir; o nome final nunca fica com conteúdo parcial.</li>
 *   <li>Retomada: um parcial menor que o arquivo é continuado (REST/seek); se o lado não retomar, recomeça do zero.</li>
 *   <li>Falha de rede (TRANSIENT): reconecta e retoma, com espera crescente, até {@code maxRetries}.</li>
 *   <li>Nunca sobrescreve sem {@link ConflictPolicy#OVERWRITE}; reexecutar uma pasta pula o que já está completo.</li>
 *   <li>Pausar mantém o parcial; cancelar apaga o parcial do arquivo em andamento.</li>
 * </ul>
 */
public final class TransferQueue implements Closeable {
    public interface Sleeper { void sleep(long millis) throws InterruptedException; }

    public static final class Config {
        public final int maxRetries;
        public final long backoffMs;
        public final Sleeper sleeper;
        public final String partSuffix = ".x360part";
        public final long progressIntervalMs = 150;

        public Config(int maxRetries, long backoffMs, Sleeper sleeper) {
            this.maxRetries = maxRetries;
            this.backoffMs = backoffMs;
            this.sleeper = sleeper;
        }

        public static Config defaults() { return new Config(3, 1500, Thread::sleep); }
    }

    private interface IoAction { void run() throws IOException; }

    private static final class Item {
        final String rel;
        final String srcPath;
        final String dstPath;
        long size;
        ItemState state = ItemState.PENDING;
        long done;
        int retries;
        VerificationLevel verification;
        String message;
        TransferException.Kind errorKind;
        String writePath;
        boolean noResume;

        Item(String rel, String srcPath, String dstPath, long size) {
            this.rel = rel;
            this.srcPath = srcPath;
            this.dstPath = dstPath;
            this.size = size;
        }
    }

    private static final class Job {
        final long id;
        final JobSpec spec;
        JobState state = JobState.QUEUED;
        String message;
        List<Item> items;
        List<String> dirs;
        boolean dirsCreated;
        final List<String> warnings = new ArrayList<>();
        volatile boolean cancelRequested;
        volatile boolean pauseRequested;
        String current;
        long lastEmitNanos;
        long sampleNanos;
        long sampleBytes;
        long bytesPerSecond;

        Job(long id, JobSpec spec) {
            this.id = id;
            this.spec = spec;
        }
    }

    private final Object lock = new Object();
    private final Config cfg;
    private final TransferListener listener;
    private final Map<Long, Job> jobs = new LinkedHashMap<>();
    private final Deque<Job> pending = new ArrayDeque<>();
    private final List<Job> running = new ArrayList<>();
    private final List<Thread> workers = new ArrayList<>();
    private int parallelism;
    private volatile boolean closed;
    private long nextId = 1;

    public TransferQueue(Config cfg, TransferListener listener) {
        this.cfg = cfg == null ? Config.defaults() : cfg;
        this.listener = listener == null ? TransferListener.NONE : listener;
        setParallelism(1);
    }

    public void setParallelism(int limit) {
        if (limit < 1 || limit > 4) throw new IllegalArgumentException("Use entre 1 e 4 transferências.");
        synchronized (lock) {
            if (closed) return;
            parallelism = limit;
            while (workers.size() < limit) {
                Thread worker = new Thread(this::loop, "x360-transfer-" + (workers.size() + 1));
                worker.setDaemon(true);
                workers.add(worker);
                worker.start();
            }
            lock.notifyAll();
        }
    }

    // ---------------- API ----------------

    public long submit(JobSpec spec) {
        return submit(spec, false);
    }

    public long submitPaused(JobSpec spec) {
        return submit(spec, true);
    }

    private long submit(JobSpec spec, boolean paused) {
        Job job;
        synchronized (lock) {
            if (closed) throw new IllegalStateException("fila encerrada");
            job = new Job(nextId++, spec);
            jobs.put(job.id, job);
            if (paused) {
                job.pauseRequested = true;
                job.state = JobState.PAUSED;
                job.message = "Transferência recuperada. Retome para continuar.";
            } else {
                pending.addLast(job);
            }
            lock.notifyAll();
        }
        emit(job, true);
        return job.id;
    }

    public boolean cancel(long id) {
        Job job;
        boolean cleanup = false;
        synchronized (lock) {
            job = jobs.get(id);
            if (job == null || job.state.isTerminal()) return false;
            job.cancelRequested = true;
            if ((job.state == JobState.QUEUED || job.state == JobState.PAUSED) && !running.contains(job)) {
                pending.remove(job);
                job.state = JobState.CANCELLED;
                job.message = "Cancelado antes de continuar.";
                if (job.items != null) {
                    for (Item it : job.items) if (it.state == ItemState.PENDING) it.state = ItemState.CANCELLED;
                }
                if (running.stream().noneMatch(other -> conflicts(job.spec, other.spec))) {
                    running.add(job);
                    cleanup = true;
                }
                lock.notifyAll();
            }
        }
        if (cleanup) {
            try { cleanupParts(job); }
            finally { release(job); }
        }
        emit(job, true);
        return true;
    }

    public boolean pause(long id) {
        Job job;
        synchronized (lock) {
            job = jobs.get(id);
            if (job == null || job.state.isTerminal() || job.state == JobState.PAUSED) return false;
            job.pauseRequested = true;
            if (job.state == JobState.QUEUED && !running.contains(job)) {
                pending.remove(job);
                job.state = JobState.PAUSED;
                job.message = "Pausado.";
                lock.notifyAll();
            }
        }
        emit(job, true);
        return true;
    }

    public boolean resume(long id) {
        Job job;
        synchronized (lock) {
            job = jobs.get(id);
            if (job == null || job.state != JobState.PAUSED || closed) return false;
            job.pauseRequested = false;
            job.state = JobState.QUEUED;
            job.message = null;
            pending.addLast(job);
            lock.notifyAll();
        }
        emit(job, true);
        return true;
    }

    /** Recoloca na fila os arquivos que falharam (o parcial de falhas de rede é retomado). */
    public boolean retryFailed(long id) {
        Job job;
        synchronized (lock) {
            job = jobs.get(id);
            if (job == null || closed) return false;
            boolean planFailed = job.state == JobState.FAILED && (job.items == null || !job.dirsCreated);
            boolean anyFailed = false;
            if (job.items != null) {
                for (Item it : job.items) {
                    // nomes inseguros nunca são reprocessados: tentar de novo não os torna seguros
                    if (it.state == ItemState.FAILED && it.errorKind != TransferException.Kind.UNSAFE_NAME) anyFailed = true;
                }
            }
            if (!(job.state == JobState.COMPLETED_WITH_ERRORS || job.state == JobState.FAILED)
                    || !(anyFailed || planFailed)) {
                return false;
            }
            if (job.items != null) {
                for (Item it : job.items) {
                    if (it.state == ItemState.FAILED && it.errorKind != TransferException.Kind.UNSAFE_NAME) {
                        it.state = ItemState.PENDING;
                        it.retries = 0;
                        it.noResume = false;
                        it.message = null;
                        it.errorKind = null;
                    }
                }
            }
            job.cancelRequested = false;
            job.pauseRequested = false;
            job.state = JobState.QUEUED;
            job.message = null;
            pending.addLast(job);
            lock.notifyAll();
        }
        emit(job, true);
        return true;
    }

    /** Restores an interrupted job as paused and keeps completed and failed items intact. */
    public long restore(JobSpec spec, TransferCheckpoint saved) {
        synchronized (lock) {
            if (closed) throw new IllegalStateException("fila encerrada");
            Job job = new Job(nextId++, spec);
            job.state = saved.state().isTerminal() ? saved.state() : JobState.PAUSED;
            job.pauseRequested = job.state == JobState.PAUSED;
            job.message = job.pauseRequested ? "Transferência recuperada. Retome para continuar." : saved.message();
            job.warnings.addAll(saved.warnings());
            if (saved.dirs() != null) {
                job.dirs = new ArrayList<>(saved.dirs());
                job.items = new ArrayList<>();
                for (TransferCheckpoint.File item : saved.items()) {
                    Item restored = new Item(item.relative(), item.source(), item.destination(), item.size());
                    restored.state = item.state() == ItemState.RUNNING ? ItemState.PENDING : item.state();
                    restored.done = item.done();
                    restored.verification = item.verification();
                    restored.message = item.message();
                    restored.errorKind = item.error();
                    restored.writePath = item.partial();
                    job.items.add(restored);
                }
            }
            jobs.put(job.id, job);
            return job.id;
        }
    }

    public TransferCheckpoint checkpoint(long id) {
        synchronized (lock) {
            Job job = jobs.get(id);
            if (job == null) return null;
            List<TransferCheckpoint.File> items = new ArrayList<>();
            if (job.items != null) {
                for (Item item : job.items) {
                    items.add(new TransferCheckpoint.File(item.rel, item.srcPath, item.dstPath, item.size,
                            item.state, item.done, item.verification, item.message, item.errorKind, item.writePath));
                }
            }
            return new TransferCheckpoint(job.state, job.message, new ArrayList<>(job.warnings),
                    job.dirs == null ? null : new ArrayList<>(job.dirs), items);
        }
    }

    public JobSnapshot snapshot(long id) {
        synchronized (lock) {
            Job job = jobs.get(id);
            return job == null ? null : snapshotLocked(job, true);
        }
    }

    public List<JobSnapshot> snapshots() {
        synchronized (lock) {
            List<JobSnapshot> out = new ArrayList<>();
            for (Job j : jobs.values()) out.add(snapshotLocked(j, false));
            return out;
        }
    }

    /** Espera a fila ficar ociosa (nada rodando nem pendente). Pensado para testes. */
    public boolean awaitIdle(long timeoutMs) throws InterruptedException {
        long end = System.currentTimeMillis() + timeoutMs;
        synchronized (lock) {
            while (!pending.isEmpty() || !running.isEmpty()) {
                long left = end - System.currentTimeMillis();
                if (left <= 0) return false;
                lock.wait(left);
            }
            return true;
        }
    }

    @Override
    public void close() {
        synchronized (lock) {
            closed = true;
            lock.notifyAll();
        }
        for (Thread worker : workers) worker.interrupt();
        try {
            long deadline = System.nanoTime() + 3_000_000_000L;
            for (Thread worker : workers) worker.join(Math.max(1, (deadline - System.nanoTime()) / 1_000_000));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // ---------------- thread da fila ----------------

    private void loop() {
        while (true) {
            Job job = null;
            synchronized (lock) {
                while (!closed && (job = nextCompatible()) == null) {
                    try {
                        lock.wait();
                    } catch (InterruptedException e) {
                        if (closed) return;
                    }
                }
                if (closed) return;
                pending.remove(job);
                running.add(job);
            }
            try {
                process(job);
            } catch (Throwable t) {
                failJob(job, "Erro inesperado: " + t);
            } finally {
                release(job);
            }
        }
    }

    private void release(Job job) {
        synchronized (lock) {
            running.remove(job);
            lock.notifyAll();
        }
    }

    private Job nextCompatible() {
        Job first = pending.peekFirst();
        if (first == null || running.size() >= parallelism) return null;
        return running.stream().noneMatch(active -> conflicts(first.spec, active.spec)) ? first : null;
    }

    private static boolean conflicts(JobSpec a, JobSpec b) {
        return a.src == b.src || overlaps(a.dst, b.dst) || overlaps(a.dst, b.src) || overlaps(a.src, b.dst);
    }

    private static boolean overlaps(Endpoint a, Endpoint b) {
        String first = a.concurrencyRoot();
        String second = b.concurrencyRoot();
        if (first == null || second == null || first.equals(second)) return true;
        return first.startsWith(second.endsWith("/") ? second : second + "/")
                || second.startsWith(first.endsWith("/") ? first : first + "/");
    }

    private boolean stop(Job job) {
        return job.cancelRequested || job.pauseRequested || closed;
    }

    private void process(Job job) {
        JobSpec s = job.spec;
        if (stop(job)) {
            finish(job);
            return;
        }
        s.src.refresh();
        s.dst.refresh();
        if (job.items == null) {
            setState(job, JobState.PLANNING, "Listando a origem...");
            TransferPlanner.Plan plan;
            try {
                TransferPlanner.Plan[] result = new TransferPlanner.Plan[1];
                runWithRetry(job, null, () -> result[0] =
                        TransferPlanner.plan(s.src, s.srcPath, s.dstPath, () -> stop(job)));
                plan = result[0];
            } catch (IOException | RuntimeException e) {
                if (isCancel(e)) {
                    finish(job);
                } else {
                    failJob(job, "Não foi possível listar a origem: " + msg(e));
                }
                return;
            }
            synchronized (lock) {
                List<Item> items = new ArrayList<>();
                for (TransferPlanner.PlannedItem p : plan.items) {
                    Item it = new Item(p.rel, p.srcPath, p.dstPath, p.size);
                    if (p.error != null) {
                        it.state = ItemState.FAILED;
                        it.message = p.error;
                        it.errorKind = p.errorKind;
                    }
                    items.add(it);
                }
                job.items = items;
                job.dirs = plan.dirs;
                job.warnings.addAll(plan.warnings);
            }
        }
        setState(job, JobState.RUNNING, null);
        if (!job.dirsCreated) {
            try {
                runWithRetry(job, null, () -> {
                    for (String d : job.dirs) s.dst.mkdirs(PathUtil.join(s.dstPath, d));
                });
                job.dirsCreated = true;
            } catch (IOException | RuntimeException e) {
                if (isCancel(e)) {
                    finish(job);
                } else {
                    failJob(job, "Não foi possível criar as pastas de destino: " + msg(e));
                }
                return;
            }
        }
        List<Item> snapshot;
        synchronized (lock) {
            snapshot = new ArrayList<>(job.items);
        }
        for (Item it : snapshot) {
            if (it.state != ItemState.PENDING) continue;
            if (stop(job)) break;
            runItem(job, it);
        }
        finish(job);
    }

    private void runItem(Job job, Item it) {
        JobSpec s = job.spec;
        synchronized (lock) {
            it.state = ItemState.RUNNING;
            it.message = null;
            it.errorKind = null;
            job.current = it.rel;
            job.sampleNanos = 0;
            job.bytesPerSecond = 0;
        }
        emit(job, true);
        try {
            runWithRetry(job, it, () -> transferItem(job, it));
        } catch (TransferException e) {
            if (e.kind() == TransferException.Kind.CANCELLED) {
                if (job.cancelRequested) {
                    deleteQuietly(job, it.writePath);
                    synchronized (lock) {
                        it.state = ItemState.CANCELLED;
                        it.message = "Cancelado.";
                    }
                } else {
                    synchronized (lock) {
                        it.state = ItemState.PENDING; // pausa: o parcial fica para retomar
                        it.message = "Pausado; o parcial será retomado.";
                    }
                }
            } else {
                synchronized (lock) {
                    it.state = ItemState.FAILED;
                    it.errorKind = e.kind();
                    it.message = e.isRetryable()
                            ? e.getMessage() + " (após " + it.retries + " nova(s) tentativa(s); o parcial foi mantido para retomar)"
                            : e.getMessage();
                }
            }
        } catch (IOException | RuntimeException e) {
            synchronized (lock) {
                it.state = ItemState.FAILED;
                it.errorKind = TransferException.Kind.PERMANENT;
                it.message = msg(e);
            }
        }
        synchronized (lock) {
            job.current = null;
        }
        emit(job, true);
    }

    private void runWithRetry(Job job, Item it, IoAction action) throws IOException {
        int attempt = 0;
        while (true) {
            try {
                action.run();
                return;
            } catch (TransferException e) {
                if (!e.isRetryable() || attempt >= cfg.maxRetries || stop(job)) throw e;
                attempt++;
                if (it != null) {
                    synchronized (lock) {
                        it.retries = attempt;
                        it.message = "Conexão instável: " + e.getMessage() + " Tentativa " + attempt + " de " + cfg.maxRetries + ".";
                    }
                    emit(job, true);
                }
                try {
                    cfg.sleeper.sleep(cfg.backoffMs * (1L << Math.min(attempt - 1, 10)));
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw new TransferException(TransferException.Kind.CANCELLED, "Interrompido.");
                }
                if (stop(job)) throw new TransferException(TransferException.Kind.CANCELLED, "Interrompido.");
                try {
                    job.spec.src.reconnect();
                    job.spec.dst.reconnect();
                } catch (TransferException r) {
                    if (!r.isRetryable()) throw r; // transitória: a próxima tentativa falhará de novo e conta
                }
            }
        }
    }

    // ---------------- um arquivo ----------------

    private void transferItem(Job job, Item it) throws IOException {
        JobSpec s = job.spec;
        synchronized (lock) {
            job.sampleNanos = 0;
            job.bytesPerSecond = 0;
        }
        EntryInfo si = s.src.stat(it.srcPath);
        if (si == null) {
            throw new TransferException(TransferException.Kind.NOT_FOUND, "A origem sumiu: " + it.srcPath);
        }
        if (si.isDirectory()) {
            throw new TransferException(TransferException.Kind.PERMANENT, "A origem virou uma pasta: " + it.srcPath);
        }
        long total = si.size();
        if (total < 0) {
            throw new TransferException(TransferException.Kind.PERMANENT, "Tamanho da origem desconhecido: " + it.srcPath);
        }
        synchronized (lock) {
            it.size = total;
        }
        EntryInfo existing = s.dst.stat(it.dstPath);
        boolean overwrite = false;
        if (existing != null) {
            if (existing.isDirectory()) {
                throw new TransferException(TransferException.Kind.ALREADY_EXISTS,
                        "No destino existe uma pasta com o nome deste arquivo.");
            }
            switch (s.conflict) {
                case SKIP_SAME_SIZE:
                    if (existing.size() == total) {
                        synchronized (lock) {
                            it.state = ItemState.SKIPPED;
                            it.done = total;
                            it.message = "Já existe com o mesmo tamanho (o conteúdo não foi comparado).";
                        }
                        return;
                    }
                    throw new TransferException(TransferException.Kind.ALREADY_EXISTS,
                            "Já existe no destino com tamanho diferente (" + existing.size() + " em vez de " + total
                                    + "). Nada foi sobrescrito.");
                case FAIL:
                    throw new TransferException(TransferException.Kind.ALREADY_EXISTS,
                            "Já existe no destino. Nada foi sobrescrito.");
                default:
                    overwrite = true;
            }
        }
        String write = s.useTempFile ? it.dstPath + cfg.partSuffix : it.dstPath;
        synchronized (lock) {
            it.writePath = write;
        }
        if (!s.useTempFile && overwrite) {
            s.dst.delete(it.dstPath);
        }
        long offset = 0;
        if (s.useTempFile) {
            EntryInfo part = s.dst.stat(write);
            if (part != null) {
                boolean canResume = !it.noResume && !part.isDirectory() && part.size() > 0 && part.size() < total
                        && s.src.supportsResumeRead() && s.dst.supportsResumeWrite();
                if (canResume) {
                    offset = part.size();
                } else {
                    s.dst.delete(write); // parcial inútil (maior/igual ao arquivo, ou lado sem retomada)
                }
            }
        }
        s.dst.mkdirs(PathUtil.parent(it.dstPath));
        synchronized (lock) {
            it.done = offset;
        }
        try {
            try {
                copyBytes(job, it, write, offset, total);
            } catch (TransferException e) {
                if (e.kind() == TransferException.Kind.RESUME_UNSUPPORTED && offset > 0) {
                    it.noResume = true;
                    s.dst.delete(write);
                    synchronized (lock) {
                        it.done = 0;
                        it.message = "Retomada não suportada; recomeçando o arquivo do início.";
                    }
                    copyBytes(job, it, write, 0, total);
                } else {
                    throw e;
                }
            }
            long got = s.dst.size(write);
            VerificationLevel level;
            if (got < 0) {
                level = VerificationLevel.UNVERIFIED;
            } else if (got != total) {
                throw new TransferException(TransferException.Kind.VERIFICATION_FAILED,
                        "Tamanho no destino (" + got + ") difere do esperado (" + total + ").");
            } else {
                level = VerificationLevel.SIZE_MATCHED;
            }
            String note = null;
            if (s.verify == VerifyMode.HASH) {
                if (s.src.canPull() && s.dst.canPull()) {
                    if (!sha256(s.src, it.srcPath).equals(sha256(s.dst, write))) {
                        throw new TransferException(TransferException.Kind.VERIFICATION_FAILED,
                                "O conteúdo gravado difere do original (SHA-256).");
                    }
                    level = VerificationLevel.HASH_MATCHED;
                } else {
                    note = "Hash indisponível para este par de armazenamentos; conferido só pelo tamanho.";
                }
            }
            if (s.useTempFile) {
                if (overwrite) s.dst.delete(it.dstPath);
                s.dst.rename(write, it.dstPath);
            }
            synchronized (lock) {
                it.state = ItemState.DONE;
                it.done = total;
                it.verification = level;
                it.message = note;
            }
        } catch (IOException | RuntimeException e) {
            boolean keep = e instanceof TransferException
                    && (((TransferException) e).kind() == TransferException.Kind.TRANSIENT
                    || ((TransferException) e).kind() == TransferException.Kind.CANCELLED);
            if (!keep) deleteQuietly(job, write);
            throw e;
        }
    }

    private void copyBytes(Job job, Item it, String write, long offset, long total) throws IOException {
        JobSpec s = job.spec;
        TransferProgress prog = new TransferProgress() {
            @Override public void onBytes(long done, long t) {
                synchronized (lock) {
                    it.done = done;
                    long now = System.nanoTime();
                    if (job.sampleNanos == 0) {
                        job.sampleBytes = done;
                        job.sampleNanos = now;
                    } else if (now - job.sampleNanos >= 500_000_000L) {
                        job.bytesPerSecond = (long) ((done - job.sampleBytes) * 1e9 / (now - job.sampleNanos));
                        job.sampleBytes = done;
                        job.sampleNanos = now;
                    }
                }
                emit(job, false);
            }

            @Override public boolean isCancelled() { return stop(job); }
        };
        if (s.src.canPull()) {
            Guard.In in = new Guard.In(s.src.openRead(it.srcPath, offset));
            try {
                s.dst.writeFrom(write, offset, in, total, prog);
            } catch (IOException e) {
                throw Guard.reclassify(e, in.error, null);
            } finally {
                closeQuietly(in);
            }
        } else if (s.dst.canPushStream()) {
            Guard.Out out = new Guard.Out(s.dst.openWrite(write, offset));
            boolean ok = false;
            try {
                s.src.readTo(it.srcPath, offset, out, prog);
                out.close();
                ok = true;
            } catch (IOException e) {
                throw Guard.reclassify(e, null, out.error);
            } finally {
                if (!ok) closeQuietly(out);
            }
        } else {
            throw new TransferException(TransferException.Kind.UNSUPPORTED,
                    "Ainda não há como copiar de " + s.src.label() + " para " + s.dst.label()
                            + " (nenhum dos dois lados permite fluxo direto).");
        }
    }

    private static String sha256(Endpoint e, String path) throws IOException {
        try (InputStream in = e.openRead(path, 0)) {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[Pump.CHUNK];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
            return Arrays.toString(md.digest());
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    // ---------------- estado, limpeza e notificações ----------------

    private void finish(Job job) {
        List<Item> toClean = new ArrayList<>();
        synchronized (lock) {
            if (job.cancelRequested) {
                job.state = JobState.CANCELLED;
                job.message = "Cancelado.";
                if (job.items != null) {
                    for (Item it : job.items) {
                        if (it.state == ItemState.PENDING) {
                            it.state = ItemState.CANCELLED;
                            toClean.add(it);
                        }
                    }
                }
            } else if (job.pauseRequested || closed) {
                job.state = JobState.PAUSED;
                job.message = closed ? "Fila encerrada; retome depois." : "Pausado.";
            } else {
                int done = 0;
                int skipped = 0;
                int failed = 0;
                for (Item it : job.items) {
                    if (it.state == ItemState.DONE) done++;
                    else if (it.state == ItemState.SKIPPED) skipped++;
                    else if (it.state == ItemState.FAILED) failed++;
                }
                boolean errors = failed > 0 || !job.warnings.isEmpty();
                job.state = errors ? JobState.COMPLETED_WITH_ERRORS : JobState.COMPLETED;
                job.message = done + " copiado(s), " + skipped + " já existente(s), " + failed + " com falha"
                        + (job.warnings.isEmpty() ? "." : "; " + job.warnings.size() + " aviso(s) na listagem.");
            }
            job.current = null;
            lock.notifyAll();
        }
        for (Item it : toClean) deleteQuietly(job, it.writePath);
        emit(job, true);
    }

    private void failJob(Job job, String message) {
        synchronized (lock) {
            job.state = JobState.FAILED;
            job.message = message;
            job.current = null;
            lock.notifyAll();
        }
        emit(job, true);
    }

    private void setState(Job job, JobState st, String message) {
        synchronized (lock) {
            job.state = st;
            job.message = message;
        }
        emit(job, true);
    }

    private void cleanupParts(Job job) {
        if (job.items == null) return;
        List<String> paths = new ArrayList<>();
        synchronized (lock) {
            for (Item it : job.items) if (it.writePath != null && it.state != ItemState.DONE) paths.add(it.writePath);
        }
        for (String p : paths) deleteQuietly(job, p);
    }

    private void deleteQuietly(Job job, String path) {
        if (path == null || !job.spec.useTempFile) return;
        Endpoint dst = job.spec.dst;
        try {
            dst.delete(path);
        } catch (IOException first) {
            try {
                dst.reconnect();
                dst.delete(path);
            } catch (IOException ignored) {
                // melhor esforço: o parcial fica e será descartado/retomado na próxima execução
            }
        }
    }

    private static void closeQuietly(Closeable c) {
        try {
            c.close();
        } catch (IOException ignored) {
            // nada a fazer
        }
    }

    private static boolean isCancel(Exception e) {
        return e instanceof TransferException && ((TransferException) e).kind() == TransferException.Kind.CANCELLED;
    }

    private static String msg(Exception e) {
        return e.getMessage() == null ? e.toString() : e.getMessage();
    }

    private void emit(Job job, boolean force) {
        JobSnapshot snap;
        synchronized (lock) {
            long now = System.nanoTime();
            if (!force && now - job.lastEmitNanos < cfg.progressIntervalMs * 1_000_000L) return;
            job.lastEmitNanos = now;
            snap = snapshotLocked(job, false);
        }
        try {
            listener.onJobChanged(snap);
        } catch (RuntimeException ignored) {
            // a interface não pode derrubar a fila
        }
    }

    private JobSnapshot snapshotLocked(Job job, boolean withItems) {
        int total = 0;
        int done = 0;
        int skipped = 0;
        int failed = 0;
        long totalBytes = 0;
        long doneBytes = 0;
        List<ItemSnapshot> items = new ArrayList<>();
        if (job.items != null) {
            for (Item it : job.items) {
                total++;
                if (it.state == ItemState.DONE) done++;
                else if (it.state == ItemState.SKIPPED) skipped++;
                else if (it.state == ItemState.FAILED) failed++;
                if (it.size > 0) totalBytes += it.size;
                doneBytes += it.state == ItemState.DONE || it.state == ItemState.SKIPPED ? Math.max(it.size, 0) : it.done;
                if (withItems) {
                    items.add(new ItemSnapshot(it.rel, it.size, it.state, it.done, it.retries, it.verification,
                            it.message, it.errorKind));
                }
            }
        }
        return new JobSnapshot(job.id, job.spec.label, job.state, job.message, total, done, skipped, failed,
                totalBytes, doneBytes, job.current, job.state == JobState.RUNNING && job.current != null
                        ? job.bytesPerSecond : 0, new ArrayList<>(job.warnings), items);
    }

    // ---------------- guardas de fluxo ----------------

    /** Registra falhas de E/S do lado "fluxo" para não confundi-las com falhas de rede do outro lado. */
    private static final class Guard {
        static final class In extends FilterInputStream {
            volatile IOException error;

            In(InputStream in) { super(in); }

            @Override public int read() throws IOException {
                try { return super.read(); } catch (IOException e) { error = e; throw e; }
            }

            @Override public int read(byte[] b, int off, int len) throws IOException {
                try { return super.read(b, off, len); } catch (IOException e) { error = e; throw e; }
            }
        }

        static final class Out extends FilterOutputStream {
            volatile IOException error;

            Out(OutputStream out) { super(out); }

            @Override public void write(int b) throws IOException {
                try { out.write(b); } catch (IOException e) { error = e; throw e; }
            }

            @Override public void write(byte[] b, int off, int len) throws IOException {
                try { out.write(b, off, len); } catch (IOException e) { error = e; throw e; }
            }

            @Override public void flush() throws IOException {
                try { out.flush(); } catch (IOException e) { error = e; throw e; }
            }

            @Override public void close() throws IOException {
                try { out.close(); } catch (IOException e) { error = e; throw e; }
            }
        }

        static TransferException reclassify(IOException e, IOException inErr, IOException outErr) {
            if (e instanceof TransferException && ((TransferException) e).kind() == TransferException.Kind.CANCELLED) {
                return (TransferException) e;
            }
            IOException local = inErr != null ? inErr : outErr;
            if (local != null) {
                if (local instanceof TransferException) return (TransferException) local;
                return new TransferException(TransferException.Kind.PERMANENT,
                        "Falha ao " + (inErr != null ? "ler" : "gravar") + " no armazenamento: " + local.getMessage(), local);
            }
            if (e instanceof TransferException) return (TransferException) e;
            return new TransferException(TransferException.Kind.PERMANENT, String.valueOf(e.getMessage()), e);
        }
    }
}
