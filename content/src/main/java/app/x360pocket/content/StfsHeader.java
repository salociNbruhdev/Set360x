package app.x360pocket.content;

/** Metadados lidos do cabeçalho de um pacote STFS (CON/LIVE/PIRS). Imutável. */
public final class StfsHeader {
    public enum HashStatus {
        /** O SHA-1 do cabeçalho confere com o valor gravado. */
        MATCH,
        /** Não confere: pacote modificado, formato diferente ou corrompido. */
        MISMATCH,
        /** Não havia bytes suficientes lidos para calcular. */
        NOT_VERIFIED
    }

    public final String magic;
    public final long headerSize;
    public final int contentType;
    public final int metadataVersion;
    public final long contentSize;
    public final long mediaId;
    public final long version;
    public final long baseVersion;
    public final long titleId;
    public final int platform;
    public final int executableType;
    public final int discNumber;
    public final int discCount;
    public final String displayName;
    public final String displayDescription;
    public final String publisher;
    public final String titleName;
    public final HashStatus hashStatus;
    /** SHA-1 (hex) dos bytes do cabeçalho lidos; serve como impressão digital para achar duplicados. */
    public final String fingerprint;

    StfsHeader(String magic, long headerSize, int contentType, int metadataVersion, long contentSize,
               long mediaId, long version, long baseVersion, long titleId, int platform, int executableType,
               int discNumber, int discCount, String displayName, String displayDescription, String publisher,
               String titleName, HashStatus hashStatus, String fingerprint) {
        this.magic = magic;
        this.headerSize = headerSize;
        this.contentType = contentType;
        this.metadataVersion = metadataVersion;
        this.contentSize = contentSize;
        this.mediaId = mediaId;
        this.version = version;
        this.baseVersion = baseVersion;
        this.titleId = titleId;
        this.platform = platform;
        this.executableType = executableType;
        this.discNumber = discNumber;
        this.discCount = discCount;
        this.displayName = displayName;
        this.displayDescription = displayDescription;
        this.publisher = publisher;
        this.titleName = titleName;
        this.hashStatus = hashStatus;
        this.fingerprint = fingerprint;
    }

    public String titleIdHex() { return hex8(titleId); }

    public String contentTypeHex() { return hex8(contentType & 0xFFFFFFFFL); }

    public Category category() { return ContentKind.categoryFor(contentType); }

    public String kindLabel() { return ContentKind.labelFor(contentType); }

    /** Versão do Xbox: major(4 bits).minor(4).build(16).revisão(8). */
    public static String versionString(long v) {
        return ((v >>> 28) & 0xF) + "." + ((v >>> 24) & 0xF) + "." + ((v >>> 8) & 0xFFFF) + "." + (v & 0xFF);
    }

    public static String hex8(long v) {
        return String.format("%08X", v & 0xFFFFFFFFL);
    }
}
