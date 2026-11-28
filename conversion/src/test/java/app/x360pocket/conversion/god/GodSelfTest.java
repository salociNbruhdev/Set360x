package app.x360pocket.conversion.god;

import app.x360pocket.conversion.xdvdfs.ProgressListener;
import app.x360pocket.conversion.xdvdfs.RandomAccessSource;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Stream;

/** Testes da camada de dados do GOD. Executados por tools/run-jvm-tests.sh. */
public final class GodSelfTest {
    interface TestCase { void run(Path dir) throws Exception; }

    static final Map<String, TestCase> CASES = new LinkedHashMap<>();

    private static byte[] sha1(byte[] d, int off, int len) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-1");
        md.update(d, off, len);
        return md.digest();
    }

    private static byte[] block(long pos, long dataBytes) {
        byte[] b = new byte[4096];
        for (int i = 0; i < 4096 && pos + i < dataBytes; i++) b[i] = PatternSource.at(pos + i);
        return b; // restante zerado (preenchimento)
    }

    private static void check(boolean c, String m) { if (!c) throw new AssertionError(m); }

    private static GodResult write(long dataBytes, Path dir, ProgressListener l) throws IOException {
        return GodWriter.write(new PatternSource(dataBytes), 0, dataBytes, new DirectoryPartStore(dir.resolve("out")), l);
    }

    private static void verify(long dataBytes, Path dir, GodResult r) throws IOException {
        GodVerifier.verify(new PatternSource(dataBytes), 0, dataBytes, new DirectoryPartStore(dir.resolve("out")), r, null);
    }

    /** Conferência manual do layout documentado, lendo bytes brutos do arquivo (sem usar GodVerifier). */
    private static void checkLayoutManually(Path part, long firstVolBlock, long blocks, long dataBytes, boolean hasChainSlot) throws Exception {
        long expectedSize = 4096 + ((blocks + 203) / 204) * 4096 + blocks * 4096;
        check(Files.size(part) == expectedSize, "tamanho " + Files.size(part) + " esperado " + expectedSize);
        try (RandomAccessFile f = new RandomAccessFile(part.toFile(), "r")) {
            byte[] master = new byte[4096];
            f.readFully(master);
            long subCount = (blocks + 203) / 204;
            for (long s = 0; s < subCount; s++) {
                long base = 4096 + s * (4096 + 204 * 4096L);
                f.seek(base);
                byte[] sub = new byte[4096];
                f.readFully(sub);
                check(Arrays.equals(sha1(sub, 0, 4096), Arrays.copyOfRange(master, (int) s * 20, (int) s * 20 + 20)),
                        "mestra x sub " + s);
                long n = Math.min(204, blocks - s * 204);
                for (long k : new long[]{0, n - 1}) {
                    byte[] b = new byte[4096];
                    f.seek(base + 4096 + k * 4096);
                    f.readFully(b);
                    long volPos = (firstVolBlock + s * 204 + k) * 4096;
                    check(Arrays.equals(b, block(volPos, dataBytes)), "conteúdo do bloco");
                    check(Arrays.equals(sha1(b, 0, 4096), Arrays.copyOfRange(sub, (int) k * 20, (int) k * 20 + 20)), "hash do bloco");
                }
                for (int i = (int) n * 20; i < 4096; i++) check(sub[i] == 0, "resto da lista deve ser zero");
            }
            int used = (int) subCount * 20 + (hasChainSlot ? 20 : 0);
            for (int i = used; i < 4096; i++) check(master[i] == 0, "resto da lista mestra deve ser zero");
        }
    }

    static {
        CASES.put("GOD: parte única com último bloco parcial (preenchido com zeros), layout conferido byte a byte", dir -> {
            long data = 3 * 4096 + 100;
            GodResult r = write(data, dir, null);
            check(r.partCount() == 1 && r.blockCount() == 4, "contagens");
            Path part = dir.resolve("out/Data0000");
            checkLayoutManually(part, 0, 4, data, false);
            check(Arrays.equals(r.rootMhtDigest(), sha1(Files.readAllBytes(part), 0, 4096)), "raiz = SHA-1 da lista mestra");
            verify(data, dir, r);
        });

        CASES.put("GOD: fronteiras de subtrecho (204 e 205 blocos)", dir -> {
            for (long blocks : new long[]{204, 205}) {
                Path d = Files.createTempDirectory(dir, "b" + blocks);
                long data = blocks * 4096;
                GodResult r = write(data, d, null);
                checkLayoutManually(d.resolve("out/Data0000"), 0, blocks, data, false);
                verify(data, d, r);
            }
        });

        CASES.put("GOD: último bloco parcial depois de um subtrecho cheio (buffer reaproveitado não vaza dados antigos)", dir -> {
            long data = 205L * 4096 + 100; // 2º subtrecho com 2 blocos, o último parcial
            GodResult r = write(data, dir, null);
            checkLayoutManually(dir.resolve("out/Data0000"), 0, 206, data, false);
            verify(data, dir, r);
        });

        CASES.put("GOD: duas partes (41422 blocos): tamanhos, encadeamento e raiz", dir -> {
            long blocks = 41412 + 10;
            long data = blocks * 4096;
            long[] seen = {0};
            GodResult r = write(data, dir, new ProgressListener() {
                @Override public void onProgress(long d, long t, String p) { check(d >= seen[0], "regrediu"); seen[0] = d; }
            });
            check(seen[0] == data, "progresso não terminou no total");
            check(r.partCount() == 2, "partes");
            Path p0 = dir.resolve("out/Data0000"), p1 = dir.resolve("out/Data0001");
            check(Files.size(p0) == 4096 + 203L * (4096 + 204 * 4096L), "tamanho da parte 0");
            checkLayoutManually(p1, 41412, 10, data, false);
            // encadeamento: a lista mestra da parte 0 tem, após os 203 hashes, o SHA-1 da lista mestra da parte 1
            byte[] m0 = new byte[4096];
            try (RandomAccessFile f = new RandomAccessFile(p0.toFile(), "r")) { f.readFully(m0); }
            byte[] m1 = new byte[4096];
            try (RandomAccessFile f = new RandomAccessFile(p1.toFile(), "r")) { f.readFully(m1); }
            check(Arrays.equals(Arrays.copyOfRange(m0, 203 * 20, 204 * 20), sha1(m1, 0, 4096)), "encadeamento");
            check(Arrays.equals(r.rootMhtDigest(), sha1(m0, 0, 4096)), "raiz = SHA-1 da mestra da parte 0 encadeada");
            verify(data, dir, r);
        });

        CASES.put("GOD: verificador detecta corrupção (dado, lista de subtrecho, encadeamento)", dir -> {
            long data = (41412L + 5) * 4096;
            GodResult r = write(data, dir, null);
            Path p0 = dir.resolve("out/Data0000");
            long[] offsets = {
                    4096 + 4096 + 777,          // bloco de dados do 1º subtrecho
                    4096 + 100,                 // lista do 1º subtrecho
                    203 * 20 + 3,               // slot de encadeamento na mestra da parte 0
            };
            for (long off : offsets) {
                try (RandomAccessFile f = new RandomAccessFile(p0.toFile(), "rw")) {
                    f.seek(off);
                    int v = f.read();
                    f.seek(off);
                    f.write(v ^ 0x01);
                }
                try {
                    verify(data, dir, r);
                    throw new AssertionError("não detectou corrupção em " + off);
                } catch (GodException e) {
                    check(e.kind() == GodException.Kind.VERIFICATION_FAILED, "tipo " + e.kind());
                }
                try (RandomAccessFile f = new RandomAccessFile(p0.toFile(), "rw")) {
                    f.seek(off);
                    int v = f.read();
                    f.seek(off);
                    f.write(v ^ 0x01); // desfaz
                }
            }
            verify(data, dir, r); // sem corrupção volta a passar
        });

        CASES.put("GOD: cancelamento remove as partes criadas", dir -> {
            long data = 5000L * 4096;
            int[] calls = {0};
            try {
                write(data, dir, new ProgressListener() {
                    @Override public void onProgress(long d, long t, String p) { calls[0]++; }
                    @Override public boolean isCancelled() { return calls[0] >= 3; }
                });
                throw new AssertionError("deveria cancelar");
            } catch (GodException e) {
                check(e.kind() == GodException.Kind.CANCELLED, "tipo");
            }
            check(!Files.exists(dir.resolve("out")), "partes deveriam ter sido removidas");
        });

        CASES.put("GOD: erro de gravação no meio restaura o destino", dir -> {
            long data = 5000L * 4096;
            PartStore failing = new PartStore() {
                final DirectoryPartStore real = new DirectoryPartStore(dir.resolve("out"));
                @Override public PositionalOutput createPart(int i) throws IOException {
                    PositionalOutput o = real.createPart(i);
                    return new PositionalOutput() {
                        long written;
                        @Override public void writeAt(long pos, byte[] b, int off, int len) throws IOException {
                            written += len;
                            if (written > 2 * 1024 * 1024) throw new IOException("No space left on device");
                            o.writeAt(pos, b, off, len);
                        }
                        @Override public void close() throws IOException { o.close(); }
                    };
                }
                @Override public InputStream openPart(int i) throws IOException { return real.openPart(i); }
                @Override public void deleteParts(int c) throws IOException { real.deleteParts(c); }
            };
            try {
                GodWriter.write(new PatternSource(data), 0, data, failing, null);
                throw new AssertionError("deveria falhar");
            } catch (IOException e) {
                check(e.getMessage().contains("No space left"), "erro: " + e);
            }
            check(!Files.exists(dir.resolve("out")), "destino deveria estar limpo");
        });

        CASES.put("GOD: argumentos inválidos (volume vazio / além do arquivo)", dir -> {
            for (long[] a : new long[][]{{0, 0}, {0, 999999}}) {
                try {
                    GodWriter.write(new PatternSource(1000), a[0], a[1], new DirectoryPartStore(dir.resolve("out")), null);
                    throw new AssertionError("deveria recusar");
                } catch (GodException e) {
                    check(e.kind() == GodException.Kind.INVALID_ARGUMENT, "tipo");
                }
            }
            check(!Files.exists(dir.resolve("out")), "nada deveria ser criado");
        });

        CASES.put("GOD: ISO XDVDFS sintética (XGD3) → partes; conteúdo = bytes da ISO a partir do deslocamento do layout", dir -> {
            app.x360pocket.conversion.xdvdfs.XdvdfsSelfTest.Fixture f = app.x360pocket.conversion.xdvdfs.XdvdfsSelfTest.standard();
            long base = 0x02080000L;
            RandomAccessSource iso = new RandomAccessSource() {
                @Override public long length() { return base + f.image.length; }
                @Override public void readFully(long off, byte[] dst, int d, int len) throws IOException {
                    if (off + len > length()) throw new java.io.EOFException();
                    for (int i = 0; i < len; i++) {
                        long p = off + i;
                        dst[d + i] = p < base ? 0 : f.image[(int) (p - base)];
                    }
                }
                @Override public void close() { }
            };
            GodConverter.Outcome o = GodConverter.convert(iso, new DirectoryPartStore(dir.resolve("out")), false, null);
            check(o.result().partCount() == 1, "partes");
            check(o.dataBytes() == f.image.length, "volume = imagem a partir do layout");
            check(o.warnings().stream().anyMatch(w -> w.contains("sem cabeçalho GOD")), "aviso do cabeçalho ausente");
            byte[] part = Files.readAllBytes(dir.resolve("out/Data0000"));
            // primeiro bloco de dados fica em 0x2000; deve ser o início do volume XDVDFS
            check(Arrays.equals(Arrays.copyOfRange(part, 0x2000, 0x2000 + 4096), Arrays.copyOfRange(f.image, 0, 4096)), "primeiro bloco");

            // com redução: nunca maior que sem redução e ainda verificado
            Path d2 = Files.createTempDirectory(dir, "trim");
            GodConverter.Outcome t = GodConverter.convert(iso, new DirectoryPartStore(d2.resolve("out")), true, null);
            check(t.dataBytes() <= o.dataBytes() && t.dataBytes() % 2048 == 0, "redução");
            check(t.warnings().stream().anyMatch(w -> w.contains("Redução ativada")), "aviso de redução");
        });

        CASES.put("GOD: arquivo que não é XDVDFS é recusado antes de gravar", dir -> {
            try {
                GodConverter.convert(new PatternSource(300_000), new DirectoryPartStore(dir.resolve("out")), false, null);
                throw new AssertionError("deveria recusar");
            } catch (app.x360pocket.conversion.xdvdfs.XdvdfsException e) {
                check(e.kind() == app.x360pocket.conversion.xdvdfs.XdvdfsException.Kind.NOT_XDVDFS, "tipo");
            }
            check(!Files.exists(dir.resolve("out")), "nada deveria ser criado");
        });
    }

    private static void deleteRecursively(Path root) throws IOException {
        if (!Files.exists(root)) return;
        try (Stream<Path> s = Files.walk(root)) {
            s.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }
    }

    /** Executa os casos e devolve quantos falharam. */
    public static int runAll() throws Exception {
        int failed = 0;
        for (Map.Entry<String, TestCase> c : CASES.entrySet()) {
            Path dir = Files.createTempDirectory("god-test");
            long t0 = System.nanoTime();
            try {
                c.getValue().run(dir);
                System.out.println("PASSOU  " + c.getKey() + "  (" + (System.nanoTime() - t0) / 1_000_000 + " ms)");
            } catch (Throwable t) {
                failed++;
                System.out.println("FALHOU  " + c.getKey() + "\n        -> " + t);
                t.printStackTrace(System.out);
            } finally {
                deleteRecursively(dir);
            }
        }
        System.out.println(CASES.size() - failed + " de " + CASES.size() + " testes GOD passaram.");
        return failed;
    }

    public static void main(String[] args) throws Exception {
        System.exit(runAll() == 0 ? 0 : 1);
    }
}
