package app.x360pocket.conversion.god;

public final class GodResult {
    private final int partCount;
    private final long blockCount;
    private final long dataBytes;
    private final byte[] rootMhtDigest;
    private final long[] partSizes;

    GodResult(int partCount, long blockCount, long dataBytes, byte[] rootMhtDigest, long[] partSizes) {
        this.partCount = partCount;
        this.blockCount = blockCount;
        this.dataBytes = dataBytes;
        this.rootMhtDigest = rootMhtDigest;
        this.partSizes = partSizes;
    }

    public int partCount() { return partCount; }
    public long blockCount() { return blockCount; }
    /** Bytes de dados do volume convertidos (antes do preenchimento do último bloco). */
    public long dataBytes() { return dataBytes; }
    /** SHA-1 da lista mestra da parte 0 após o encadeamento: valor que iria no cabeçalho CON. */
    public byte[] rootMhtDigest() { return rootMhtDigest.clone(); }
    public long partSize(int index) { return partSizes[index]; }
}
