package app.x360pocket.conversion.xdvdfs;

public final class ExtractionOptions {
    private final long availableBytes;
    private final boolean verify;

    private ExtractionOptions(long availableBytes, boolean verify) {
        this.availableBytes = availableBytes;
        this.verify = verify;
    }

    /** Espaço desconhecido (-1) e verificação por releitura ligada. */
    public static ExtractionOptions defaults() {
        return new ExtractionOptions(-1, true);
    }

    public ExtractionOptions withAvailableBytes(long bytes) {
        return new ExtractionOptions(bytes, verify);
    }

    public ExtractionOptions withVerify(boolean v) {
        return new ExtractionOptions(availableBytes, v);
    }

    /** Espaço livre no destino em bytes; negativo = não mensurável. */
    public long availableBytes() { return availableBytes; }

    public boolean verify() { return verify; }
}
