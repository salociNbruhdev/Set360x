package app.x360pocket.transfer;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;

/** Testes da fila de transferências (arquivos locais). Executados por tools/run-jvm-tests.sh. */
public final class TransferSelfTest {
    interface TestCase { void run(Path dir) throws Exception; }

    static final Map<String, TestCase> CASES = new LinkedHashMap<>();
    static final long MB = 1 << 20;

    static void check(boolean c, String m) { if (!c) throw new AssertionError(m); }

    public static byte[] data(long seed, int len) {
        byte[] b = new byte[len];
        new java.util.Random(seed).nextBytes(b);
        return b;
    }

    static void put(Path root, String rel, byte[] d) throws IOException {
        Path p = root.resolve(rel);
        Files.createDirectories(p.getParent());
        Files.write(p, d);
    }

    static String sha(byte[] d) throws Exception {
        return Arrays.toString(MessageDigest.getInstance("SHA-256").digest(d));
    }

    /** arquivo -> hash, e "[pasta]" para pastas, relativo a root. */
    static Map<String, String> tree(Path root) throws Exception {
        Map<String, String> m = new TreeMap<>();
        if (!Files.exists(root)) return m;
        try (Stream<Path> s = Files.walk(root)) {
            for (Path p : (Iterable<Path>) s::iterator) {
                if (p.equals(root)) continue;
                String rel = root.relativize(p).toString().replace('\\', '/');
                m.put(rel, Files.isDirectory(p) ? "[pasta]" : sha(Files.readAllBytes(p)));
            }
        }
        return m;
    }

    static boolean anyPart(Path root) throws Exception {
        return tree(root).keySet().stream().anyMatch(k -> k.endsWith(".x360part"));
    }

    static final class Run {
        final TransferQueue q;
        final List<JobSnapshot> events = Collections.synchronizedList(new ArrayList<>());
        final List<Long> sleeps = Collections.synchronizedList(new ArrayList<>());

        Run(int maxRetries) {
            q = new TransferQueue(new TransferQueue.Config(maxRetries, 100, sleeps::add), events::add);
        }

        JobSnapshot go(JobSpec spec) throws Exception {
            long id = q.submit(spec);
            check(q.awaitIdle(30_000), "a fila não ficou ociosa a tempo");
            return q.snapshot(id);
        }

        void close() { q.close(); }
    }

    static ItemSnapshot item(JobSnapshot s, String path) {
        for (ItemSnapshot i : s.items) if (i.path.equals(path)) return i;
        throw new AssertionError("item não encontrado: " + path + " em " + s.items);
    }

    static void waitFor(java.util.function.BooleanSupplier c, String what) throws Exception {
        long end = System.currentTimeMillis() + 15_000;
        while (!c.getAsBoolean()) {
            if (System.currentTimeMillis() > end) throw new AssertionError("tempo esgotado esperando: " + what);
            Thread.sleep(5);
        }
    }

    static Path mk(Path dir, String name) throws IOException { return Files.createDirectories(dir.resolve(name)); }

    static {
        CASES.put("auditoria distingue conteúdo do mesmo tamanho de duplicados reais", dir -> {
            Path source = mk(dir, "source"), target = mk(dir, "target");
            put(source, "game.bin", new byte[]{1, 5});
            put(source, "copy.bin", new byte[]{1, 5});
            put(target, "game.bin", new byte[]{1, 6});
            put(target, "extra.bin", new byte[]{2, 3});
            String result = FileAudit.compare(new LocalEndpoint(source), new LocalEndpoint(target), true, () -> false);
            check(result.contains("Diferente · game.bin") && result.contains("Falta no destino · copy.bin")
                    && result.contains("Só no destino · extra.bin"), result);
            String duplicates = FileAudit.duplicates(new LocalEndpoint(source), () -> false);
            check(duplicates.contains("1 duplicado(s)") && duplicates.contains("game.bin ↔ copy.bin"), duplicates);
        });

        CASES.put("fila paralela protege destinos sobrepostos", dir -> {
            Path a = mk(dir, "a"), b = mk(dir, "b"), c = mk(dir, "c"), d = mk(dir, "d");
            put(a, "one", new byte[]{1});
            put(b, "two", new byte[]{2});
            var firstStarted = new CountDownLatch(1);
            var release = new CountDownLatch(1);
            try (var queue = new TransferQueue(null, state -> {
                if (!state.label.equals("bloqueado") || state.state != JobState.PLANNING) return;
                firstStarted.countDown();
                try { release.await(10, TimeUnit.SECONDS); }
                catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            })) {
                queue.setParallelism(2);
                queue.submit(new JobSpec("bloqueado", new LocalEndpoint(a), "one", new LocalEndpoint(c), "one"));
                try {
                    check(firstStarted.await(5, TimeUnit.SECONDS), "primeiro trabalho não iniciou");
                    long independent = queue.submit(new JobSpec("independente", new LocalEndpoint(b), "two", new LocalEndpoint(d), "two"));
                    long overlap = queue.submit(new JobSpec("mesmo destino", new LocalEndpoint(b), "two", new LocalEndpoint(c), "two"));
                    waitFor(() -> queue.snapshot(independent).state == JobState.COMPLETED, "trabalho independente");
                    check(queue.snapshot(overlap).state == JobState.QUEUED, "destino simultâneo não protegido");
                } finally { release.countDown(); }
                check(queue.awaitIdle(5_000) && Files.exists(c.resolve("one")) && Files.exists(c.resolve("two")), "fila não terminou");
            }
        });
        CASES.put("arquivo único: bytes idênticos, sem .x360part, SIZE_MATCHED", dir -> {
            Path src = mk(dir, "src"), dst = mk(dir, "dst");
            byte[] d = data(1, (int) (3 * MB + 123));
            put(src, "file.bin", d);
            Run r = new Run(3);
            try {
                JobSnapshot s = r.go(new JobSpec("t", new LocalEndpoint(src), "file.bin", new LocalEndpoint(dst), "out/copy.bin"));
                check(s.state == JobState.COMPLETED, "estado " + s + " " + s.message);
                check(Arrays.equals(Files.readAllBytes(dst.resolve("out/copy.bin")), d), "conteúdo diferente");
                check(!anyPart(dst), "sobrou parcial");
                check(item(s, "file.bin").verification == VerificationLevel.SIZE_MATCHED, "verificação");
                check(s.doneBytes == s.totalBytes && s.totalBytes == d.length, "bytes " + s);
            } finally { r.close(); }
        });

        CASES.put("pasta completa: subpastas, pasta vazia, nomes e contagens", dir -> {
            Path src = mk(dir, "src"), dst = mk(dir, "dst");
            put(src, "game/a.bin", data(2, 1000));
            put(src, "game/sub/b.bin", data(3, 2 * (int) MB + 7));
            put(src, "game/sub/deep/c.bin", data(4, 5));
            put(src, "game/zero.bin", new byte[0]);
            mk(src, "game/vazia");
            Run r = new Run(3);
            try {
                JobSnapshot s = r.go(new JobSpec("t", new LocalEndpoint(src), "game", new LocalEndpoint(dst), "Content/X"));
                check(s.state == JobState.COMPLETED && s.totalItems == 4 && s.doneItems == 4, "estado " + s);
                Map<String, String> a = tree(src.resolve("game")), b = tree(dst.resolve("Content/X"));
                check(a.equals(b), "árvores diferentes:\n" + a + "\n" + b);
                check(Files.isDirectory(dst.resolve("Content/X/vazia")), "pasta vazia não criada");
            } finally { r.close(); }
        });

        CASES.put("reexecutar pula o que já está completo; tamanho diferente falha sem sobrescrever", dir -> {
            Path src = mk(dir, "src"), dst = mk(dir, "dst");
            put(src, "g/a.bin", data(5, 4000));
            put(src, "g/b.bin", data(6, 6000));
            Run r = new Run(3);
            try {
                JobSpec spec1 = new JobSpec("t", new LocalEndpoint(src), "g", new LocalEndpoint(dst), "g");
                check(r.go(spec1).state == JobState.COMPLETED, "primeira");
                FileTime old = FileTime.fromMillis(1_000_000_000_000L);
                Files.setLastModifiedTime(dst.resolve("g/a.bin"), old);
                JobSnapshot s2 = r.go(new JobSpec("t", new LocalEndpoint(src), "g", new LocalEndpoint(dst), "g"));
                check(s2.state == JobState.COMPLETED && s2.skippedItems == 2 && s2.doneItems == 0, "segunda " + s2);
                check(Files.getLastModifiedTime(dst.resolve("g/a.bin")).equals(old), "arquivo foi reescrito");
                byte[] shorter = data(99, 100);
                Files.write(dst.resolve("g/b.bin"), shorter);
                JobSnapshot s3 = r.go(new JobSpec("t", new LocalEndpoint(src), "g", new LocalEndpoint(dst), "g"));
                check(s3.state == JobState.COMPLETED_WITH_ERRORS && s3.failedItems == 1, "terceira " + s3);
                check(item(s3, "b.bin").errorKind == TransferException.Kind.ALREADY_EXISTS, "tipo do erro");
                check(Arrays.equals(Files.readAllBytes(dst.resolve("g/b.bin")), shorter), "sobrescreveu sem permissão");
            } finally { r.close(); }
        });

        CASES.put("políticas de conflito: FAIL, SKIP_SAME_SIZE (não compara conteúdo) e OVERWRITE", dir -> {
            Path src = mk(dir, "src"), dst = mk(dir, "dst");
            byte[] fresh = data(7, 5000), stale = data(8, 5000);
            put(src, "f.bin", fresh);
            Run r = new Run(3);
            try {
                put(dst, "f.bin", stale);
                JobSnapshot f = r.go(new JobSpec("t", new LocalEndpoint(src), "f.bin", new LocalEndpoint(dst), "f.bin").conflict(ConflictPolicy.FAIL));
                check(f.state == JobState.COMPLETED_WITH_ERRORS && Arrays.equals(Files.readAllBytes(dst.resolve("f.bin")), stale), "FAIL");
                JobSnapshot k = r.go(new JobSpec("t", new LocalEndpoint(src), "f.bin", new LocalEndpoint(dst), "f.bin"));
                check(k.skippedItems == 1 && Arrays.equals(Files.readAllBytes(dst.resolve("f.bin")), stale), "SKIP mantém o conteúdo antigo (limitação documentada)");
                check(item(k, "f.bin").message.contains("não foi comparado"), "mensagem honesta sobre não comparar");
                JobSnapshot o = r.go(new JobSpec("t", new LocalEndpoint(src), "f.bin", new LocalEndpoint(dst), "f.bin").conflict(ConflictPolicy.OVERWRITE));
                check(o.state == JobState.COMPLETED && Arrays.equals(Files.readAllBytes(dst.resolve("f.bin")), fresh), "OVERWRITE");
                check(!anyPart(dst), "parcial");
            } finally { r.close(); }
        });

        CASES.put("retomada de um parcial existente continua do ponto certo", dir -> {
            Path src = mk(dir, "src"), dst = mk(dir, "dst");
            byte[] d = data(9, (int) (3 * MB));
            put(src, "f.bin", d);
            put(dst, "f.bin.x360part", Arrays.copyOf(d, 1_200_000));
            WrapEndpoint ws = new WrapEndpoint(src), wd = new WrapEndpoint(dst);
            Run r = new Run(3);
            try {
                JobSnapshot s = r.go(new JobSpec("t", ws, "f.bin", wd, "f.bin"));
                check(s.state == JobState.COMPLETED, "estado " + s + s.message);
                check(Arrays.equals(Files.readAllBytes(dst.resolve("f.bin")), d), "conteúdo");
                check(ws.readOffsets.equals(Arrays.asList(1_200_000L)) && wd.writeOffsets.equals(Arrays.asList(1_200_000L)),
                        "offsets " + ws.readOffsets + " " + wd.writeOffsets);
                check(!anyPart(dst), "parcial");
            } finally { r.close(); }
        });

        CASES.put("parcial maior que o arquivo é descartado; lado sem retomada recomeça do zero", dir -> {
            Path src = mk(dir, "src"), dst = mk(dir, "dst");
            byte[] d = data(10, 300_000);
            put(src, "big.bin", d);
            put(dst, "big.bin.x360part", data(11, 300_005));
            put(src, "nr.bin", d);
            put(dst, "nr.bin.x360part", Arrays.copyOf(d, 100_000));
            WrapEndpoint ws = new WrapEndpoint(src), wd = new WrapEndpoint(dst);
            Run r = new Run(3);
            try {
                JobSnapshot s = r.go(new JobSpec("t", ws, "big.bin", wd, "big.bin"));
                check(s.state == JobState.COMPLETED && Arrays.equals(Files.readAllBytes(dst.resolve("big.bin")), d), "big");
                check(ws.readOffsets.equals(Arrays.asList(0L)), "deveria ler do início: " + ws.readOffsets);
                ws.readOffsets.clear();
                ws.resume = false;
                JobSnapshot n = r.go(new JobSpec("t", ws, "nr.bin", wd, "nr.bin"));
                check(n.state == JobState.COMPLETED && Arrays.equals(Files.readAllBytes(dst.resolve("nr.bin")), d), "nr");
                check(ws.readOffsets.equals(Arrays.asList(0L)), "sem retomada deve recomeçar: " + ws.readOffsets);
            } finally { r.close(); }
        });

        CASES.put("retomada rejeitada no meio (RESUME_UNSUPPORTED): recomeça sem gastar tentativa", dir -> {
            Path src = mk(dir, "src"), dst = mk(dir, "dst");
            byte[] d = data(12, 500_000);
            put(src, "f.bin", d);
            put(dst, "f.bin.x360part", Arrays.copyOf(d, 200_000));
            WrapEndpoint ws = new WrapEndpoint(src), wd = new WrapEndpoint(dst);
            wd.resumeThrows = true;
            Run r = new Run(3);
            try {
                JobSnapshot s = r.go(new JobSpec("t", ws, "f.bin", wd, "f.bin"));
                check(s.state == JobState.COMPLETED && Arrays.equals(Files.readAllBytes(dst.resolve("f.bin")), d), "estado " + s + s.message);
                check(item(s, "f.bin").retries == 0 && r.sleeps.isEmpty(), "não deveria contar como tentativa");
                check(wd.writeOffsets.equals(Arrays.asList(0L)), "gravou de novo do zero: " + wd.writeOffsets);
            } finally { r.close(); }
        });

        CASES.put("prefixo corrompido num parcial: SIZE não percebe, HASH recusa e limpa", dir -> {
            Path src = mk(dir, "src"), dst = mk(dir, "dst");
            byte[] d = data(13, 400_000);
            put(src, "f.bin", d);
            byte[] bad = Arrays.copyOf(d, 150_000);
            bad[10] ^= 1;
            put(dst, "f.bin.x360part", bad);
            Run r = new Run(3);
            try {
                JobSnapshot h = r.go(new JobSpec("t", new LocalEndpoint(src), "f.bin", new LocalEndpoint(dst), "f.bin").verify(VerifyMode.HASH));
                check(h.state == JobState.COMPLETED_WITH_ERRORS && item(h, "f.bin").errorKind == TransferException.Kind.VERIFICATION_FAILED, "HASH " + h + h.items);
                check(!Files.exists(dst.resolve("f.bin")) && !anyPart(dst), "não deveria sobrar nada");
                put(dst, "f.bin.x360part", bad);
                JobSnapshot sz = r.go(new JobSpec("t", new LocalEndpoint(src), "f.bin", new LocalEndpoint(dst), "f.bin"));
                check(sz.state == JobState.COMPLETED && !Arrays.equals(Files.readAllBytes(dst.resolve("f.bin")), d),
                        "limitação conhecida: só pelo tamanho, o prefixo corrompido passa");
            } finally { r.close(); }
        });

        CASES.put("cancelar no meio: sem nome final, sem parcial, demais arquivos não começam", dir -> {
            Path src = mk(dir, "src"), dst = mk(dir, "dst");
            put(src, "g/a.bin", data(14, (int) (3 * MB)));
            put(src, "g/b.bin", data(15, (int) MB));
            WrapEndpoint ws = new WrapEndpoint(src);
            Run r = new Run(3);
            try {
                AtomicLong id = new AtomicLong();
                ws.onRead = pos -> {
                    if (pos > MB) {
                        while (id.get() == 0) Thread.yield();
                        r.q.cancel(id.get());
                    }
                };
                id.set(r.q.submit(new JobSpec("t", ws, "g", new LocalEndpoint(dst), "g")));
                check(r.q.awaitIdle(30_000), "ocioso");
                JobSnapshot s = r.q.snapshot(id.get());
                check(s.state == JobState.CANCELLED, "estado " + s);
                check(!Files.exists(dst.resolve("g/a.bin")) && !Files.exists(dst.resolve("g/b.bin")) && !anyPart(dst), "restos: " + tree(dst));
                check(item(s, "a.bin").state == ItemState.CANCELLED && item(s, "b.bin").state == ItemState.CANCELLED, "itens");
            } finally { r.close(); }
        });

        CASES.put("pausar mantém o parcial e retomar continua dali até o fim", dir -> {
            Path src = mk(dir, "src"), dst = mk(dir, "dst");
            byte[] a = data(16, (int) (3 * MB)), b = data(17, 1000);
            put(src, "g/a.bin", a);
            put(src, "g/b.bin", b);
            WrapEndpoint ws = new WrapEndpoint(src), wd = new WrapEndpoint(dst);
            Run r = new Run(3);
            try {
                AtomicLong id = new AtomicLong();
                ws.onRead = pos -> {
                    if (pos > MB) {
                        while (id.get() == 0) Thread.yield();
                        r.q.pause(id.get());
                    }
                };
                id.set(r.q.submit(new JobSpec("t", ws, "g", wd, "g")));
                waitFor(() -> r.q.snapshot(id.get()).state == JobState.PAUSED, "pausa");
                ws.onRead = null;
                long partSize = Files.size(dst.resolve("g/a.bin.x360part"));
                check(partSize > 0 && partSize < a.length, "tamanho do parcial " + partSize);
                check(!Files.exists(dst.resolve("g/a.bin")), "nome final não deve existir");
                check(r.q.resume(id.get()), "resume");
                check(r.q.awaitIdle(30_000), "ocioso");
                JobSnapshot s = r.q.snapshot(id.get());
                check(s.state == JobState.COMPLETED, "estado " + s + s.message);
                check(Arrays.equals(Files.readAllBytes(dst.resolve("g/a.bin")), a) && Arrays.equals(Files.readAllBytes(dst.resolve("g/b.bin")), b), "conteúdo");
                check(wd.writeOffsets.contains(partSize), "deveria retomar em " + partSize + ": " + wd.writeOffsets);
                check(!anyPart(dst), "parcial");
            } finally { r.close(); }
        });

        CASES.put("falha de rede: reconecta, retoma e conta tentativas; esgotadas mantêm o parcial e retryFailed conclui", dir -> {
            Path src = mk(dir, "src"), dst = mk(dir, "dst");
            byte[] d = data(18, (int) (2 * MB));
            put(src, "f.bin", d);
            WrapEndpoint ws = new WrapEndpoint(src), wd = new WrapEndpoint(dst);
            ws.failReadsAfter = 700_000;
            ws.readFailures = 2;
            Run r = new Run(3);
            try {
                JobSnapshot s = r.go(new JobSpec("t", ws, "f.bin", wd, "f.bin"));
                check(s.state == JobState.COMPLETED && Arrays.equals(Files.readAllBytes(dst.resolve("f.bin")), d), "estado " + s + s.message);
                check(item(s, "f.bin").retries == 2, "retries " + item(s, "f.bin").retries);
                check(r.sleeps.equals(Arrays.asList(100L, 200L)), "espera crescente: " + r.sleeps);
                check(ws.reconnects.get() == 2 && wd.reconnects.get() == 2, "reconexões");
                check(wd.writeOffsets.size() == 3 && wd.writeOffsets.get(1) > 0, "retomou: " + wd.writeOffsets);
            } finally { r.close(); }
            Path src2 = mk(dir, "src2"), dst2 = mk(dir, "dst2");
            // grande o bastante para as três leituras (inicial + 2 novas tentativas) caírem antes do fim
            d = data(18, (int) (4 * MB));
            put(src2, "f.bin", d);
            WrapEndpoint ws2 = new WrapEndpoint(src2);
            ws2.failReadsAfter = 700_000;
            ws2.readFailures = 99;
            Run r2 = new Run(2);
            try {
                long id = r2.q.submit(new JobSpec("t", ws2, "f.bin", new LocalEndpoint(dst2), "f.bin"));
                check(r2.q.awaitIdle(30_000), "ocioso");
                JobSnapshot s = r2.q.snapshot(id);
                check(s.state == JobState.COMPLETED_WITH_ERRORS, "estado " + s);
                ItemSnapshot it = item(s, "f.bin");
                check(it.state == ItemState.FAILED && it.errorKind == TransferException.Kind.TRANSIENT && it.retries == 2, "item " + it);
                check(Files.exists(dst2.resolve("f.bin.x360part")) && !Files.exists(dst2.resolve("f.bin")), "o parcial deve ficar para retomar");
                ws2.readFailures = 0;
                check(r2.q.retryFailed(id), "retryFailed");
                check(r2.q.awaitIdle(30_000), "ocioso 2");
                JobSnapshot s2 = r2.q.snapshot(id);
                check(s2.state == JobState.COMPLETED && Arrays.equals(Files.readAllBytes(dst2.resolve("f.bin")), d), "depois " + s2 + s2.message);
                check(ws2.readOffsets.get(ws2.readOffsets.size() - 1) > 0, "última leitura retomou: " + ws2.readOffsets);
            } finally { r2.close(); }
        });

        CASES.put("erro permanente (disco cheio) num arquivo: parcial apagado, sem novas tentativas, demais seguem", dir -> {
            Path src = mk(dir, "src"), dst = mk(dir, "dst");
            put(src, "g/a.bin", data(19, 50_000));
            put(src, "g/b.bin", data(20, 200_000));
            put(src, "g/c.bin", data(21, 50_000));
            WrapEndpoint wd = new WrapEndpoint(dst);
            wd.failWriteAfter = 100_000;
            wd.failWriteName = "b.bin";
            Run r = new Run(3);
            try {
                JobSnapshot s = r.go(new JobSpec("t", new LocalEndpoint(src), "g", wd, "g"));
                check(s.state == JobState.COMPLETED_WITH_ERRORS && s.doneItems == 2 && s.failedItems == 1, "estado " + s);
                ItemSnapshot b = item(s, "b.bin");
                check(b.errorKind == TransferException.Kind.PERMANENT && b.retries == 0 && r.sleeps.isEmpty(), "item " + b);
                check(!anyPart(dst) && !Files.exists(dst.resolve("g/b.bin")), "restos: " + tree(dst));
                check(b.message.contains("No space left"), "mensagem com a causa real: " + b.message);
            } finally { r.close(); }
        });

        CASES.put("nomes inseguros vindos da listagem da origem não escapam do destino", dir -> {
            Path src = mk(dir, "src"), out = mk(dir, "out");
            Path dst = mk(out, "dst");
            put(src, "g/ok.bin", data(22, 100));
            WrapEndpoint ws = new WrapEndpoint(src);
            ws.extraEntries = Arrays.asList(new EntryInfo("..", false, 5), new EntryInfo("a\\b", false, 3),
                    new EntryInfo("c/d", false, 2), new EntryInfo("x\u0001y", false, 1));
            Run r = new Run(3);
            try {
                JobSnapshot s = r.go(new JobSpec("t", ws, "g", new LocalEndpoint(dst), "g"));
                check(s.doneItems == 1 && s.failedItems == 4 && s.state == JobState.COMPLETED_WITH_ERRORS, "estado " + s);
                for (ItemSnapshot i : s.items) {
                    if (!i.path.equals("ok.bin")) check(i.errorKind == TransferException.Kind.UNSAFE_NAME, "tipo " + i);
                }
                check(tree(out).keySet().equals(new java.util.TreeSet<>(Arrays.asList("dst", "dst/g", "dst/g/ok.bin"))), "árvore " + tree(out));
                check(!r.q.retryFailed(s.id), "retryFailed não deve reprocessar nomes inseguros");
                check(r.q.snapshot(s.id).state == JobState.COMPLETED_WITH_ERRORS, "estado deve permanecer");
            } finally { r.close(); }
        });

        CASES.put("verificação: tamanho divergente, corrupção silenciosa (SIZE x HASH) e hash indisponível", dir -> {
            Path src = mk(dir, "src");
            byte[] d = data(23, 300_000);
            put(src, "f.bin", d);
            Run r = new Run(3);
            try {
                Path d1 = mk(dir, "d1");
                WrapEndpoint w1 = new WrapEndpoint(d1);
                w1.sizeDelta = -1;
                JobSnapshot a = r.go(new JobSpec("t", new LocalEndpoint(src), "f.bin", w1, "f.bin"));
                check(item(a, "f.bin").errorKind == TransferException.Kind.VERIFICATION_FAILED && tree(d1).isEmpty(), "tamanho " + a.items + tree(d1));

                Path d2 = mk(dir, "d2");
                WrapEndpoint w2 = new WrapEndpoint(d2);
                w2.corruptAt = 1000;
                JobSnapshot b = r.go(new JobSpec("t", new LocalEndpoint(src), "f.bin", w2, "f.bin"));
                check(b.state == JobState.COMPLETED && item(b, "f.bin").verification == VerificationLevel.SIZE_MATCHED
                        && !Arrays.equals(Files.readAllBytes(d2.resolve("f.bin")), d), "SIZE não vê corrupção (documentado)");

                Path d3 = mk(dir, "d3");
                WrapEndpoint w3 = new WrapEndpoint(d3);
                w3.corruptAt = 1000;
                JobSnapshot c = r.go(new JobSpec("t", new LocalEndpoint(src), "f.bin", w3, "f.bin").verify(VerifyMode.HASH));
                check(item(c, "f.bin").errorKind == TransferException.Kind.VERIFICATION_FAILED && tree(d3).isEmpty(), "HASH " + c.items + tree(d3));

                Path d4 = mk(dir, "d4");
                JobSnapshot e = r.go(new JobSpec("t", new LocalEndpoint(src), "f.bin", new LocalEndpoint(d4), "f.bin").verify(VerifyMode.HASH));
                check(item(e, "f.bin").verification == VerificationLevel.HASH_MATCHED, "hash ok");

                Path d5 = mk(dir, "d5");
                WrapEndpoint w5 = new WrapEndpoint(d5);
                w5.canPull = false;
                JobSnapshot f = r.go(new JobSpec("t", new LocalEndpoint(src), "f.bin", w5, "f.bin").verify(VerifyMode.HASH));
                check(f.state == JobState.COMPLETED && item(f, "f.bin").verification == VerificationLevel.SIZE_MATCHED
                        && item(f, "f.bin").message.contains("Hash indisponível"), "fallback honesto " + f.items);
            } finally { r.close(); }
        });

        CASES.put("origem só-empurrar usa o destino por fluxo; par sem fluxo falha com UNSUPPORTED sem deixar restos", dir -> {
            Path src = mk(dir, "src"), dst = mk(dir, "dst");
            byte[] d = data(24, 400_000);
            put(src, "f.bin", d);
            WrapEndpoint ws = new WrapEndpoint(src);
            ws.canPull = false;
            Run r = new Run(3);
            try {
                JobSnapshot s = r.go(new JobSpec("t", ws, "f.bin", new LocalEndpoint(dst), "f.bin"));
                check(s.state == JobState.COMPLETED && Arrays.equals(Files.readAllBytes(dst.resolve("f.bin")), d), "push " + s + s.message);
                Path dst2 = mk(dir, "dst2");
                WrapEndpoint wd = new WrapEndpoint(dst2);
                wd.canPush = false;
                JobSnapshot u = r.go(new JobSpec("t", ws, "f.bin", wd, "f.bin"));
                check(item(u, "f.bin").errorKind == TransferException.Kind.UNSUPPORTED && tree(dst2).isEmpty(), "unsupported " + u.items + tree(dst2));
            } finally { r.close(); }
        });

        CASES.put("fila: FIFO, cancelar trabalho ainda na fila, origem inexistente falha e retryFailed replaneja", dir -> {
            Path src = mk(dir, "src");
            put(src, "one.bin", data(25, 2 * (int) MB));
            put(src, "two.bin", data(26, 1000));
            put(src, "three.bin", data(27, 1000));
            Path d1 = mk(dir, "d1"), d2 = mk(dir, "d2"), d3 = mk(dir, "d3");
            WrapEndpoint ws = new WrapEndpoint(src);
            CountDownLatch gate = new CountDownLatch(1);
            ws.onRead = pos -> {
                try { gate.await(10, TimeUnit.SECONDS); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
            };
            Run r = new Run(3);
            try {
                long j1 = r.q.submit(new JobSpec("1", ws, "one.bin", new LocalEndpoint(d1), "one.bin"));
                long j2 = r.q.submit(new JobSpec("2", new LocalEndpoint(src), "two.bin", new LocalEndpoint(d2), "two.bin"));
                long j3 = r.q.submit(new JobSpec("3", new LocalEndpoint(src), "three.bin", new LocalEndpoint(d3), "three.bin"));
                waitFor(() -> r.q.snapshot(j1).state == JobState.RUNNING, "primeiro rodando");
                check(r.q.snapshot(j2).state == JobState.QUEUED && r.q.snapshot(j3).state == JobState.QUEUED, "os outros esperam");
                check(r.q.cancel(j2), "cancelar na fila");
                gate.countDown();
                check(r.q.awaitIdle(30_000), "ocioso");
                check(r.q.snapshot(j1).state == JobState.COMPLETED && r.q.snapshot(j3).state == JobState.COMPLETED, "1 e 3");
                check(r.q.snapshot(j2).state == JobState.CANCELLED && tree(d2).isEmpty(), "2 cancelado sem tocar o destino");
                check(!r.q.cancel(j1), "não cancela o que já terminou");

                Path d4 = mk(dir, "d4");
                long j4 = r.q.submit(new JobSpec("4", new LocalEndpoint(src), "later.bin", new LocalEndpoint(d4), "later.bin"));
                check(r.q.awaitIdle(30_000), "ocioso 2");
                check(r.q.snapshot(j4).state == JobState.FAILED && r.q.snapshot(j4).message.contains("origem"), "falha de planejamento: " + r.q.snapshot(j4));
                put(src, "later.bin", data(28, 77));
                check(r.q.retryFailed(j4) && r.q.awaitIdle(30_000), "retry");
                check(r.q.snapshot(j4).state == JobState.COMPLETED && Files.size(d4.resolve("later.bin")) == 77, "replanejado " + r.q.snapshot(j4));
            } finally { r.close(); }
        });

        CASES.put("leitura retomável mas gravação não (como o SAF): recomeça do zero, sem perder dados", dir -> {
            Path src = mk(dir, "src"), dst = mk(dir, "dst");
            byte[] d = data(31, 600_000);
            put(src, "f.bin", d);
            put(dst, "f.bin.x360part", Arrays.copyOf(d, 250_000));
            WrapEndpoint ws = new WrapEndpoint(src), wd = new WrapEndpoint(dst);
            wd.resumeWrite = false;
            Run r = new Run(3);
            try {
                JobSnapshot s = r.go(new JobSpec("t", ws, "f.bin", wd, "f.bin"));
                check(s.state == JobState.COMPLETED && Arrays.equals(Files.readAllBytes(dst.resolve("f.bin")), d), "estado " + s + s.message);
                check(ws.readOffsets.equals(Arrays.asList(0L)) && wd.writeOffsets.equals(Arrays.asList(0L)), "offsets " + ws.readOffsets + wd.writeOffsets);
                ws.readOffsets.clear();
                wd.writeOffsets.clear();
                Files.delete(dst.resolve("f.bin"));
                put(dst, "f.bin.x360part", Arrays.copyOf(d, 250_000));
                wd.resumeWrite = null;
                JobSnapshot s2 = r.go(new JobSpec("t", ws, "f.bin", wd, "f.bin"));
                check(s2.state == JobState.COMPLETED && ws.readOffsets.equals(Arrays.asList(250_000L)), "com gravação retomável deve continuar: " + ws.readOffsets);
            } finally { r.close(); }
        });

        CASES.put("LocalEndpoint: caminhos inseguros recusados e rename nunca sobrescreve", dir -> {
            Path root = mk(dir, "root");
            Files.write(dir.resolve("fora.txt"), new byte[]{1});
            LocalEndpoint ep = new LocalEndpoint(root);
            for (String bad : new String[]{"../fora.txt", "a/../../fora.txt", "/etc/passwd", "a\\b", "x/./y", "a//b", ".."}) {
                for (int op = 0; op < 3; op++) {
                    try {
                        if (op == 0) ep.stat(bad); else if (op == 1) ep.openWrite(bad, 0).close(); else ep.delete(bad);
                        throw new AssertionError("deveria recusar '" + bad + "' (op " + op + ")");
                    } catch (TransferException e) {
                        check(e.kind() == TransferException.Kind.UNSAFE_NAME, "tipo para '" + bad + "': " + e.kind());
                    }
                }
            }
            check(Files.exists(dir.resolve("fora.txt")) && tree(root).isEmpty(), "nada deveria ter mudado");
            put(root, "a", new byte[]{1, 2, 3});
            put(root, "b", new byte[]{9});
            try {
                ep.rename("a", "b");
                throw new AssertionError("rename deveria recusar destino existente");
            } catch (TransferException e) {
                check(e.kind() == TransferException.Kind.ALREADY_EXISTS, "tipo " + e.kind());
            }
            check(Files.size(root.resolve("a")) == 3 && Files.size(root.resolve("b")) == 1, "arquivos devem permanecer");
            try {
                ep.openWrite("b", 0).close();
                throw new AssertionError("openWrite(0) deveria recusar arquivo existente");
            } catch (TransferException e) {
                check(e.kind() == TransferException.Kind.ALREADY_EXISTS, "tipo " + e.kind());
            }
        });

        CASES.put("prévia soma os arquivos e encontra conflitos sem alterar o destino", dir -> {
            Path source = Files.createDirectory(dir.resolve("source"));
            Path destination = Files.createDirectory(dir.resolve("destination"));
            put(source, "pasta/a", new byte[] {1, 2, 3});
            put(source, "b", new byte[] {4, 5});
            put(destination, "copia/b", new byte[] {9});
            var before = tree(destination);
            var preview = TransferPreview.inspect(new JobSpec("Prévia", new LocalEndpoint(source), "",
                    new LocalEndpoint(destination), "copia"), () -> false);
            check(preview.files() == 2 && preview.bytes() == 5, "total de arquivos e bytes");
            check(preview.freeBytes() >= 0 && preview.conflicts() == 1
                    && preview.examples().equals(List.of("copia/b")), "espaço e conflito");
            check(before.equals(tree(destination)), "a prévia não pode gravar no destino");
        });

        CASES.put("checkpoint preserva arquivos concluídos e permite repetir falhas após reabrir a fila", dir -> {
            Path source = Files.createDirectory(dir.resolve("source"));
            Path destination = Files.createDirectory(dir.resolve("destination"));
            put(source, "a", new byte[] {1});
            put(source, "b", new byte[] {2, 3});
            put(destination, "b", new byte[] {9});
            var spec = new JobSpec("Recuperar", new LocalEndpoint(source), "",
                    new LocalEndpoint(destination), "").conflict(ConflictPolicy.FAIL);
            var buffer = new java.io.ByteArrayOutputStream();
            try (var queue = new TransferQueue(null, null)) {
                long id = queue.submit(spec);
                check(queue.awaitIdle(3000), "primeira fila parada");
                check(queue.snapshot(id).failedItems == 1, "falha esperada");
                CheckpointCodec.write(new java.io.DataOutputStream(buffer), queue.checkpoint(id));
            }
            Files.delete(destination.resolve("b"));
            put(source, "a", new byte[] {8});
            var saved = CheckpointCodec.read(new java.io.DataInputStream(
                    new java.io.ByteArrayInputStream(buffer.toByteArray())));
            try (var queue = new TransferQueue(null, null)) {
                long id = queue.restore(spec, saved);
                check(queue.snapshot(id).items.get(1).message != null, "motivo da falha recuperado");
                check(queue.retryFailed(id) && queue.awaitIdle(3000), "arquivo com falha repetido");
                check(queue.snapshot(id).state == JobState.COMPLETED, "trabalho concluído");
                check(Arrays.equals(Files.readAllBytes(destination.resolve("a")), new byte[] {1}), "arquivo já concluído preservado");
                check(Arrays.equals(Files.readAllBytes(destination.resolve("b")), new byte[] {2, 3}), "arquivo repetido");
                var interrupted = new TransferCheckpoint(JobState.RUNNING, null, saved.warnings(), saved.dirs(), saved.items());
                check(queue.snapshot(queue.restore(spec, interrupted)).state == JobState.PAUSED, "processo interrompido volta pausado");
            }
        });

        CASES.put("progresso: bytes monotônicos até o total; evento final COMPLETED", dir -> {
            Path src = mk(dir, "src"), dst = mk(dir, "dst");
            put(src, "g/a.bin", data(29, (int) (2 * MB)));
            put(src, "g/b.bin", data(30, (int) MB));
            Run r = new Run(3);
            try {
                JobSnapshot s = r.go(new JobSpec("t", new LocalEndpoint(src), "g", new LocalEndpoint(dst), "g"));
                long last = -1;
                synchronized (r.events) {
                    for (JobSnapshot e : r.events) {
                        check(e.doneBytes >= last, "recuou: " + last + " -> " + e.doneBytes);
                        last = e.doneBytes;
                    }
                    check(r.events.size() > 3, "poucos eventos: " + r.events.size());
                    JobSnapshot fin = r.events.get(r.events.size() - 1);
                    check(fin.state == JobState.COMPLETED && fin.doneBytes == 3 * MB && fin.totalBytes == 3 * MB, "final " + fin);
                }
                check(s.doneBytes == 3 * MB, "snapshot");
            } finally { r.close(); }
        });
    }

    /** @return número de falhas */
    public static int runAll() throws Exception {
        int ok = 0;
        int fail = 0;
        for (Map.Entry<String, TestCase> e : CASES.entrySet()) {
            Path dir = Files.createTempDirectory("x360-transfer-");
            long t0 = System.currentTimeMillis();
            try {
                e.getValue().run(dir);
                System.out.println("PASSOU  " + e.getKey() + "  (" + (System.currentTimeMillis() - t0) + " ms)");
                ok++;
            } catch (Throwable t) {
                System.out.println("FALHOU  " + e.getKey() + "\n        " + t);
                if (!(t instanceof AssertionError)) t.printStackTrace(System.out);
                fail++;
            } finally {
                try (Stream<Path> s = Files.walk(dir)) {
                    s.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
                }
            }
        }
        System.out.println(ok + " de " + (ok + fail) + " testes de transferência passaram.");
        return fail;
    }

    public static void main(String[] args) throws Exception {
        if (runAll() > 0) System.exit(1);
    }
}
