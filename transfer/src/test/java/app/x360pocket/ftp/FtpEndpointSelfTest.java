package app.x360pocket.ftp;

import app.x360pocket.transfer.ConflictPolicy;
import app.x360pocket.transfer.FtpEndpoint;
import app.x360pocket.transfer.ItemSnapshot;
import app.x360pocket.transfer.JobSnapshot;
import app.x360pocket.transfer.JobSpec;
import app.x360pocket.transfer.JobState;
import app.x360pocket.transfer.LocalEndpoint;
import app.x360pocket.transfer.TransferException;
import app.x360pocket.transfer.TransferQueue;
import app.x360pocket.transfer.VerificationLevel;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/** Testes do adaptador FTP da fila contra o servidor falso (loopback). Não substitui teste em console real. */
@SuppressWarnings("try")
public final class FtpEndpointSelfTest {
    interface TestCase { void run(Path dir, FakeFtpServer s) throws Exception; }

    static final Map<String, TestCase> CASES = new LinkedHashMap<>();
    static final int MB = 1 << 20;

    static void check(boolean c, String m) { if (!c) throw new AssertionError(m); }

    static void put(Path root, String rel, byte[] d) throws IOException {
        Path p = root.resolve(rel);
        Files.createDirectories(p.getParent());
        Files.write(p, d);
    }

    static final class Run {
        final TransferQueue q;
        final List<Long> sleeps = Collections.synchronizedList(new ArrayList<>());

        Run(int maxRetries) { q = new TransferQueue(new TransferQueue.Config(maxRetries, 50, sleeps::add), null); }

        JobSnapshot go(JobSpec spec) throws Exception {
            long id = q.submit(spec);
            check(q.awaitIdle(30_000), "a fila não ficou ociosa a tempo");
            return q.snapshot(id);
        }
    }

    static ItemSnapshot item(JobSnapshot s, String path) {
        for (ItemSnapshot i : s.items) if (i.path.equals(path)) return i;
        throw new AssertionError("item não encontrado: " + path + " em " + s.items);
    }

    static boolean anyPart(FakeFtpServer s) {
        return s.files.keySet().stream().anyMatch(k -> k.endsWith(".x360part"));
    }

    static FtpEndpoint ftp(FakeFtpServer s) {
        s.dirs.add("/Hdd1");
        return new FtpEndpoint(s.config(), "/Hdd1");
    }

    static boolean restedBeyondZero(FakeFtpServer s) {
        for (String l : s.log) if (l.startsWith("REST ") && !l.equals("REST 0")) return true;
        return false;
    }

    static {
        CASES.put("FTP: envia pasta completa (subpastas, pasta vazia), sem .x360part no console", (dir, s) -> {
            Path src = Files.createDirectories(dir.resolve("src"));
            byte[] a = FakeFtpServer.bytes(1, (int) (1.5 * MB)), b = FakeFtpServer.bytes(2, 10_000);
            put(src, "game/a.bin", a);
            put(src, "game/sub/b.bin", b);
            Files.createDirectories(src.resolve("game/empty"));
            Run r = new Run(3);
            try (FtpEndpoint ep = ftp(s); TransferQueue q = r.q) {
                JobSnapshot j = r.go(new JobSpec("t", new LocalEndpoint(src), "game", ep, "Content/Game"));
                check(j.state == JobState.COMPLETED && j.doneItems == 2, "estado " + j + " " + j.message + j.items);
                check(Arrays.equals(s.files.get("/Hdd1/Content/Game/a.bin"), a), "a.bin");
                check(Arrays.equals(s.files.get("/Hdd1/Content/Game/sub/b.bin"), b), "b.bin");
                check(s.dirs.contains("/Hdd1/Content/Game/empty"), "pasta vazia");
                check(!anyPart(s), "sobrou parcial no console: " + s.files.keySet());
                check(item(j, "a.bin").verification == VerificationLevel.SIZE_MATCHED, "verificação");
                check(s.log.stream().noneMatch(l -> l.startsWith("PASS ") && !l.equals("PASS ****")), "senha no log");
            }
        });

        CASES.put("FTP: reenviar a mesma pasta pula tudo; arquivo remoto de tamanho diferente não é sobrescrito", (dir, s) -> {
            Path src = Files.createDirectories(dir.resolve("src"));
            put(src, "g/a.bin", FakeFtpServer.bytes(3, 5000));
            put(src, "g/b.bin", FakeFtpServer.bytes(4, 7000));
            Run r = new Run(3);
            try (FtpEndpoint ep = ftp(s); TransferQueue q = r.q) {
                check(r.go(new JobSpec("t", new LocalEndpoint(src), "g", ep, "g")).state == JobState.COMPLETED, "primeira");
                JobSnapshot again = r.go(new JobSpec("t", new LocalEndpoint(src), "g", ep, "g"));
                check(again.state == JobState.COMPLETED && again.skippedItems == 2, "segunda " + again);
                byte[] odd = FakeFtpServer.bytes(5, 123);
                s.files.put("/Hdd1/g/b.bin", odd);
                JobSnapshot third = r.go(new JobSpec("t", new LocalEndpoint(src), "g", ep, "g"));
                check(third.state == JobState.COMPLETED_WITH_ERRORS && item(third, "b.bin").errorKind == TransferException.Kind.ALREADY_EXISTS, "terceira " + third.items);
                check(Arrays.equals(s.files.get("/Hdd1/g/b.bin"), odd), "sobrescreveu o arquivo do console");
                check(Arrays.equals(s.files.get("/Hdd1/g/a.bin"), FakeFtpServer.bytes(3, 5000)), "a.bin");
            }
        });

        CASES.put("FTP: baixa pasta do console (MLSD) com subpastas e pasta vazia", (dir, s) -> {
            s.dirs.addAll(Arrays.asList("/Hdd1", "/Hdd1/G", "/Hdd1/G/s", "/Hdd1/G/e"));
            byte[] a = FakeFtpServer.bytes(6, 2 * MB + 11), b = FakeFtpServer.bytes(7, 321);
            s.files.put("/Hdd1/G/a.bin", a);
            s.files.put("/Hdd1/G/s/b.bin", b);
            Path dst = Files.createDirectories(dir.resolve("dst"));
            Run r = new Run(3);
            try (FtpEndpoint ep = ftp(s); TransferQueue q = r.q) {
                JobSnapshot j = r.go(new JobSpec("t", ep, "G", new LocalEndpoint(dst), "Baixado"));
                check(j.state == JobState.COMPLETED && j.doneItems == 2, "estado " + j + j.message + j.items);
                check(Arrays.equals(Files.readAllBytes(dst.resolve("Baixado/a.bin")), a), "a");
                check(Arrays.equals(Files.readAllBytes(dst.resolve("Baixado/s/b.bin")), b), "b");
                check(Files.isDirectory(dst.resolve("Baixado/e")), "pasta vazia");
                check(!Files.exists(dst.resolve("Baixado/a.bin.x360part")), "parcial");
            }
        });

        CASES.put("FTP: listagem LIST (DOS) e servidor sem SIZE continuam funcionando", (dir, s) -> {
            s.mlsd = false;
            s.dosList = true;
            s.size = false;
            s.dirs.addAll(Arrays.asList("/Hdd1", "/Hdd1/G"));
            byte[] a = FakeFtpServer.bytes(8, 100_000);
            s.files.put("/Hdd1/G/a.bin", a);
            Path dst = Files.createDirectories(dir.resolve("dst"));
            Path src = Files.createDirectories(dir.resolve("src"));
            byte[] up = FakeFtpServer.bytes(9, 80_000);
            put(src, "u.bin", up);
            Run r = new Run(3);
            try (FtpEndpoint ep = ftp(s); TransferQueue q = r.q) {
                JobSnapshot d = r.go(new JobSpec("t", ep, "G", new LocalEndpoint(dst), "G"));
                check(d.state == JobState.COMPLETED && Arrays.equals(Files.readAllBytes(dst.resolve("G/a.bin")), a), "download " + d + d.items);
                JobSnapshot u = r.go(new JobSpec("t", new LocalEndpoint(src), "u.bin", ep, "u.bin"));
                check(u.state == JobState.COMPLETED && Arrays.equals(s.files.get("/Hdd1/u.bin"), up), "upload " + u + u.items);
                check(item(u, "u.bin").verification == VerificationLevel.SIZE_MATCHED, "conferido pela listagem quando não há SIZE");
            }
        });

        CASES.put("FTP: conexão cai no meio do envio: reconecta, retoma com REST e termina idêntico", (dir, s) -> {
            Path src = Files.createDirectories(dir.resolve("src"));
            byte[] a = FakeFtpServer.bytes(10, 3 * MB);
            put(src, "a.bin", a);
            s.dropUploadAfter = 700_000;
            Run r = new Run(3);
            try (FtpEndpoint ep = ftp(s); TransferQueue q = r.q) {
                JobSnapshot j = r.go(new JobSpec("t", new LocalEndpoint(src), "a.bin", ep, "a.bin"));
                check(j.state == JobState.COMPLETED, "estado " + j + j.message + j.items);
                check(Arrays.equals(s.files.get("/Hdd1/a.bin"), a), "conteúdo");
                check(item(j, "a.bin").retries >= 1 && !r.sleeps.isEmpty(), "deveria ter retentado");
                check(restedBeyondZero(s), "deveria ter retomado com REST > 0: " + s.log);
                check(!anyPart(s), "parcial");
            }
        });

        CASES.put("FTP: conexão cai no meio do download: reconecta, retoma e termina idêntico", (dir, s) -> {
            byte[] a = FakeFtpServer.bytes(11, 3 * MB);
            s.dirs.add("/Hdd1");
            s.files.put("/Hdd1/a.bin", a);
            s.dropDownloadAfter = 900_000;
            Path dst = Files.createDirectories(dir.resolve("dst"));
            Run r = new Run(3);
            try (FtpEndpoint ep = ftp(s); TransferQueue q = r.q) {
                JobSnapshot j = r.go(new JobSpec("t", ep, "a.bin", new LocalEndpoint(dst), "a.bin"));
                check(j.state == JobState.COMPLETED, "estado " + j + j.message + j.items);
                check(Arrays.equals(Files.readAllBytes(dst.resolve("a.bin")), a), "conteúdo");
                check(item(j, "a.bin").retries >= 1 && restedBeyondZero(s), "REST: " + s.log);
                check(!Files.exists(dst.resolve("a.bin.x360part")), "parcial");
            }
        });

        CASES.put("FTP: servidor sem REST + queda: recomeça do início e termina idêntico", (dir, s) -> {
            Path src = Files.createDirectories(dir.resolve("src"));
            byte[] a = FakeFtpServer.bytes(12, 2 * MB);
            put(src, "a.bin", a);
            s.rest = false;
            s.dropUploadAfter = 500_000;
            Run r = new Run(3);
            try (FtpEndpoint ep = ftp(s); TransferQueue q = r.q) {
                JobSnapshot j = r.go(new JobSpec("t", new LocalEndpoint(src), "a.bin", ep, "a.bin"));
                check(j.state == JobState.COMPLETED && Arrays.equals(s.files.get("/Hdd1/a.bin"), a), "estado " + j + j.message + j.items);
                check(item(j, "a.bin").retries == 1, "uma tentativa de rede, a rejeição do REST não conta: " + item(j, "a.bin").retries);
                check(!anyPart(s), "parcial");
            }
        });

        CASES.put("FTP: tamanho no console diverge do enviado: falha, nada fica com o nome final nem parcial", (dir, s) -> {
            Path src = Files.createDirectories(dir.resolve("src"));
            put(src, "a.bin", FakeFtpServer.bytes(13, 200_000));
            s.sizeLie = 1;
            Run r = new Run(3);
            try (FtpEndpoint ep = ftp(s); TransferQueue q = r.q) {
                JobSnapshot j = r.go(new JobSpec("t", new LocalEndpoint(src), "a.bin", ep, "a.bin"));
                check(j.state == JobState.COMPLETED_WITH_ERRORS && item(j, "a.bin").errorKind == TransferException.Kind.VERIFICATION_FAILED, "estado " + j + j.items);
                check(!s.files.containsKey("/Hdd1/a.bin") && !anyPart(s), "restos no console: " + s.files.keySet());
            }
        });

        CASES.put("FTP: senha errada falha na hora (sem novas tentativas) e a senha não aparece em mensagem alguma", (dir, s) -> {
            Path src = Files.createDirectories(dir.resolve("src"));
            put(src, "g/a.bin", FakeFtpServer.bytes(14, 1000));
            s.dirs.add("/Hdd1");
            FtpConfig bad = new FtpConfig("127.0.0.1", s.port(), "xbox", "senha-errada-123", 2000, 2000, "", StandardCharsets.UTF_8);
            Run r = new Run(3);
            try (FtpEndpoint ep = new FtpEndpoint(bad, "/Hdd1"); TransferQueue q = r.q) {
                JobSnapshot j = r.go(new JobSpec("t", new LocalEndpoint(src), "g", ep, "g"));
                check(j.state == JobState.FAILED && r.sleeps.isEmpty(), "estado " + j + j.message);
                check(!String.valueOf(j.message).contains("senha-errada-123") && ep.label().indexOf("senha-errada-123") < 0, "senha vazou");
                check(s.files.isEmpty(), "nada deveria ter sido gravado");
            }
        });

        CASES.put("FTP→FTP ainda não é suportado: falha com UNSUPPORTED sem deixar restos", (dir, s) -> {
            s.dirs.addAll(Arrays.asList("/Hdd1", "/Hdd2"));
            s.files.put("/Hdd1/a.bin", FakeFtpServer.bytes(15, 4000));
            Run r = new Run(3);
            try (FtpEndpoint e1 = new FtpEndpoint(s.config(), "/Hdd1"); FtpEndpoint e2 = new FtpEndpoint(s.config(), "/Hdd2");
                 TransferQueue q = r.q) {
                JobSnapshot j = r.go(new JobSpec("t", e1, "a.bin", e2, "a.bin"));
                check(item(j, "a.bin").errorKind == TransferException.Kind.UNSUPPORTED, "item " + j.items);
                check(!s.files.containsKey("/Hdd2/a.bin") && !anyPart(s), "restos");
            }
        });

        CASES.put("FTP: OVERWRITE só troca o arquivo do console depois da cópia nova completa", (dir, s) -> {
            Path src = Files.createDirectories(dir.resolve("src"));
            byte[] fresh = FakeFtpServer.bytes(16, 50_000);
            put(src, "a.bin", fresh);
            s.dirs.add("/Hdd1");
            s.files.put("/Hdd1/a.bin", FakeFtpServer.bytes(17, 50_000));
            Run r = new Run(3);
            try (FtpEndpoint ep = ftp(s); TransferQueue q = r.q) {
                JobSnapshot j = r.go(new JobSpec("t", new LocalEndpoint(src), "a.bin", ep, "a.bin").conflict(ConflictPolicy.OVERWRITE));
                check(j.state == JobState.COMPLETED && Arrays.equals(s.files.get("/Hdd1/a.bin"), fresh) && !anyPart(s), "estado " + j + j.items);
            }
        });

        CASES.put("FTP: arquivo único para uma pasta que ainda não existe (550 na listagem = 'não existe')", (dir, s) -> {
            Path src = Files.createDirectories(dir.resolve("src"));
            byte[] a = FakeFtpServer.bytes(18, 30_000);
            put(src, "a.bin", a);
            Run r = new Run(3);
            try (FtpEndpoint ep = ftp(s); TransferQueue q = r.q) {
                JobSnapshot j = r.go(new JobSpec("t", new LocalEndpoint(src), "a.bin", ep, "novo/nivel/dois/a.bin"));
                check(j.state == JobState.COMPLETED && Arrays.equals(s.files.get("/Hdd1/novo/nivel/dois/a.bin"), a), "estado " + j + j.message + j.items);
                check(s.dirs.contains("/Hdd1/novo/nivel/dois"), "pastas criadas");
            }
        });

        CASES.put("FTP: origem inexistente no console vira NOT_FOUND claro; rename nunca sobrescreve", (dir, s) -> {
            Path dst = Files.createDirectories(dir.resolve("dst"));
            s.dirs.add("/Hdd1");
            Run r = new Run(3);
            try (FtpEndpoint ep = ftp(s); TransferQueue q = r.q) {
                JobSnapshot j = r.go(new JobSpec("t", ep, "NaoExiste", new LocalEndpoint(dst), "x"));
                check(j.state == JobState.FAILED && j.message.contains("não encontrada"), "estado " + j + j.message);
                check(ep.stat("NaoExiste/a.bin") == null, "stat em pasta inexistente deve ser null");
                s.files.put("/Hdd1/a", new byte[]{1, 2, 3});
                s.files.put("/Hdd1/b", new byte[]{9});
                try {
                    ep.rename("a", "b");
                    throw new AssertionError("rename deveria recusar destino existente");
                } catch (TransferException e) {
                    check(e.kind() == TransferException.Kind.ALREADY_EXISTS, "tipo " + e.kind());
                }
                check(s.files.get("/Hdd1/a").length == 3 && s.files.get("/Hdd1/b").length == 1, "arquivos devem permanecer");
                ep.rename("a", "c");
                check(!s.files.containsKey("/Hdd1/a") && s.files.get("/Hdd1/c").length == 3, "rename normal");
            }
        });
    }

    /** @return número de falhas */
    public static int runAll() throws Exception {
        int ok = 0;
        int fail = 0;
        for (Map.Entry<String, TestCase> e : CASES.entrySet()) {
            Path dir = Files.createTempDirectory("x360-ftpep-");
            long t0 = System.currentTimeMillis();
            try (FakeFtpServer s = new FakeFtpServer()) {
                e.getValue().run(dir, s);
                System.out.println("PASSOU  " + e.getKey() + "  (" + (System.currentTimeMillis() - t0) + " ms)");
                ok++;
            } catch (Throwable t) {
                System.out.println("FALHOU  " + e.getKey() + "\n        " + t);
                if (!(t instanceof AssertionError)) t.printStackTrace(System.out);
                fail++;
            } finally {
                try (Stream<Path> w = Files.walk(dir)) {
                    w.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
                }
            }
        }
        System.out.println(ok + " de " + (ok + fail) + " testes do adaptador FTP passaram.");
        return fail;
    }

    public static void main(String[] args) throws Exception {
        if (runAll() > 0) System.exit(1);
    }
}
