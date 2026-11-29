package app.x360pocket.content;

import java.io.ByteArrayInputStream;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.stream.Stream;

/** Testes do Gerenciador de Conteúdo (parser STFS, varredura, índice, cópia). tools/run-jvm-tests.sh */
public final class ContentSelfTest {
    interface TestCase { void run(Path dir) throws Exception; }
    interface Thrower { void run() throws Exception; }

    private static final Map<String, TestCase> CASES = new LinkedHashMap<>();
    static final long TID_A = 0x4D5307E6L;   // jogo com GOD + DLCs + TU + marketplace
    static final long TID_B = 0x00000111L;   // sem nome no pacote; consta na lista embutida
    static final long TID_C = 0xFFFE0001L;   // sem nome em lugar nenhum

    private static void check(boolean c, String m) { if (!c) throw new AssertionError(m); }

    private static ContentException expect(ContentException.Kind k, Thrower t) throws Exception {
        try { t.run(); } catch (ContentException e) {
            check(e.kind() == k, "esperado " + k + " mas veio " + e.kind() + ": " + e.getMessage());
            return e;
        }
        throw new AssertionError("esperava ContentException " + k);
    }

    private static Path put(Path root, String title, String type, String name, byte[] data) throws IOException {
        Path p = root.resolve("Content/0000000000000000").resolve(title).resolve(type).resolve(name);
        Files.createDirectories(p.getParent());
        Files.write(p, data);
        return p;
    }

    private static String sha(byte[] d) throws Exception {
        return Arrays.toString(MessageDigest.getInstance("SHA-256").digest(d));
    }

    private static byte[] pkg(long tid, String name, int type, long v, long base, long seed) throws Exception {
        return new StfsPackageBuilder().title(tid, name).type(type).versions(v, base).body(5000, seed).build();
    }

    /** Monta o cenário padrão e devolve a pasta pai (que contém "Content"). */
    private static Path scenario(Path dir) throws Exception {
        put(dir, "4D5307E6", "00007000", "AAAA0001", pkg(TID_A, "Jogo Ação Épico", 0x7000, 0, 0, 1));
        Path data = dir.resolve("Content/0000000000000000/4D5307E6/00007000/AAAA0001.data");
        Files.createDirectories(data);
        Files.write(data.resolve("Data0000"), new byte[3000]);
        Files.write(data.resolve("Data0001"), new byte[500]);
        put(dir, "4D5307E6", "00000002", "dlc_mapas", pkg(TID_A, "Jogo Ação Épico", 0x2, 0, 0, 2));
        put(dir, "4D5307E6", "00000002", "dlc_armas", pkg(TID_A, "Jogo Ação Épico", 0x2, 0, 0, 3));
        put(dir, "4D5307E6", "000B0000", "tu_7", pkg(TID_A, "Jogo Ação Épico", 0xB0000, 0x00000700, 0, 4));
        put(dir, "4D5307E6", "00030000", "tema_azul", pkg(TID_A, "Jogo Ação Épico", 0x30000, 0, 0, 5));
        put(dir, "00000111", "00000002", "pack1", pkg(TID_B, "", 0x2, 0, 0, 6));
        put(dir, "FFFE0001", "00000002", "pack2", pkg(TID_C, "", 0x2, 0, 0, 7));
        Files.write(dir.resolve("Content/0000000000000000/leiame.txt"), "solto".getBytes());
        return dir;
    }

    static {
        CASES.put("varredura incremental reutiliza cabeçalhos e observa alterações nas partes GOD", dir -> {
            var root = new FileTreeNode(scenario(dir));
            var cache = new ContentScanner.Cache();
            var original = ContentScanner.scan(root, null, cache);
            var cached = ContentScanner.scan(root, null, cache);
            check(original.filesAnalyzed == 7 && cached.filesAnalyzed == 0, "cabeçalhos reaproveitados");
            Files.write(dir.resolve("Content/0000000000000000/4D5307E6/00007000/AAAA0001.data/Data0001"), new byte[700]);
            Path changed = put(dir, "00000111", "00000002", "pack1", pkg(TID_B, "Nome alterado", 2, 0, 0, 9));
            Files.setLastModifiedTime(changed, java.nio.file.attribute.FileTime.fromMillis(10_000L));
            var updated = ContentScanner.scan(root, null, cache);
            check(updated.filesAnalyzed == 1, "somente o cabeçalho alterado foi relido");
            check(updated.items.stream().anyMatch(item -> item.totalBytes() - item.sizeBytes == 3700), "partes GOD reavaliadas");
            check(updated.items.stream().anyMatch(item -> item.header != null && item.header.titleName.equals("Nome alterado")),
                    "nome alterado foi lido");
        });
        CASES.put("parser: campos do cabeçalho, textos UTF-16 com acento, versão e SHA-1 do cabeçalho confere", dir -> {
            byte[] b = new StfsPackageBuilder().title(TID_A, "Jogo Ação Épico").display("Pacote de Mapas")
                    .type(0xB0000).versions(0x00000700L, 0x00000100L).body(100, 9).build();
            StfsHeaderParser.Result r = StfsHeaderParser.parse(b, Math.min(b.length, StfsHeaderParser.READ_BYTES));
            check(r.ok(), "deveria ler");
            StfsHeader h = r.header();
            check(h.magic.equals("LIVE") && h.titleIdHex().equals("4D5307E6") && h.contentTypeHex().equals("000B0000"), "ids");
            check(h.category() == Category.UPDATE && h.kindLabel().contains("Title Update"), "categoria");
            check(h.titleName.equals("Jogo Ação Épico") && h.displayName.equals("Pacote de Mapas"), "textos: " + h.titleName);
            check(h.mediaId == 0x11223344L && StfsHeader.versionString(h.version).equals("0.0.7.0")
                    && StfsHeader.versionString(h.baseVersion).equals("0.0.1.0"), "versões");
            check(h.hashStatus == StfsHeader.HashStatus.MATCH, "hash do cabeçalho: " + h.hashStatus);
        });

        CASES.put("parser: modelo LIVE real do iso2god-rs é lido (tipo GOD, versão 0xA, tamanho de cabeçalho 0xAD0E)", dir -> {
            byte[] t = StfsPackageBuilder.template();
            StfsHeaderParser.Result r = StfsHeaderParser.parse(t, t.length);
            check(r.ok() && r.header().magic.equals("LIVE") && r.header().headerSize == 0xAD0E, "cabeçalho");
            check(r.header().contentType == 0x7000 && r.header().version == 0xA && r.header().titleId == 0, "campos do modelo");
        });

        CASES.put("parser: recusas (assinatura, truncado, tamanho de cabeçalho absurdo) e estados do hash", dir -> {
            byte[] good = pkg(TID_A, "X", 0x2, 0, 0, 1);
            byte[] bad = good.clone(); bad[0] = 'N';
            check(StfsHeaderParser.parse(bad, bad.length).failure() == StfsHeaderParser.Failure.BAD_MAGIC, "magic");
            check(StfsHeaderParser.parse(good, 1000).failure() == StfsHeaderParser.Failure.TOO_SMALL, "truncado");
            check(StfsHeaderParser.parse(good, 2).failure() == StfsHeaderParser.Failure.TOO_SMALL, "minúsculo");
            byte[] hs = good.clone(); StfsPackageBuilder.put32(hs, 0x340, 0xFFFFFFF0L);
            check(StfsHeaderParser.parse(hs, hs.length).failure() == StfsHeaderParser.Failure.BAD_FIELDS, "tamanho absurdo");
            check(StfsHeaderParser.parse(good, 0x2000).header().hashStatus == StfsHeader.HashStatus.NOT_VERIFIED, "curto demais p/ hash");
            byte[] tampered = good.clone(); tampered[0x5000] ^= 1;
            check(StfsHeaderParser.parse(tampered, tampered.length).header().hashStatus == StfsHeader.HashStatus.MISMATCH, "adulterado");
        });

        CASES.put("varredura: jogos, GOD com pasta .data, DLCs, TU, Marketplace, nomes e contagens corretos", dir -> {
            scenario(dir);
            ContentScanner.ScanResult sr = ContentScanner.scan(new FileTreeNode(dir), null);
            List<GameEntry> games = ContentIndex.build(sr.items, TitleNames.builtIn(), null);
            check(games.size() == 3, "jogos: " + games.size());
            check(sr.unexpected.contains("leiame.txt"), "arquivo solto deveria ser listado: " + sr.unexpected);
            GameEntry a = games.stream().filter(g -> g.titleId.equals("4D5307E6")).findFirst().get();
            check(a.name.equals("Jogo Ação Épico") && a.nameSource == GameEntry.NameSource.PACKAGE, "nome A");
            check(a.count(Category.GAME) == 1 && a.count(Category.DLC) == 2 && a.count(Category.UPDATE) == 1
                    && a.count(Category.MARKETPLACE) == 1, "contagens A");
            ContentItem god = a.items(Category.GAME).get(0);
            check(god.dataFileCount == 2 && god.dataBytes == 3500 && god.totalBytes() == god.sizeBytes + 3500, "GOD .data");
            check(a.items.stream().allMatch(i -> i.state == IdState.IDENTIFIED), "todos identificados");
            GameEntry b = games.stream().filter(g -> g.titleId.equals("00000111")).findFirst().get();
            check("Snes360".equals(b.name) && b.nameSource == GameEntry.NameSource.BUILT_IN_LIST, "nome B pela lista: " + b.name);
            GameEntry c = games.stream().filter(g -> g.titleId.equals("FFFE0001")).findFirst().get();
            check(c.name == null && c.nameSource == GameEntry.NameSource.UNKNOWN && c.displayName().equals("Título FFFE0001"), "nome C desconhecido");
            check(games.get(games.size() - 1) == c, "desconhecidos vão para o fim da lista");
            check(sr.filesAnalyzed == 7, "arquivos analisados: " + sr.filesAnalyzed);
        });

        CASES.put("raiz: aceita a pasta pai, Content, 0000000000000000 ou a que contém os Title IDs; recusa outra", dir -> {
            scenario(dir);
            Path content = dir.resolve("Content");
            Path zeros = content.resolve("0000000000000000");
            for (Path sel : new Path[]{dir, content, zeros}) {
                check(ContentScanner.scan(new FileTreeNode(sel), null).items.size() == 7, "seleção " + sel.getFileName());
            }
            Path other = Files.createDirectories(dir.resolve("Fotos"));
            expect(ContentException.Kind.ROOT_NOT_FOUND, () -> ContentScanner.scan(new FileTreeNode(other), null));
        });

        CASES.put("validação: pasta diferente do cabeçalho (título/tipo), SHA-1 do cabeçalho, truncado, não-pacote", dir -> {
            put(dir, "AAAAAAAA", "00000002", "errada", pkg(TID_A, "Jogo", 0x2, 0, 0, 1));      // título diverge
            put(dir, "4D5307E6", "000B0000", "tipo", pkg(TID_A, "Jogo", 0x2, 0, 0, 2));        // tipo diverge
            byte[] corrupt = pkg(TID_A, "Jogo", 0x2, 0, 0, 3); corrupt[0x4000] ^= 1;
            put(dir, "4D5307E6", "00000002", "suspeito", corrupt);
            put(dir, "4D5307E6", "00000002", "curto", Arrays.copyOf(pkg(TID_A, "Jogo", 0x2, 0, 0, 4), 1000));
            put(dir, "4D5307E6", "00000002", "lixo.bin", new Random(5).ints(9000, 0, 256).collect(ByteArrayBuilder::new, (b, i) -> b.add((byte) i), (x, y) -> { }).bytes());
            Map<String, ContentItem> by = new HashMap<>();
            for (ContentItem i : ContentScanner.scan(new FileTreeNode(dir), null).items) by.put(i.fileName, i);
            check(by.get("errada").state == IdState.MISMATCH && by.get("errada").groupTitleId().equals("4D5307E6"), "título divergente");
            check(by.get("errada").notes.get(0).contains("AAAAAAAA"), "nota explica");
            check(by.get("tipo").state == IdState.MISMATCH, "tipo divergente");
            check(by.get("suspeito").state == IdState.SUSPECT, "hash não confere");
            check(by.get("curto").state == IdState.TRUNCATED, "truncado: " + by.get("curto").state);
            check(by.get("lixo.bin").state == IdState.NOT_PACKAGE, "não pacote");
        });

        CASES.put("duplicados e pasta .data órfã são sinalizados", dir -> {
            byte[] p = pkg(TID_A, "Jogo", 0x2, 0, 0, 1);
            put(dir, "4D5307E6", "00000002", "a_original", p);
            put(dir, "4D5307E6", "00000002", "b_copia", p.clone());
            Path orphan = dir.resolve("Content/0000000000000000/4D5307E6/00007000/SEMCAB.data");
            Files.createDirectories(orphan);
            Files.write(orphan.resolve("Data0000"), new byte[10]);
            List<ContentItem> items = ContentScanner.scan(new FileTreeNode(dir), null).items;
            ContentItem copia = items.stream().filter(i -> i.fileName.equals("b_copia")).findFirst().get();
            ContentItem orig = items.stream().filter(i -> i.fileName.equals("a_original")).findFirst().get();
            check(copia.duplicateOf != null && copia.duplicateOf.endsWith("a_original") && orig.duplicateOf == null, "duplicado");
            check(items.stream().anyMatch(i -> i.state == IdState.ORPHAN_DATA), ".data órfã");
        });

        CASES.put("cache: codifica e decodifica a varredura sem perder nada (acentos, tabulação, nulos, notas)", dir -> {
            scenario(dir);
            put(dir, "AAAAAAAA", "00000002", "com\ttab e\\barra", pkg(TID_A, "Jogo\tcom tab", 0x2, 0, 0, 1)); // divergente: gera notas
            List<ContentItem> orig = ContentScanner.scan(new FileTreeNode(dir), null).items;
            List<ContentItem> back = ContentCodec.decode(ContentCodec.encode(orig));
            check(back.size() == orig.size(), "quantidade");
            for (int i = 0; i < orig.size(); i++) {
                ContentItem a = orig.get(i), b = back.get(i);
                check(a.path.equals(b.path) && a.fileName.equals(b.fileName) && a.sizeBytes == b.sizeBytes && a.dataBytes == b.dataBytes
                        && a.dataFileCount == b.dataFileCount && a.state == b.state && a.notes.equals(b.notes)
                        && java.util.Objects.equals(a.duplicateOf, b.duplicateOf) && a.groupTitleId().equals(b.groupTitleId()), "item " + a.path);
                check((a.header == null) == (b.header == null), "cabeçalho presente");
                if (a.header != null) {
                    check(a.header.titleName.equals(b.header.titleName) && a.header.displayName.equals(b.header.displayName)
                            && a.header.fingerprint.equals(b.header.fingerprint) && a.header.version == b.header.version
                            && a.header.hashStatus == b.header.hashStatus && a.header.contentType == b.header.contentType, "campos do cabeçalho " + a.path);
                }
            }
            List<GameEntry> g1 = ContentIndex.build(orig, TitleNames.builtIn(), null), g2 = ContentIndex.build(back, TitleNames.builtIn(), null);
            check(g1.size() == g2.size() && g1.get(0).displayName().equals(g2.get(0).displayName()), "índice igual após o cache");
            try { ContentCodec.decode("lixo"); throw new AssertionError("deveria recusar"); } catch (IOException e) { check(e.getMessage().contains("desconhecido"), "msg"); }
        });

        CASES.put("nome manual vence o do pacote; busca por nome e por Title ID", dir -> {
            scenario(dir);
            List<ContentItem> items = ContentScanner.scan(new FileTreeNode(dir), null).items;
            Map<String, String> manual = new HashMap<>();
            manual.put("FFFE0001", "Meu Jogo Caseiro");
            manual.put("4D5307E6", "Apelido Manual");
            List<GameEntry> games = ContentIndex.build(items, TitleNames.builtIn(), manual);
            check(games.stream().anyMatch(g -> "Meu Jogo Caseiro".equals(g.name) && g.nameSource == GameEntry.NameSource.MANUAL), "manual p/ desconhecido");
            check(games.stream().anyMatch(g -> "Apelido Manual".equals(g.name) && g.nameSource == GameEntry.NameSource.MANUAL), "manual vence pacote");
            check(ContentIndex.filter(games, "caseiro").size() == 1 && ContentIndex.filter(games, "4d53").size() == 1
                    && ContentIndex.filter(games, "").size() == 3 && ContentIndex.filter(games, "zzz").isEmpty(), "filtros");
        });

        CASES.put("nomes divergentes entre pacotes: usa o mais frequente e avisa", dir -> {
            put(dir, "4D5307E6", "00000002", "a", pkg(TID_A, "Nome Certo", 0x2, 0, 0, 1));
            put(dir, "4D5307E6", "00000002", "b", pkg(TID_A, "Nome Certo", 0x2, 0, 0, 2));
            put(dir, "4D5307E6", "00000002", "c", pkg(TID_A, "Outro Nome", 0x2, 0, 0, 3));
            GameEntry g = ContentIndex.build(ContentScanner.scan(new FileTreeNode(dir), null).items, TitleNames.empty(), null).get(0);
            check("Nome Certo".equals(g.name) && g.notes.size() == 1 && g.notes.get(0).contains("Outro Nome"), "divergência");
        });

        CASES.put("desempenho: arquivo gigante lê só o início (≤ 0xB000 bytes); progresso e cancelamento", dir -> {
            byte[] head = pkg(TID_A, "Gigante", 0x2, 0, 0, 1);
            long[] bytesRead = {0};
            TreeNode file = new TreeNode() {
                public String name() { return "enorme"; }
                public boolean isDirectory() { return false; }
                public long length() { return 3L * 1024 * 1024 * 1024; }
                public List<TreeNode> children() { return List.of(); }
                public InputStream open() {
                    return new InputStream() {
                        long pos;
                        public int read() { bytesRead[0]++; return pos < head.length ? head[(int) pos++] & 0xFF : 0; }
                        public int read(byte[] b, int off, int len) {
                            for (int i = 0; i < len; i++) b[off + i] = (byte) read();
                            return len;
                        }
                    };
                }
            };
            TreeNode type = dirNode("00000002", file), title = dirNode("4D5307E6", type), root = dirNode("0000000000000000", title);
            ContentScanner.ScanResult sr = ContentScanner.scan(root, null);
            check(bytesRead[0] <= StfsHeaderParser.READ_BYTES, "leu " + bytesRead[0] + " bytes");
            check(sr.items.get(0).sizeBytes == 3L * 1024 * 1024 * 1024 && sr.items.get(0).state == IdState.IDENTIFIED, "item");

            scenario(dir);
            long[] seen = {0};
            expect(ContentException.Kind.CANCELLED, () -> ContentScanner.scan(new FileTreeNode(dir), new ScanListener() {
                public void onProgress(long n, String p) { check(n > seen[0], "progresso deve crescer"); seen[0] = n; }
                public boolean isCancelled() { return seen[0] >= 3; }
            }));
            check(seen[0] == 3, "cancelou após 3 arquivos analisados");
        });

        CASES.put("cópia: bytes idênticos, cria pastas, recusa sobrescrever, nomes inseguros e cancelamento limpam", dir -> {
            byte[] data = new Random(1).ints(3_000_000, 0, 256).collect(ByteArrayBuilder::new, (b, i) -> b.add((byte) i), (x, y) -> { }).bytes();
            Path out = dir.resolve("destino");
            ContentSink sink = new DirectoryContentSink(out);
            ContentCopier.Result r = ContentCopier.copy(new ByteArrayInputStream(data), data.length, sink, "4D5307E6/00000002/pacote", null);
            check(r.bytes == data.length && Arrays.equals(Files.readAllBytes(out.resolve("4D5307E6/00000002/pacote")), data), "conteúdo");
            expect(ContentException.Kind.DESTINATION_EXISTS, () -> ContentCopier.copy(new ByteArrayInputStream(new byte[5]), 5, sink, "4D5307E6/00000002/pacote", null));
            check(Arrays.equals(Files.readAllBytes(out.resolve("4D5307E6/00000002/pacote")), data), "existente intacto");
            for (String bad : new String[]{"../fora", "a/../../x", "/abs", "a\\b", "a//b", "x/\u0001y", ""}) {
                expect(ContentException.Kind.UNSAFE_NAME, () -> ContentCopier.copy(new ByteArrayInputStream(new byte[1]), 1, sink, bad, null));
            }
            check(!Files.exists(dir.resolve("fora")), "nada fora do destino");
            long[] calls = {0};
            expect(ContentException.Kind.CANCELLED, () -> ContentCopier.copy(new ByteArrayInputStream(data), data.length, sink, "X/Y/cancelado", new CopyProgress() {
                public void onBytes(long d, long t) { calls[0]++; }
                public boolean isCancelled() { return calls[0] >= 2; }
            }));
            check(!Files.exists(out.resolve("X/Y/cancelado")), "parcial removido");
        });

        CASES.put("cópia: corrupção na gravação e erro de disco são detectados e o parcial é apagado", dir -> {
            byte[] data = new byte[2_000_000];
            new Random(2).nextBytes(data);
            Path out = dir.resolve("d");
            ContentSink tamper = new DelegatingSink(new DirectoryContentSink(out)) {
                @Override public OutputStream createFile(String r) throws IOException {
                    return new FilterOutputStream(super.createFile(r)) {
                        boolean done;
                        @Override public void write(byte[] b, int off, int len) throws IOException {
                            if (!done) { b = b.clone(); b[off + 10] ^= 1; done = true; }
                            out.write(b, off, len);
                        }
                    };
                }
            };
            expect(ContentException.Kind.VERIFICATION_FAILED, () -> ContentCopier.copy(new ByteArrayInputStream(data), data.length, tamper, "T/1/x", null));
            check(!Files.exists(out.resolve("T/1/x")), "parcial corrompido deve sumir");
            ContentSink full = new DelegatingSink(new DirectoryContentSink(out)) {
                @Override public OutputStream createFile(String r) throws IOException {
                    return new FilterOutputStream(super.createFile(r)) {
                        long w;
                        @Override public void write(byte[] b, int off, int len) throws IOException {
                            w += len;
                            if (w > 1_000_000) throw new IOException("No space left on device");
                            out.write(b, off, len);
                        }
                    };
                }
            };
            try {
                ContentCopier.copy(new ByteArrayInputStream(data), data.length, full, "T/2/y", null);
                throw new AssertionError("deveria falhar");
            } catch (IOException e) {
                check(e.getMessage().contains("No space"), "erro: " + e);
            }
            check(!Files.exists(out.resolve("T/2/y")), "parcial deve sumir");
            expect(ContentException.Kind.VERIFICATION_FAILED, () -> ContentCopier.copy(new ByteArrayInputStream(new byte[10]), 99, new DirectoryContentSink(out), "T/3/z", null));
            check(!Files.exists(out.resolve("T/3/z")), "tamanho divergente apaga");
        });

        CASES.put("plano de importação: DLC/TU válidos vão para TITLEID/TIPO; casos incertos pedem confirmação", dir -> {
            StfsHeader dlc = StfsHeaderParser.parse(pkg(TID_A, "J", 0x2, 0, 0, 1), StfsHeaderParser.READ_BYTES).header();
            ImportPlan p = ImportPlanner.plan("meu_dlc", dlc);
            check(p.confidence == ImportPlan.Confidence.CONFIDENT && p.destRelative.equals("4D5307E6/00000002/meu_dlc"), "dlc: " + p.destRelative);
            StfsHeader tu = StfsHeaderParser.parse(pkg(TID_A, "J", 0xB0000, 7, 0, 1), StfsHeaderParser.READ_BYTES).header();
            check(ImportPlanner.plan("tu", tu).destRelative.equals("4D5307E6/000B0000/tu"), "tu");
            check(ImportPlanner.plan("x", null).confidence == ImportPlan.Confidence.NEEDS_CONFIRMATION, "não pacote");
            StfsHeader zero = StfsHeaderParser.parse(pkg(0, "J", 0x2, 0, 0, 1), StfsHeaderParser.READ_BYTES).header();
            check(ImportPlanner.plan("x", zero).confidence == ImportPlan.Confidence.NEEDS_CONFIRMATION, "title id zero");
            byte[] corrupt = pkg(TID_A, "J", 0x2, 0, 0, 1); corrupt[0x4000] ^= 1;
            check(ImportPlanner.plan("x", StfsHeaderParser.parse(corrupt, corrupt.length).header()).confidence == ImportPlan.Confidence.NEEDS_CONFIRMATION, "hash");
            StfsHeader unknown = StfsHeaderParser.parse(pkg(TID_A, "J", 0x00FF0000, 0, 0, 1), StfsHeaderParser.READ_BYTES).header();
            check(ImportPlanner.plan("x", unknown).confidence == ImportPlan.Confidence.NEEDS_CONFIRMATION, "tipo desconhecido");
            StfsHeader god = StfsHeaderParser.parse(pkg(TID_A, "J", 0x7000, 0, 0, 1), StfsHeaderParser.READ_BYTES).header();
            check(ImportPlanner.plan("x", god).confidence == ImportPlan.Confidence.UNSUPPORTED, "GOD");
            check(ImportPlanner.plan("../x", dlc).confidence == ImportPlan.Confidence.NEEDS_CONFIRMATION, "nome inseguro");
        });

        CASES.put("fluxo completo: varrer origem → exportar item → importar com o plano → varrer destino e achar o mesmo pacote", dir -> {
            Path src = dir.resolve("origem"), dst = dir.resolve("console");
            Files.createDirectories(src); Files.createDirectories(dst);
            put(src, "4D5307E6", "00000002", "dlc_mapas", pkg(TID_A, "Jogo Ação Épico", 0x2, 0, 0, 2));
            ContentItem it = ContentScanner.scan(new FileTreeNode(src), null).items.get(0);
            TreeNode node = ContentScanner.locateRoot(new FileTreeNode(src)).children().get(0).children().get(0).children().get(0);
            ImportPlan plan = ImportPlanner.plan(it.fileName, it.header);
            check(plan.confidence == ImportPlan.Confidence.CONFIDENT, "plano");
            ContentSink sink = new DirectoryContentSink(dst.resolve("Content/0000000000000000"));
            try (InputStream in = node.open()) {
                ContentCopier.copy(in, it.sizeBytes, sink, plan.destRelative, null);
            }
            ContentItem after = ContentScanner.scan(new FileTreeNode(dst), null).items.get(0);
            check(after.header.fingerprint.equals(it.header.fingerprint) && after.sizeBytes == it.sizeBytes
                    && after.state == IdState.IDENTIFIED && after.path.equals("4D5307E6/00000002/dlc_mapas"), "mesmo pacote no destino");
        });
    }

    // ---------------- utilidades ----------------

    static final class ByteArrayBuilder {
        private byte[] b = new byte[1024];
        private int n;
        void add(byte v) { if (n == b.length) b = Arrays.copyOf(b, n * 2); b[n++] = v; }
        byte[] bytes() { return Arrays.copyOf(b, n); }
    }

    private static TreeNode dirNode(String name, TreeNode... kids) {
        return new TreeNode() {
            public String name() { return name; }
            public boolean isDirectory() { return true; }
            public long length() { return -1; }
            public List<TreeNode> children() { return Arrays.asList(kids); }
            public InputStream open() throws IOException { throw new IOException("pasta"); }
        };
    }

    private static class DelegatingSink implements ContentSink {
        private final ContentSink in;
        DelegatingSink(ContentSink in) { this.in = in; }
        public boolean exists(String r) throws IOException { return in.exists(r); }
        public void ensureDirectory(String r) throws IOException { in.ensureDirectory(r); }
        public OutputStream createFile(String r) throws IOException { return in.createFile(r); }
        public InputStream openFile(String r) throws IOException { return in.openFile(r); }
        public void delete(String r) throws IOException { in.delete(r); }
    }

    private static void deleteRecursively(Path root) throws IOException {
        if (!Files.exists(root)) return;
        try (Stream<Path> s = Files.walk(root)) { s.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete()); }
    }

    public static void main(String[] args) throws Exception {
        int failed = 0;
        for (Map.Entry<String, TestCase> c : CASES.entrySet()) {
            Path dir = Files.createTempDirectory("content-test");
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
        System.out.println(CASES.size() - failed + " de " + CASES.size() + " testes de conteúdo passaram.");
        System.exit(failed == 0 ? 0 : 1);
    }
}
