package app.x360pocket.content;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Serializa/deserializa o resultado da varredura em texto (uma linha por item, campos separados por
 * tabulação, com escape), para guardar no banco local como cache sem depender de bibliotecas.
 */
public final class ContentCodec {
    private static final String MAGIC = "X360CACHE1";
    private static final String NOTE_SEP = "\u001f";

    private ContentCodec() { }

    public static String encode(List<ContentItem> items) {
        StringBuilder sb = new StringBuilder(MAGIC).append('\n');
        for (ContentItem i : items) {
            List<String> f = new ArrayList<>();
            f.add(i.path); f.add(i.fileName); f.add(Long.toString(i.sizeBytes)); f.add(Long.toString(i.dataBytes));
            f.add(Integer.toString(i.dataFileCount)); f.add(i.folderTitleId); f.add(i.folderTypeCode);
            f.add(i.state.name()); f.add(String.join(NOTE_SEP, i.notes)); f.add(i.duplicateOf);
            StfsHeader h = i.header;
            f.add(h == null ? "0" : "1");
            if (h != null) {
                f.add(h.magic); f.add(Long.toString(h.headerSize)); f.add(Integer.toString(h.contentType));
                f.add(Integer.toString(h.metadataVersion)); f.add(Long.toString(h.contentSize));
                f.add(Long.toString(h.mediaId)); f.add(Long.toString(h.version)); f.add(Long.toString(h.baseVersion));
                f.add(Long.toString(h.titleId)); f.add(Integer.toString(h.platform)); f.add(Integer.toString(h.executableType));
                f.add(Integer.toString(h.discNumber)); f.add(Integer.toString(h.discCount)); f.add(h.displayName);
                f.add(h.displayDescription); f.add(h.publisher); f.add(h.titleName); f.add(h.hashStatus.name());
                f.add(h.fingerprint);
            }
            for (int k = 0; k < f.size(); k++) {
                if (k > 0) sb.append('\t');
                sb.append(esc(f.get(k)));
            }
            sb.append('\n');
        }
        return sb.toString();
    }

    public static List<ContentItem> decode(String text) throws IOException {
        String[] lines = text.split("\n", -1);
        if (lines.length == 0 || !lines[0].equals(MAGIC)) throw new IOException("Cache em formato desconhecido.");
        List<ContentItem> out = new ArrayList<>();
        try {
            for (int n = 1; n < lines.length; n++) {
                if (lines[n].isEmpty()) continue;
                String[] raw = lines[n].split("\t", -1);
                String[] f = new String[raw.length];
                for (int k = 0; k < raw.length; k++) f[k] = unesc(raw[k]);
                int p = 0;
                String path = f[p++], fileName = f[p++];
                long size = Long.parseLong(f[p++]), data = Long.parseLong(f[p++]);
                int dataCount = Integer.parseInt(f[p++]);
                String folderTitle = f[p++], folderType = f[p++];
                IdState state = IdState.valueOf(f[p++]);
                String notesRaw = f[p++];
                List<String> notes = notesRaw == null || notesRaw.isEmpty() ? new ArrayList<>()
                        : new ArrayList<>(java.util.Arrays.asList(notesRaw.split(NOTE_SEP, -1)));
                String dup = f[p++];
                StfsHeader h = null;
                if (f[p++].equals("1")) {
                    String magic = f[p++];
                    long headerSize = Long.parseLong(f[p++]);
                    int type = Integer.parseInt(f[p++]), meta = Integer.parseInt(f[p++]);
                    long contentSize = Long.parseLong(f[p++]), media = Long.parseLong(f[p++]);
                    long version = Long.parseLong(f[p++]), base = Long.parseLong(f[p++]), title = Long.parseLong(f[p++]);
                    int platform = Integer.parseInt(f[p++]), exec = Integer.parseInt(f[p++]);
                    int disc = Integer.parseInt(f[p++]), discs = Integer.parseInt(f[p++]);
                    String dn = f[p++], dd = f[p++], pub = f[p++], tn = f[p++];
                    StfsHeader.HashStatus hs = StfsHeader.HashStatus.valueOf(f[p++]);
                    String fp = f[p++];
                    h = new StfsHeader(magic, headerSize, type, meta, contentSize, media, version, base, title,
                            platform, exec, disc, discs, dn, dd, pub, tn, hs, fp);
                }
                out.add(new ContentItem(path, fileName, size, data, dataCount, folderTitle, folderType, h, state, notes, dup));
            }
        } catch (RuntimeException e) {
            throw new IOException("Cache corrompido: " + e.getMessage(), e);
        }
        return out;
    }

    private static String esc(String s) {
        if (s == null) return "\\N";
        return s.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n").replace("\r", "\\r");
    }

    private static String unesc(String s) {
        if (s.equals("\\N")) return null;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length()) {
                char d = s.charAt(++i);
                sb.append(d == 't' ? '\t' : d == 'n' ? '\n' : d == 'r' ? '\r' : d);
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }
}
