package app.x360pocket.ftp;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Testes do cliente FTP contra um servidor falso em loopback. Executados por tools/run-jvm-tests.sh. */
public final class FtpSelfTest {
    interface TestCase { void run() throws Exception; }
    interface Thrower { void run() throws Exception; }

    private static final Map<String, TestCase> CASES = new LinkedHashMap<>();

    private static void check(boolean c, String m) { if (!c) throw new AssertionError(m); }

    private static FtpException expect(FtpException.Kind kind, Thrower t) throws Exception {
        try {
            t.run();
        } catch (FtpException e) {
            check(e.kind() == kind, "esperado " + kind + " mas veio " + e.kind() + ": " + e.getMessage());
            return e;
        }
        throw new AssertionError("esperava FtpException " + kind);
    }

    private static String sha(byte[] d) throws Exception {
        return Arrays.toString(MessageDigest.getInstance("SHA-256").digest(d));
    }

    private static FtpClient connected(FakeFtpServer s) throws Exception {
        FtpClient c = new FtpClient(s.config());
        c.connect();
        return c;
    }

    private static List<String> names(FtpListing l) {
        List<String> n = new ArrayList<>();
        for (FtpEntry e : l.entries()) n.add((e.isDirectory() ? "[D]" : "[F]") + e.name() + ":" + e.size());
        java.util.Collections.sort(n);
        return n;
    }

    static {
        CASES.put("conecta, autentica e a senha nunca aparece no registro de comandos", () -> {
            try (FakeFtpServer s = new FakeFtpServer()) {
                List<String> sent = new ArrayList<>();
                FtpClient c = new FtpClient(s.config());
                c.setCommandLog(sent::add);
                c.connect();
                check(c.isUsable() && c.pwd().equals("/"), "estado");
                c.close();
                check(sent.contains("PASS ****") && sent.stream().noneMatch(x -> x.contains("xbox") && x.startsWith("PASS")), "senha vazou no log do cliente");
                check(s.log.contains("PASS ****"), "servidor deveria ter recebido PASS");
                check(!s.config().toString().contains("xbox\"") && !new FtpConfig("h", 21, "u", "segredo123").toString().contains("segredo123"), "toString vaza senha");
            }
        });

        CASES.put("senha incorreta: AUTH_FAILED", () -> {
            try (FakeFtpServer s = new FakeFtpServer()) {
                FtpConfig bad = new FtpConfig("127.0.0.1", s.port(), "xbox", "errada", 2000, 2000, "", StandardCharsets.UTF_8);
                expect(FtpException.Kind.AUTH_FAILED, () -> new FtpClient(bad).connect());
            }
        });

        CASES.put("porta fechada: CONNECTION_FAILED; servidor mudo: TIMEOUT", () -> {
            int port;
            try (ServerSocket ss = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) { port = ss.getLocalPort(); }
            FtpConfig closed = new FtpConfig("127.0.0.1", port, "a", "b", 1000, 1000, "", StandardCharsets.UTF_8);
            expect(FtpException.Kind.CONNECTION_FAILED, () -> new FtpClient(closed).connect());
            try (FakeFtpServer s = new FakeFtpServer()) {
                s.silent = true;
                FtpConfig quick = new FtpConfig("127.0.0.1", s.port(), "xbox", "xbox", 1000, 300, "", StandardCharsets.UTF_8);
                expect(FtpException.Kind.TIMEOUT, () -> new FtpClient(quick).connect());
            }
        });

        CASES.put("servidor que não é FTP: PROTOCOL_ERROR", () -> {
            try (ServerSocket ss = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
                Thread t = new Thread(() -> {
                    try (java.net.Socket c = ss.accept()) {
                        c.getOutputStream().write("HTTP/1.1 400 Bad Request\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                        Thread.sleep(300);
                    } catch (Exception ignored) { }
                });
                t.setDaemon(true);
                t.start();
                FtpConfig cfg = new FtpConfig("127.0.0.1", ss.getLocalPort(), "a", "b", 1000, 1000, "", StandardCharsets.UTF_8);
                expect(FtpException.Kind.PROTOCOL_ERROR, () -> new FtpClient(cfg).connect());
            }
        });

        CASES.put("listagem por MLSD (sem entradas '.'/'..') e por LIST estilo Unix e DOS", () -> {
            try (FakeFtpServer s = new FakeFtpServer()) {
                s.dirs.add("/Hdd1"); s.dirs.add("/Usb0");
                s.files.put("/leia me.txt", FakeFtpServer.bytes(1, 123));
                List<String> expected = Arrays.asList("[D]Hdd1:0", "[D]Usb0:0", "[F]leia me.txt:123");
                try (FtpClient c = connected(s)) {
                    FtpListing l = c.list("/");
                    check(l.viaMlsd() && l.unparsed().isEmpty() && names(l).equals(expected), "MLSD: " + names(l));
                }
                s.mlsd = false;
                try (FtpClient c = connected(s)) {
                    FtpListing l = c.list("/");
                    check(!l.viaMlsd() && l.unparsed().isEmpty() && names(l).equals(expected), "LIST unix: " + names(l));
                }
                s.dosList = true;
                try (FtpClient c = connected(s)) {
                    FtpListing l = c.list("/");
                    List<String> dos = Arrays.asList("[D]Hdd1:-1", "[D]Usb0:-1", "[F]leia me.txt:123");
                    check(names(l).equals(dos), "LIST dos: " + names(l));
                }
            }
        });

        CASES.put("parser: nomes com espaços, links simbólicos e linhas não entendidas são reportadas", () -> {
            FtpListing l = FtpListParser.parseLines(Arrays.asList(
                    "total 8",
                    "-rw-r--r--   1 owner group     1048576 Mar  3 2025 meu jogo.iso",
                    "lrwxrwxrwx   1 owner group          4 Mar  3 12:30 atalho -> alvo",
                    "drwxr-xr-x   2 owner group          0 Mar  3 12:30 Games",
                    "linha totalmente estranha"), false);
            check(names(l).equals(Arrays.asList("[D]Games:0", "[F]atalho:4", "[F]meu jogo.iso:1048576")), names(l).toString());
            check(l.unparsed().size() == 1, "deveria reportar 1 linha não entendida");
        });

        CASES.put("navegação e gerenciamento: cwd/pwd, mkdir, ensureDirectory, rename, delete, rmdir", () -> {
            try (FakeFtpServer s = new FakeFtpServer(); FtpClient c = connected(s)) {
                c.mkdir("/Games");
                c.ensureDirectory("/Games");        // já existe: ok
                c.ensureDirectory("/Games/Novo");   // cria
                c.cwd("/Games");
                check(c.pwd().equals("/Games"), "pwd");
                s.files.put("/Games/a.bin", FakeFtpServer.bytes(1, 10));
                c.rename("/Games/a.bin", "/Games/b.bin");
                check(s.files.containsKey("/Games/b.bin") && !s.files.containsKey("/Games/a.bin"), "rename");
                c.deleteFile("/Games/b.bin");
                c.removeDirectory("/Games/Novo");
                check(s.files.isEmpty() && !s.dirs.contains("/Games/Novo"), "delete/rmdir");
                FtpException e = expect(FtpException.Kind.REMOTE_REFUSED, () -> c.cwd("/inexistente"));
                check(e.replyCode() == 550 && c.isUsable(), "recusa de comando não deve derrubar a conexão");
            }
        });

        CASES.put("upload com SIZE: SIZE_MATCHED; sem SIZE: UNVERIFIABLE", () -> {
            byte[] data = FakeFtpServer.bytes(7, 300_000);
            try (FakeFtpServer s = new FakeFtpServer(); FtpClient c = connected(s)) {
                Verification v = c.upload(new ByteArrayInputStream(data), "/up.bin", 0, data.length, FtpProgress.NONE);
                check(v == Verification.SIZE_MATCHED && Arrays.equals(s.files.get("/up.bin"), data), "upload com SIZE");
            }
            try (FakeFtpServer s = new FakeFtpServer()) {
                s.size = false;
                try (FtpClient c = connected(s)) {
                    Verification v = c.upload(new ByteArrayInputStream(data), "/up.bin", 0, data.length, FtpProgress.NONE);
                    check(v == Verification.UNVERIFIABLE && Arrays.equals(s.files.get("/up.bin"), data), "upload sem SIZE");
                }
            }
        });

        CASES.put("verificação detecta tamanho divergente no console (upload) e download truncado com 226", () -> {
            byte[] data = FakeFtpServer.bytes(21, 200_000);
            try (FakeFtpServer s = new FakeFtpServer(); FtpClient c = connected(s)) {
                s.sizeLie = 1;
                FtpException e = expect(FtpException.Kind.VERIFICATION_FAILED,
                        () -> c.upload(new ByteArrayInputStream(data), "/v.bin", 0, data.length, FtpProgress.NONE));
                check(c.isUsable(), "falha de verificação não derruba a conexão");
            }
            try (FakeFtpServer s = new FakeFtpServer(); FtpClient c = connected(s)) {
                s.files.put("/t.bin", data);
                s.shortDownloadBy = 5000;
                FtpException e = expect(FtpException.Kind.CONNECTION_LOST,
                        () -> c.download("/t.bin", new ByteArrayOutputStream(), 0, FtpProgress.NONE));
                check(e.getMessage().contains("incompleto"), e.getMessage());
            }
        });

        CASES.put("download de 5 MiB: bytes idênticos, progresso monotônico até o total", () -> {
            byte[] data = FakeFtpServer.bytes(9, 5 * 1024 * 1024 + 123);
            try (FakeFtpServer s = new FakeFtpServer(); FtpClient c = connected(s)) {
                s.files.put("/big.bin", data);
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                long[] last = {-1};
                long[] total = {-2};
                Verification v = c.download("/big.bin", out, 0, new FtpProgress() {
                    @Override public void onBytes(long done, long t) { check(done >= last[0], "regrediu"); last[0] = done; total[0] = t; }
                });
                check(v == Verification.SIZE_MATCHED && sha(out.toByteArray()).equals(sha(data)), "conteúdo");
                check(last[0] == data.length && total[0] == data.length, "progresso final");
            }
        });

        CASES.put("download interrompido pela rede e retomado com REST: arquivo final idêntico", () -> {
            byte[] data = FakeFtpServer.bytes(11, 3 * 1024 * 1024);
            try (FakeFtpServer s = new FakeFtpServer()) {
                s.files.put("/g.bin", data);
                s.dropDownloadAfter = 1_000_000;
                ByteArrayOutputStream partial = new ByteArrayOutputStream();
                FtpClient c1 = connected(s);
                FtpException e = expect(FtpException.Kind.CONNECTION_LOST, () -> c1.download("/g.bin", partial, 0, FtpProgress.NONE));
                check(e.isRetryable() && !c1.isUsable(), "falha deve ser retryable e invalidar a conexão");
                check(partial.size() == 1_000_000, "bytes parciais: " + partial.size());
                c1.close();
                try (FtpClient c2 = connected(s)) {
                    Verification v = c2.download("/g.bin", partial, partial.size(), FtpProgress.NONE);
                    check(v == Verification.SIZE_MATCHED, "verificação");
                }
                check(sha(partial.toByteArray()).equals(sha(data)), "arquivo retomado difere do original");
            }
        });

        CASES.put("upload interrompido e retomado (SIZE remoto + REST): arquivo final idêntico", () -> {
            byte[] data = FakeFtpServer.bytes(13, 2 * 1024 * 1024);
            try (FakeFtpServer s = new FakeFtpServer()) {
                s.dropUploadAfter = 700_000;
                FtpClient c1 = connected(s);
                expect(FtpException.Kind.CONNECTION_LOST, () -> c1.upload(new ByteArrayInputStream(data), "/u.bin", 0, data.length, FtpProgress.NONE));
                c1.close();
                check(s.files.get("/u.bin").length == 700_000, "parcial no servidor");
                try (FtpClient c2 = connected(s)) {
                    long remote = c2.size("/u.bin");
                    check(remote == 700_000, "SIZE remoto");
                    ByteArrayInputStream rest = new ByteArrayInputStream(data, (int) remote, data.length - (int) remote);
                    Verification v = c2.upload(rest, "/u.bin", remote, data.length, FtpProgress.NONE);
                    check(v == Verification.SIZE_MATCHED, "verificação");
                }
                check(Arrays.equals(s.files.get("/u.bin"), data), "arquivo remoto difere após retomada");
            }
        });

        CASES.put("servidor sem REST: RESUME_UNSUPPORTED e a conexão continua utilizável", () -> {
            try (FakeFtpServer s = new FakeFtpServer(); FtpClient c = connected(s)) {
                s.rest = false;
                s.files.put("/x.bin", FakeFtpServer.bytes(1, 1000));
                expect(FtpException.Kind.RESUME_UNSUPPORTED,
                        () -> c.download("/x.bin", new ByteArrayOutputStream(), 500, FtpProgress.NONE));
                check(c.isUsable() && c.pwd().equals("/"), "conexão deveria continuar boa");
            }
        });

        CASES.put("cancelamento no meio do download: CANCELLED e conexão descartada", () -> {
            byte[] data = FakeFtpServer.bytes(15, 4 * 1024 * 1024);
            try (FakeFtpServer s = new FakeFtpServer(); FtpClient c = connected(s)) {
                s.files.put("/c.bin", data);
                long[] seen = {0};
                expect(FtpException.Kind.CANCELLED, () -> c.download("/c.bin", new ByteArrayOutputStream(), 0, new FtpProgress() {
                    @Override public void onBytes(long d, long t) { seen[0] = d; }
                    @Override public boolean isCancelled() { return seen[0] > 100_000; }
                }));
                check(!c.isUsable(), "após cancelar, a conexão deve ser recriada");
            }
        });

        CASES.put("arquivo inexistente: REMOTE_REFUSED 550 sem derrubar a conexão; PASV recusado é explicado", () -> {
            try (FakeFtpServer s = new FakeFtpServer(); FtpClient c = connected(s)) {
                FtpException e = expect(FtpException.Kind.REMOTE_REFUSED,
                        () -> c.download("/nao-existe.bin", new ByteArrayOutputStream(), 0, FtpProgress.NONE));
                check(e.replyCode() == 550 && c.isUsable(), "550");
                s.pasv = false;
                FtpException p = expect(FtpException.Kind.REMOTE_REFUSED, () -> c.list("/"));
                check(p.getMessage().contains("passivo"), "mensagem deveria explicar o modo passivo: " + p.getMessage());
            }
        });

        CASES.put("diretório inicial configurado é aplicado no login", () -> {
            try (FakeFtpServer s = new FakeFtpServer()) {
                s.dirs.add("/Hdd1");
                FtpConfig cfg = new FtpConfig("127.0.0.1", s.port(), "xbox", "xbox", 2000, 2000, "/Hdd1", StandardCharsets.UTF_8);
                try (FtpClient c = new FtpClient(cfg)) {
                    c.connect();
                    check(c.pwd().equals("/Hdd1"), "pwd");
                }
            }
        });
    }

    public static void main(String[] args) {
        int failed = 0;
        for (Map.Entry<String, TestCase> c : CASES.entrySet()) {
            long t0 = System.nanoTime();
            try {
                c.getValue().run();
                System.out.println("PASSOU  " + c.getKey() + "  (" + (System.nanoTime() - t0) / 1_000_000 + " ms)");
            } catch (Throwable t) {
                failed++;
                System.out.println("FALHOU  " + c.getKey() + "\n        -> " + t);
                t.printStackTrace(System.out);
            }
        }
        System.out.println(CASES.size() - failed + " de " + CASES.size() + " testes FTP passaram.");
        System.exit(failed == 0 ? 0 : 1);
    }
}
