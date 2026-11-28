package app.x360pocket.conversion.xdvdfs;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Leitor somente-leitura de XDVDFS. Lê apenas descritor e tabelas de diretório (limitadas);
 * dados de arquivos são lidos em blocos por quem chama, via {@link #readFileData}.
 */
public final class XdvdfsImage {
    public static final int SECTOR_SIZE = 2048;
    public static final int MAX_DIRECTORY_TABLE_BYTES = 16 * 1024 * 1024;
    public static final int MAX_ENTRIES = 500_000;
    public static final int MAX_DEPTH = 64;

    private static final long DESCRIPTOR_SECTOR = 32;
    private static final byte[] MAGIC = "MICROSOFT*XBOX*MEDIA".getBytes(StandardCharsets.US_ASCII);
    private static final int ATTR_DIRECTORY = 0x10;
    private static final int ENTRY_HEADER = 14;

    private final RandomAccessSource source;
    private final XdvdfsLayout layout;
    private final long partitionOffset;
    private final long partitionLength;
    private final long rootSector;
    private final long rootSize;

    private XdvdfsImage(RandomAccessSource source, XdvdfsLayout layout, long partitionLength,
                        long rootSector, long rootSize) {
        this.source = source;
        this.layout = layout;
        this.partitionOffset = layout.offset();
        this.partitionLength = partitionLength;
        this.rootSector = rootSector;
        this.rootSize = rootSize;
    }

    public XdvdfsLayout layout() {
        return layout;
    }

    public long rootTableEnd() {
        return rootSize == 0 ? 0 : rootSector * SECTOR_SIZE + rootSize;
    }

    public static XdvdfsImage open(RandomAccessSource source) throws IOException {
        long length = source.length();
        byte[] sector = new byte[SECTOR_SIZE];
        for (XdvdfsLayout layout : XdvdfsLayout.values()) {
            long base = layout.offset();
            long descriptorPos = base + DESCRIPTOR_SECTOR * SECTOR_SIZE;
            if (length < descriptorPos + SECTOR_SIZE) {
                continue;
            }
            source.readFully(descriptorPos, sector, 0, SECTOR_SIZE);
            if (!matchesMagic(sector, 0) || !matchesMagic(sector, 0x7EC)) {
                continue;
            }
            long rootSector = u32(sector, 0x14);
            long rootSize = u32(sector, 0x18);
            long partitionLength = length - base;
            if (rootSize > MAX_DIRECTORY_TABLE_BYTES) {
                throw new XdvdfsException(XdvdfsException.Kind.LIMIT_EXCEEDED,
                        "Tabela de diretório raiz grande demais (" + rootSize + " bytes).");
            }
            if (rootSize > 0 && rootSector * SECTOR_SIZE + rootSize > partitionLength) {
                throw new XdvdfsException(XdvdfsException.Kind.TRUNCATED,
                        "A imagem termina antes da tabela de diretório raiz (arquivo incompleto?).");
            }
            return new XdvdfsImage(source, layout, partitionLength, rootSector, rootSize);
        }
        throw new XdvdfsException(XdvdfsException.Kind.NOT_XDVDFS,
                "Assinatura XDVDFS não encontrada (layouts testados: XISO, XGD1, XGD2, XGD3). "
                        + "O arquivo não é uma imagem de Xbox/Xbox 360 suportada.");
    }

    /** Lê dados de um arquivo da imagem. Os limites já foram validados em {@link #listEntries()}. */
    public void readFileData(XdvdfsEntry entry, long offsetInFile, byte[] dst, int len) throws IOException {
        if (entry.isDirectory() || offsetInFile < 0 || offsetInFile + len > entry.size()) {
            throw new IllegalArgumentException("Leitura fora dos limites do arquivo " + entry.path());
        }
        source.readFully(partitionOffset + entry.sector() * SECTOR_SIZE + offsetInFile, dst, 0, len);
    }

    /** Percorre toda a árvore (pais antes dos filhos). Valida limites, nomes, ciclos e duplicatas. */
    public List<XdvdfsEntry> listEntries() throws IOException {
        List<XdvdfsEntry> out = new ArrayList<>();
        Deque<DirJob> jobs = new ArrayDeque<>();
        jobs.push(new DirJob("", rootSector, rootSize, 0));
        while (!jobs.isEmpty()) {
            DirJob job = jobs.pop();
            walkDirectory(job, out, jobs);
        }
        return out;
    }

    private void walkDirectory(DirJob job, List<XdvdfsEntry> out, Deque<DirJob> jobs) throws IOException {
        if (job.size == 0) {
            return;
        }
        byte[] table = new byte[(int) job.size];
        source.readFully(partitionOffset + job.sector * SECTOR_SIZE, table, 0, table.length);
        if (table.length >= 4 && (table[0] & table[1] & table[2] & table[3]) == (byte) 0xFF) {
            return; // marcador de diretório vazio (tabela preenchida com 0xFF)
        }
        Set<Integer> visited = new HashSet<>();
        Set<String> names = new HashSet<>();
        Deque<Raw> stack = new ArrayDeque<>();
        int next = 0;
        boolean hasNext = true;
        while (hasNext || !stack.isEmpty()) {
            while (hasNext) {
                if (!visited.add(next)) {
                    throw new XdvdfsException(XdvdfsException.Kind.INVALID_ENTRY,
                            "Tabela de diretório com ciclo ou entrada compartilhada em '" + displayPath(job.path) + "'.");
                }
                Raw raw = parseEntry(table, next);
                stack.push(raw);
                hasNext = raw.left != 0;
                next = raw.left * 4;
            }
            Raw raw = stack.pop();
            emit(job, raw, names, out, jobs);
            hasNext = raw.right != 0;
            next = raw.right * 4;
        }
    }

    private void emit(DirJob job, Raw raw, Set<String> names, List<XdvdfsEntry> out, Deque<DirJob> jobs)
            throws IOException {
        if (!names.add(raw.name.toLowerCase(Locale.ROOT))) {
            throw new XdvdfsException(XdvdfsException.Kind.INVALID_ENTRY,
                    "Nome duplicado em '" + displayPath(job.path) + "': " + raw.name);
        }
        if (out.size() >= MAX_ENTRIES) {
            throw new XdvdfsException(XdvdfsException.Kind.LIMIT_EXCEEDED,
                    "Mais de " + MAX_ENTRIES + " entradas na imagem.");
        }
        String path = job.path.isEmpty() ? raw.name : job.path + "/" + raw.name;
        boolean dir = (raw.attributes & ATTR_DIRECTORY) != 0;
        if (raw.size > 0 && raw.sector * SECTOR_SIZE + raw.size > partitionLength) {
            throw new XdvdfsException(XdvdfsException.Kind.TRUNCATED,
                    "'" + path + "' aponta para além do fim da imagem (arquivo incompleto?).");
        }
        if (dir) {
            if (raw.size > MAX_DIRECTORY_TABLE_BYTES) {
                throw new XdvdfsException(XdvdfsException.Kind.LIMIT_EXCEEDED,
                        "Tabela de diretório grande demais em '" + path + "'.");
            }
            if (job.depth + 1 > MAX_DEPTH) {
                throw new XdvdfsException(XdvdfsException.Kind.LIMIT_EXCEEDED,
                        "Profundidade de diretórios acima de " + MAX_DEPTH + ".");
            }
            out.add(new XdvdfsEntry(path, true, raw.sector, raw.size));
            jobs.push(new DirJob(path, raw.sector, raw.size, job.depth + 1));
        } else {
            out.add(new XdvdfsEntry(path, false, raw.sector, raw.size));
        }
    }

    private static Raw parseEntry(byte[] t, int off) throws XdvdfsException {
        if (off < 0 || off + ENTRY_HEADER > t.length) {
            throw new XdvdfsException(XdvdfsException.Kind.INVALID_ENTRY,
                    "Ponteiro de entrada fora da tabela de diretório.");
        }
        Raw r = new Raw();
        r.left = u16(t, off);
        r.right = u16(t, off + 2);
        r.sector = u32(t, off + 4);
        r.size = u32(t, off + 8);
        r.attributes = t[off + 12] & 0xFF;
        int nameLen = t[off + 13] & 0xFF;
        if (nameLen == 0 || off + ENTRY_HEADER + nameLen > t.length) {
            throw new XdvdfsException(XdvdfsException.Kind.INVALID_ENTRY, "Entrada com nome inválido.");
        }
        r.name = new String(t, off + ENTRY_HEADER, nameLen, StandardCharsets.ISO_8859_1);
        validateName(r.name);
        return r;
    }

    private static void validateName(String name) throws XdvdfsException {
        if (name.equals(".") || name.equals("..")) {
            throw unsafe(name);
        }
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c < 0x20 || c == 0x7F || c == '/' || c == '\\') {
                throw unsafe(name);
            }
        }
    }

    private static XdvdfsException unsafe(String name) {
        StringBuilder safe = new StringBuilder();
        for (char c : name.toCharArray()) {
            safe.append(c < 0x20 || c == 0x7F ? '?' : c);
        }
        return new XdvdfsException(XdvdfsException.Kind.UNSAFE_PATH,
                "Nome de arquivo inseguro na imagem: \"" + safe + "\". Extração recusada.");
    }

    private static String displayPath(String p) {
        return p.isEmpty() ? "/" : p;
    }

    private static boolean matchesMagic(byte[] b, int off) {
        return Arrays.equals(Arrays.copyOfRange(b, off, off + MAGIC.length), MAGIC);
    }

    private static int u16(byte[] b, int o) {
        return (b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8);
    }

    private static long u32(byte[] b, int o) {
        return (b[o] & 0xFFL) | ((b[o + 1] & 0xFFL) << 8) | ((b[o + 2] & 0xFFL) << 16) | ((b[o + 3] & 0xFFL) << 24);
    }

    private static final class Raw {
        int left;
        int right;
        long sector;
        long size;
        int attributes;
        String name;
    }

    private static final class DirJob {
        final String path;
        final long sector;
        final long size;
        final int depth;

        DirJob(String path, long sector, long size, int depth) {
            this.path = path;
            this.sector = sector;
            this.size = size;
            this.depth = depth;
        }
    }
}
