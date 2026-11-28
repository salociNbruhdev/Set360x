package app.x360pocket.conversion.xdvdfs;

import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Stream;

/**
 * Testes executáveis em qualquer JVM, sem JUnit: {@code tools/run-jvm-tests.sh}.
 * Todas as imagens são sintéticas (geradas aqui), sem conteúdo de jogos.
 */
public final class XdvdfsSelfTest {
    interface TestCase {
        void run(Path dir) throws Exception;
    }

    private static final Map<String, TestCase> CASES = new LinkedHashMap<>();

    // ---------------- fixtures ----------------

    private static byte[] bytes(long seed, int len) {
        byte[] b = new byte[len];
        new Random(seed).nextBytes(b);
        return b;
    }

    public static final class Fixture {
        final XdvdfsImageBuilder.Node root = XdvdfsImageBuilder.root();
        final Map<String, byte[]> files = new TreeMap<>();
        final Set<String> dirs = new TreeSet<>();
        public byte[] image;
    }

    public static Fixture standard() {
        Fixture f = new Fixture();
        byte[] xex = bytes(1, 1500);
        byte[] big = bytes(2, 6 * 1024 * 1024 - 17);
        byte[] xma = bytes(3, 5000);
        byte[] exact = bytes(4, 2048);
        byte[] readme = bytes(5, 1);
        f.root.file("default.xex", xex).file("readme.txt", readme);
        XdvdfsImageBuilder.Node media = f.root.dir("Media");
        media.file("intro.bik", big).file("empty.bin", new byte[0]);
        XdvdfsImageBuilder.Node audio = media.dir("Audio");
        audio.file("music.xma", xma);
        audio.dir("Deep").file("x.dat", exact);
        f.root.dir("Vazia");
        f.root.emptyMarkerDir("Marcador");
        f.files.put("default.xex", xex);
        f.files.put("readme.txt", readme);
        f.files.put("Media/intro.bik", big);
        f.files.put("Media/empty.bin", new byte[0]);
        f.files.put("Media/Audio/music.xma", xma);
        f.files.put("Media/Audio/Deep/x.dat", exact);
        f.dirs.add("Media");
        f.dirs.add("Media/Audio");
        f.dirs.add("Media/Audio/Deep");
        f.dirs.add("Vazia");
        f.dirs.add("Marcador");
        f.image = XdvdfsImageBuilder.build(f.root);
        return f;
    }

    private static String sha(byte[] data) throws Exception {
        return XdvdfsExtractor.hex(MessageDigest.getInstance("SHA-256").digest(data));
    }

    private static void assertTree(Path dest, Fixture f, ExtractionResult r) throws Exception {
        Set<String> gotFiles = new TreeSet<>();
        Set<String> gotDirs = new TreeSet<>();
        try (Stream<Path> s = Files.walk(dest)) {
            for (Path p : (Iterable<Path>) s::iterator) {
                if (p.equals(dest)) {
                    continue;
                }
                String rel = dest.relativize(p).toString().replace('\\', '/');
                (Files.isDirectory(p) ? gotDirs : gotFiles).add(rel);
            }
        }
        check(gotFiles.equals(f.files.keySet()), "arquivos diferentes: " + gotFiles + " vs " + f.files.keySet());
        check(gotDirs.equals(f.dirs), "diretórios diferentes: " + gotDirs + " vs " + f.dirs);
        for (Map.Entry<String, byte[]> e : f.files.entrySet()) {
            byte[] onDisk = Files.readAllBytes(dest.resolve(e.getKey()));
            String expected = sha(e.getValue());
            check(sha(onDisk).equals(expected), "hash em disco difere: " + e.getKey());
            check(expected.equals(r.sha256().get(e.getKey())), "hash do resultado difere: " + e.getKey());
        }
    }

    private static ExtractionResult run(Fixture f, long base, Path dest) throws Exception {
        return XdvdfsExtractor.extract(new VirtualSource(f.image, base), new DirectorySink(dest),
                ExtractionOptions.defaults(), null);
    }

    private static void check(boolean cond, String msg) {
        if (!cond) {
            throw new AssertionError(msg);
        }
    }

    private interface Thrower {
        void run() throws Exception;
    }

    private static XdvdfsException expectKind(XdvdfsException.Kind kind, Thrower t) throws Exception {
        try {
            t.run();
        } catch (XdvdfsException e) {
            check(e.kind() == kind, "esperado " + kind + " mas veio " + e.kind() + ": " + e.getMessage());
            return e;
        }
        throw new AssertionError("esperava XdvdfsException " + kind + ", mas nada foi lançado");
    }

    private static void assertNothingWritten(Path dest) throws Exception {
        check(!Files.exists(dest) || isEmptyDir(dest), "o destino deveria estar vazio/inexistente: " + dest);
    }

    private static boolean isEmptyDir(Path p) throws Exception {
        try (Stream<Path> s = Files.list(p)) {
            return s.findAny().isEmpty();
        }
    }

    // ---------------- casos ----------------

    static {
        CASES.put("extrai em todos os 4 layouts, estrutura e SHA-256 conferem", dir -> {
            Fixture f = standard();
            for (XdvdfsLayout layout : XdvdfsLayout.values()) {
                Path dest = dir.resolve("out-" + layout.name());
                ExtractionResult r = run(f, layout.offset(), dest);
                check(r.summary().layout() == layout, "layout detectado " + r.summary().layout() + " esperado " + layout);
                check(r.verified(), "deveria ter verificado");
                check(r.summary().hasDefaultXex(), "default.xex não detectado");
                check(r.warnings().isEmpty(), "avisos inesperados: " + r.warnings());
                check(r.summary().fileCount() == 6 && r.summary().directoryCount() == 5,
                        "contagens: " + r.summary().fileCount() + "/" + r.summary().directoryCount());
                assertTree(dest, f, r);
            }
        });

        CASES.put("lê de arquivo real via FileChannelSource (layout XGD3 com deslocamento de 34 MB)", dir -> {
            Fixture f = standard();
            Path iso = dir.resolve("teste.iso");
            try (RandomAccessFile raf = new RandomAccessFile(iso.toFile(), "rw")) {
                raf.setLength(XdvdfsLayout.XGD3.offset() + f.image.length);
                raf.seek(XdvdfsLayout.XGD3.offset());
                raf.write(f.image);
            }
            Path dest = dir.resolve("out");
            ExtractionResult r;
            try (FileChannelSource src = FileChannelSource.open(iso)) {
                r = XdvdfsExtractor.extract(src, new DirectorySink(dest), ExtractionOptions.defaults(), null);
            }
            check(r.summary().layout() == XdvdfsLayout.XGD3, "layout");
            assertTree(dest, f, r);
        });

        CASES.put("progresso real: etapas na ordem, bytes monotônicos, termina no total", dir -> {
            Fixture f = standard();
            List<ProgressListener.Stage> stages = new ArrayList<>();
            long[] last = {0};
            long[] doneExtract = {-1};
            long[] doneVerify = {-1};
            long[] totalSeen = {-1};
            ProgressListener.Stage[] cur = {null};
            ProgressListener l = new ProgressListener() {
                @Override public void onStage(Stage s) { stages.add(s); cur[0] = s; last[0] = 0; }
                @Override public void onProgress(long done, long total, String path) {
                    check(done >= last[0], "progresso regrediu");
                    last[0] = done;
                    totalSeen[0] = total;
                    if (cur[0] == Stage.EXTRACTING) doneExtract[0] = done;
                    if (cur[0] == Stage.VERIFYING) doneVerify[0] = done;
                }
            };
            XdvdfsExtractor.extract(new VirtualSource(f.image, 0), new DirectorySink(dir.resolve("out")),
                    ExtractionOptions.defaults(), l);
            long expectedTotal = 0;
            for (byte[] b : f.files.values()) expectedTotal += b.length;
            check(stages.equals(List.of(ProgressListener.Stage.ANALYZING, ProgressListener.Stage.CHECKING_SPACE,
                    ProgressListener.Stage.EXTRACTING, ProgressListener.Stage.VERIFYING)), "etapas: " + stages);
            check(totalSeen[0] == expectedTotal, "total " + totalSeen[0] + " esperado " + expectedTotal);
            check(doneExtract[0] == expectedTotal && doneVerify[0] == expectedTotal, "não terminou no total");
        });

        CASES.put("sem default.xex: extrai, mas avisa", dir -> {
            Fixture f = new Fixture();
            f.root.file("outro.bin", bytes(9, 100));
            f.image = XdvdfsImageBuilder.build(f.root);
            ExtractionResult r = run(f, 0, dir.resolve("out"));
            check(!r.summary().hasDefaultXex(), "não deveria achar default.xex");
            check(r.warnings().size() == 1, "esperava 1 aviso");
        });

        CASES.put("analisar não grava nada e resume a imagem", dir -> {
            Fixture f = standard();
            ImageSummary s = XdvdfsExtractor.analyze(new VirtualSource(f.image, XdvdfsLayout.XGD2.offset()));
            check(s.layout() == XdvdfsLayout.XGD2 && s.fileCount() == 6 && s.hasDefaultXex(), "resumo errado");
        });

        CASES.put("arquivo que não é XDVDFS (aleatório e vazio) é recusado com NOT_XDVDFS", dir -> {
            expectKind(XdvdfsException.Kind.NOT_XDVDFS,
                    () -> XdvdfsExtractor.analyze(new VirtualSource(bytes(7, 200_000), 0)));
            expectKind(XdvdfsException.Kind.NOT_XDVDFS,
                    () -> XdvdfsExtractor.analyze(new VirtualSource(new byte[0], 0)));
        });

        CASES.put("imagem truncada ao meio: TRUNCATED, nada gravado", dir -> {
            Fixture f = standard();
            byte[] cut = java.util.Arrays.copyOf(f.image, f.image.length / 2);
            Path dest = dir.resolve("out");
            expectKind(XdvdfsException.Kind.TRUNCATED, () -> XdvdfsExtractor.extract(new VirtualSource(cut, 0),
                    new DirectorySink(dest), ExtractionOptions.defaults(), null));
            assertNothingWritten(dest);
        });

        CASES.put("tamanho de arquivo absurdo numa entrada: TRUNCATED", dir -> {
            Fixture f = standard();
            int entry = findRootEntry(f.image, "default.xex");
            XdvdfsImageBuilder.put32(f.image, entry + 8, 0xFFFFFFF0L);
            expectKind(XdvdfsException.Kind.TRUNCATED, () -> XdvdfsExtractor.analyze(new VirtualSource(f.image, 0)));
        });

        CASES.put("falha de leitura no meio da extração: restaura o destino", dir -> {
            Fixture f = standard();
            Path dest = dir.resolve("out");
            VirtualSource faulty = new VirtualSource(f.image, 0, f.image.length / 2);
            try {
                XdvdfsExtractor.extract(faulty, new DirectorySink(dest), ExtractionOptions.defaults(), null);
                throw new AssertionError("deveria falhar");
            } catch (IOException e) {
                check(e.getMessage().contains("simulada"), "erro inesperado: " + e);
            }
            assertNothingWritten(dest);
        });

        CASES.put("cancelamento durante a extração: CANCELLED e destino limpo", dir -> {
            Fixture f = standard();
            Path dest = dir.resolve("out");
            int[] calls = {0};
            ProgressListener l = new ProgressListener() {
                @Override public void onProgress(long d, long t, String p) { calls[0]++; }
                @Override public boolean isCancelled() { return calls[0] >= 3; }
            };
            expectKind(XdvdfsException.Kind.CANCELLED, () -> XdvdfsExtractor.extract(new VirtualSource(f.image, 0),
                    new DirectorySink(dest), ExtractionOptions.defaults(), l));
            assertNothingWritten(dest);
        });

        CASES.put("espaço insuficiente é detectado antes de gravar; espaço exato passa", dir -> {
            Fixture f = standard();
            long total = 0;
            for (byte[] b : f.files.values()) total += b.length;
            Path dest = dir.resolve("out");
            long finalTotal = total;
            expectKind(XdvdfsException.Kind.INSUFFICIENT_SPACE, () -> XdvdfsExtractor.extract(
                    new VirtualSource(f.image, 0), new DirectorySink(dest),
                    ExtractionOptions.defaults().withAvailableBytes(finalTotal - 1), null));
            assertNothingWritten(dest);
            ExtractionResult r = XdvdfsExtractor.extract(new VirtualSource(f.image, 0), new DirectorySink(dest),
                    ExtractionOptions.defaults().withAvailableBytes(finalTotal), null);
            assertTree(dest, f, r);
        });

        CASES.put("erro de gravação (disco cheio) no meio: propaga e restaura", dir -> {
            Fixture f = standard();
            Path dest = dir.resolve("out");
            ExtractionSink full = new DelegatingSink(new DirectorySink(dest)) {
                long written;
                @Override public OutputStream createFile(String p) throws IOException {
                    return new FilterOutputStream(super.createFile(p)) {
                        @Override public void write(byte[] b, int off, int len) throws IOException {
                            written += len;
                            if (written > 3 * 1024 * 1024) throw new IOException("No space left on device");
                            out.write(b, off, len);
                        }
                    };
                }
            };
            try {
                XdvdfsExtractor.extract(new VirtualSource(f.image, 0), full, ExtractionOptions.defaults(), null);
                throw new AssertionError("deveria falhar");
            } catch (IOException e) {
                check(e.getMessage().contains("No space left"), "erro inesperado: " + e);
            }
            assertNothingWritten(dest);
        });

        CASES.put("destino não vazio: DESTINATION_NOT_EMPTY, nada alterado", dir -> {
            Fixture f = standard();
            Path dest = dir.resolve("out");
            Files.createDirectories(dest);
            Files.write(dest.resolve("existente.txt"), "meu arquivo".getBytes(StandardCharsets.UTF_8));
            expectKind(XdvdfsException.Kind.DESTINATION_NOT_EMPTY, () -> run(f, 0, dest));
            check(new String(Files.readAllBytes(dest.resolve("existente.txt")), StandardCharsets.UTF_8)
                    .equals("meu arquivo"), "arquivo existente foi alterado");
            try (Stream<Path> s = Files.list(dest)) {
                check(s.count() == 1, "o destino ganhou itens");
            }
        });

        for (String bad : new String[]{"..", "a/b", "x\\y", "ctrl\u0001"}) {
            CASES.put("nome malicioso " + printable(bad) + ": UNSAFE_PATH, nada fora do destino", dir -> {
                Fixture f = new Fixture();
                f.root.file(bad, bytes(11, 64));
                f.image = XdvdfsImageBuilder.build(f.root);
                Path dest = dir.resolve("sub").resolve("out");
                expectKind(XdvdfsException.Kind.UNSAFE_PATH, () -> run(f, 0, dest));
                check(!Files.exists(dir.resolve("sub")), "algo foi criado fora do destino");
            });
        }

        CASES.put("ciclo na árvore do diretório: INVALID_ENTRY sem laço infinito", dir -> {
            Fixture f = new Fixture();
            f.root.file("a.bin", bytes(1, 10)).file("b.bin", bytes(2, 10)).file("c.bin", bytes(3, 10));
            f.image = XdvdfsImageBuilder.build(f.root);
            int entry = findRootEntry(f.image, "a.bin");
            int tableStart = rootTableStart(f.image);
            int rel = entry - tableStart;
            check(rel > 0, "a.bin não deveria ser a raiz da árvore");
            XdvdfsImageBuilder.put16(f.image, entry, rel / 4); // left aponta para si mesmo
            expectKind(XdvdfsException.Kind.INVALID_ENTRY, () -> XdvdfsExtractor.analyze(new VirtualSource(f.image, 0)));
        });

        CASES.put("nomes duplicados (sem diferenciar maiúsculas): INVALID_ENTRY", dir -> {
            Fixture f = new Fixture();
            f.root.file("A.BIN", bytes(1, 10)).file("a.bin", bytes(2, 10));
            f.image = XdvdfsImageBuilder.build(f.root);
            expectKind(XdvdfsException.Kind.INVALID_ENTRY, () -> run(f, 0, dir.resolve("out")));
        });

        CASES.put("profundidade acima do limite: LIMIT_EXCEEDED", dir -> {
            Fixture f = new Fixture();
            XdvdfsImageBuilder.Node n = f.root;
            for (int i = 0; i < XdvdfsImage.MAX_DEPTH + 6; i++) n = n.dir("d" + i);
            n.file("fim.bin", bytes(1, 10));
            f.image = XdvdfsImageBuilder.build(f.root);
            expectKind(XdvdfsException.Kind.LIMIT_EXCEEDED, () -> XdvdfsExtractor.analyze(new VirtualSource(f.image, 0)));
        });

        CASES.put("verificação por releitura detecta corrupção na gravação", dir -> {
            Fixture f = standard();
            Path dest = dir.resolve("out");
            ExtractionSink tamper = new DelegatingSink(new DirectorySink(dest)) {
                @Override public OutputStream createFile(String p) throws IOException {
                    OutputStream real = super.createFile(p);
                    if (!p.equals("default.xex")) return real;
                    return new FilterOutputStream(real) {
                        @Override public void write(byte[] b, int off, int len) throws IOException {
                            byte[] copy = java.util.Arrays.copyOfRange(b, off, off + len);
                            copy[100] ^= 0x01;
                            out.write(copy, 0, len);
                        }
                    };
                }
            };
            expectKind(XdvdfsException.Kind.VERIFICATION_FAILED, () -> XdvdfsExtractor.extract(
                    new VirtualSource(f.image, 0), tamper, ExtractionOptions.defaults(), null));
            assertNothingWritten(dest);
        });
    }

    // ---------------- utilidades de teste ----------------

    /** Sink que delega a outro; permite sobrescrever só createFile. */
    private static class DelegatingSink implements ExtractionSink {
        private final ExtractionSink inner;
        DelegatingSink(ExtractionSink inner) { this.inner = inner; }
        @Override public boolean isEmpty() throws IOException { return inner.isEmpty(); }
        @Override public void createDirectory(String p) throws IOException { inner.createDirectory(p); }
        @Override public OutputStream createFile(String p) throws IOException { return inner.createFile(p); }
        @Override public InputStream openFile(String p) throws IOException { return inner.openFile(p); }
        @Override public void rollback(List<String> c) throws IOException { inner.rollback(c); }
    }

    private static int rootTableStart(byte[] image) {
        int d0 = 32 * 2048;
        long sector = (image[d0 + 0x14] & 0xFFL) | ((image[d0 + 0x15] & 0xFFL) << 8)
                | ((image[d0 + 0x16] & 0xFFL) << 16) | ((image[d0 + 0x17] & 0xFFL) << 24);
        return (int) (sector * 2048);
    }

    /** Posição absoluta (na imagem) do cabeçalho da entrada com esse nome na tabela raiz. */
    private static int findRootEntry(byte[] image, String name) {
        byte[] nm = name.getBytes(StandardCharsets.ISO_8859_1);
        int start = rootTableStart(image);
        for (int i = start + 14; i < start + 2048 - nm.length; i++) {
            boolean ok = true;
            for (int k = 0; k < nm.length && ok; k++) ok = image[i + k] == nm[k];
            if (ok) return i - 14;
        }
        throw new AssertionError("entrada não encontrada: " + name);
    }

    private static String printable(String s) {
        return "\"" + s.replace("\u0001", "<0x01>") + "\"";
    }

    private static void deleteRecursively(Path root) throws IOException {
        if (!Files.exists(root)) return;
        try (Stream<Path> s = Files.walk(root)) {
            s.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }
    }

    public static void main(String[] args) throws Exception {
        int failed = 0;
        for (Map.Entry<String, TestCase> c : CASES.entrySet()) {
            Path dir = Files.createTempDirectory("xdvdfs-test");
            try {
                c.getValue().run(dir);
                System.out.println("PASSOU  " + c.getKey());
            } catch (Throwable t) {
                failed++;
                System.out.println("FALHOU  " + c.getKey() + "\n        -> " + t);
                t.printStackTrace(System.out);
            } finally {
                deleteRecursively(dir);
            }
        }
        System.out.println();
        System.out.println((CASES.size() - failed) + " de " + CASES.size() + " testes passaram.");
        System.exit(failed == 0 ? 0 : 1);
    }
}
