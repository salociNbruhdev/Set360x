package app.x360pocket.content;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Varre Content/0000000000000000/{TitleID}/{Tipo}/arquivo. Lê só o início de cada arquivo
 * (até {@link StfsHeaderParser#READ_BYTES}); nunca altera nada.
 */
public final class ContentScanner {
    public static final String ROOT_NAME = "0000000000000000";

    public static final class ScanResult {
        public final String rootName;
        public final List<ContentItem> items;
        /** Caminhos que não seguem o padrão esperado (não lidos). */
        public final List<String> unexpected;
        public final long filesAnalyzed;

        ScanResult(String rootName, List<ContentItem> items, List<String> unexpected, long filesAnalyzed) {
            this.rootName = rootName;
            this.items = items;
            this.unexpected = unexpected;
            this.filesAnalyzed = filesAnalyzed;
        }
    }

    private ContentScanner() { }

    /** Retém somente cabeçalhos da última varredura concluída. As partes GOD são sempre enumeradas. */
    public static final class Cache {
        private Map<String, ContentItem> headers = Map.of();
    }

    /** Aceita a pasta Content, a 0000000000000000 ou uma pasta que já contenha os Title IDs. */
    public static TreeNode locateRoot(TreeNode selected) throws IOException {
        if (selected.name().equals(ROOT_NAME)) return selected;
        List<TreeNode> kids = selected.children();
        for (TreeNode k : kids) {
            if (k.isDirectory() && k.name().equals(ROOT_NAME)) return k;
        }
        for (TreeNode k : kids) {
            if (k.isDirectory() && k.name().equalsIgnoreCase("Content")) {
                for (TreeNode kk : k.children()) {
                    if (kk.isDirectory() && kk.name().equals(ROOT_NAME)) return kk;
                }
            }
        }
        for (TreeNode k : kids) {
            if (k.isDirectory() && isHex8(k.name())) return selected;
        }
        throw new ContentException(ContentException.Kind.ROOT_NOT_FOUND,
                "Não encontrei Content/" + ROOT_NAME + " na pasta escolhida. Selecione a pasta Content, "
                        + ROOT_NAME + " ou a que contém as pastas de Title ID.");
    }

    public static ScanResult scan(TreeNode selected, ScanListener listener) throws IOException {
        return scan(selected, listener, null);
    }

    public static ScanResult scan(TreeNode selected, ScanListener listener, Cache cache) throws IOException {
        ScanListener l = listener == null ? ScanListener.NONE : listener;
        TreeNode root = locateRoot(selected);
        List<ContentItem> items = new ArrayList<>();
        List<String> unexpected = new ArrayList<>();
        long[] analyzed = {0};
        Map<String, ContentItem> previous = cache == null ? Map.of() : cache.headers;
        Map<String, ContentItem> next = cache == null ? null : new HashMap<>();
        for (TreeNode title : root.children()) {
            check(l);
            if (!title.isDirectory() || !isHex8(title.name())) {
                unexpected.add(title.name());
                continue;
            }
            String titleId = title.name().toUpperCase(Locale.ROOT);
            for (TreeNode type : title.children()) {
                check(l);
                if (!type.isDirectory() || !isHex8(type.name())) {
                    unexpected.add(titleId + "/" + type.name());
                    continue;
                }
                scanTypeFolder(titleId, type, items, unexpected, analyzed, l, previous, next);
            }
        }
        check(l);
        if (cache != null) cache.headers = next;
        return new ScanResult(root.name(), markDuplicates(items), unexpected, analyzed[0]);
    }

    private static void scanTypeFolder(String titleId, TreeNode type, List<ContentItem> items,
                                       List<String> unexpected, long[] analyzed, ScanListener l,
                                       Map<String, ContentItem> previous, Map<String, ContentItem> next) throws IOException {
        String typeCode = type.name().toUpperCase(Locale.ROOT);
        String base = titleId + "/" + typeCode + "/";
        Map<String, ContentItem> byName = new LinkedHashMap<>();
        Map<String, long[]> dataDirs = new HashMap<>();
        for (TreeNode n : type.children()) {
            check(l);
            if (n.isDirectory()) {
                if (n.name().toLowerCase(Locale.ROOT).endsWith(".data")) {
                    long total = 0;
                    int count = 0;
                    for (TreeNode part : n.children()) {
                        check(l);
                        if (!part.isDirectory()) {
                            total += Math.max(0, part.length());
                            count++;
                        }
                    }
                    dataDirs.put(n.name().substring(0, n.name().length() - 5).toLowerCase(Locale.ROOT),
                            new long[]{total, count});
                } else {
                    unexpected.add(base + n.name());
                }
                continue;
            }
            String path = base + n.name();
            String revision = next == null ? null : n.revision();
            String key = revision == null ? null : path + "\n" + revision;
            ContentItem item = key == null ? null : previous.get(key);
            if (item == null) {
                analyzed[0]++;
                l.onProgress(analyzed[0], path);
                item = analyzeFile(path, n, titleId, typeCode);
            }
            if (key != null && item.state != IdState.UNREADABLE) next.put(key, item);
            byName.put(n.name().toLowerCase(Locale.ROOT), item);
        }
        for (Map.Entry<String, ContentItem> e : byName.entrySet()) {
            long[] d = dataDirs.remove(e.getKey());
            items.add(d == null ? e.getValue() : e.getValue().withData(d[0], (int) d[1]));
        }
        for (Map.Entry<String, long[]> e : dataDirs.entrySet()) { // .data sem cabeçalho
            items.add(new ContentItem(base + e.getKey() + ".data", e.getKey() + ".data", 0, e.getValue()[0],
                    (int) e.getValue()[1], titleId, typeCode, null, IdState.ORPHAN_DATA,
                    List.of("Pasta de partes do GOD sem o arquivo de cabeçalho '" + e.getKey() + "'."), null));
        }
    }

    static ContentItem analyzeFile(String path, TreeNode file, String titleId, String typeCode) {
        long size = file.length();
        byte[] buf = new byte[StfsHeaderParser.READ_BYTES];
        int n = 0;
        try (InputStream in = file.open()) {
            int r;
            while (n < buf.length && (r = in.read(buf, n, buf.length - n)) > 0) n += r;
        } catch (IOException e) {
            return new ContentItem(path, file.name(), size, 0, 0, titleId, typeCode, null, IdState.UNREADABLE,
                    List.of("Erro de leitura: " + e.getMessage()), null);
        }
        StfsHeaderParser.Result r = StfsHeaderParser.parse(buf, n);
        if (!r.ok()) {
            IdState st = r.failure() == StfsHeaderParser.Failure.TOO_SMALL && n >= 4
                    && isStfsMagic(buf) ? IdState.TRUNCATED : IdState.NOT_PACKAGE;
            if (r.failure() == StfsHeaderParser.Failure.BAD_FIELDS) st = IdState.NOT_PACKAGE;
            return new ContentItem(path, file.name(), size, 0, 0, titleId, typeCode, null, st,
                    List.of(r.message()), null);
        }
        StfsHeader h = r.header();
        List<String> notes = new ArrayList<>();
        IdState st = IdState.IDENTIFIED;
        if (!h.titleIdHex().equals(titleId)) {
            st = IdState.MISMATCH;
            notes.add("A pasta indica o título " + titleId + ", mas o pacote diz " + h.titleIdHex() + ".");
        }
        if (!h.contentTypeHex().equals(typeCode)) {
            st = IdState.MISMATCH;
            notes.add("A pasta indica o tipo " + typeCode + ", mas o pacote diz " + h.contentTypeHex() + ".");
        }
        if (h.hashStatus == StfsHeader.HashStatus.MISMATCH) {
            if (st == IdState.IDENTIFIED) st = IdState.SUSPECT;
            notes.add("O SHA-1 do cabeçalho não confere com o valor gravado no pacote.");
        }
        if (ContentKind.of(h.contentType) == null) {
            notes.add("Tipo de conteúdo não catalogado: 0x" + h.contentTypeHex() + ".");
        }
        return new ContentItem(path, file.name(), size, 0, 0, titleId, typeCode, h, st, notes, null);
    }

    private static List<ContentItem> markDuplicates(List<ContentItem> items) {
        Map<String, String> first = new HashMap<>();
        List<ContentItem> out = new ArrayList<>();
        for (ContentItem it : items) {
            if (it.header == null) {
                out.add(it);
                continue;
            }
            String key = it.header.fingerprint + ":" + it.sizeBytes;
            String prev = first.putIfAbsent(key, it.path);
            out.add(prev == null ? it : it.withDuplicateOf(prev));
        }
        return out;
    }

    private static boolean isStfsMagic(byte[] b) {
        String m = new String(b, 0, 4, java.nio.charset.StandardCharsets.ISO_8859_1);
        return Arrays.asList("CON ", "LIVE", "PIRS").contains(m);
    }

    public static boolean isHex8(String s) {
        if (s.length() != 8) return false;
        for (int i = 0; i < 8; i++) {
            char c = s.charAt(i);
            if (!((c >= '0' && c <= '9') || (c >= 'A' && c <= 'F') || (c >= 'a' && c <= 'f'))) return false;
        }
        return true;
    }

    private static void check(ScanListener l) throws ContentException {
        if (l.isCancelled()) {
            throw new ContentException(ContentException.Kind.CANCELLED, "Varredura cancelada.");
        }
    }
}
