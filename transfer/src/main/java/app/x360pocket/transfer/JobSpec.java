package app.x360pocket.transfer;

/**
 * Pedido de transferência: arquivo ou pasta completa de {@code srcPath} (no endpoint de origem) para
 * {@code dstPath} (no de destino). Para pastas, {@code dstPath} é a pasta que receberá o conteúdo.
 */
public final class JobSpec {
    final String label;
    final Endpoint src;
    final String srcPath;
    final Endpoint dst;
    final String dstPath;
    ConflictPolicy conflict = ConflictPolicy.SKIP_SAME_SIZE;
    VerifyMode verify = VerifyMode.SIZE;
    boolean useTempFile = true;

    public JobSpec(String label, Endpoint src, String srcPath, Endpoint dst, String dstPath) {
        if (src == null || dst == null) throw new IllegalArgumentException("origem e destino são obrigatórios");
        this.label = label == null ? "" : label;
        this.src = src;
        this.srcPath = srcPath == null ? "" : srcPath;
        this.dst = dst;
        this.dstPath = dstPath == null ? "" : dstPath;
    }

    public JobSpec conflict(ConflictPolicy c) { this.conflict = c; return this; }

    public JobSpec verify(VerifyMode v) { this.verify = v; return this; }

    /**
     * Grava em "nome.x360part" e só renomeia ao fim (padrão). Desligar grava direto no nome final: não há
     * retomada segura e uma falha deixa o nome final com conteúdo parcial (que a fila apaga quando pode).
     */
    public JobSpec useTempFile(boolean b) { this.useTempFile = b; return this; }

    public String label() { return label; }
    public Endpoint source() { return src; }
    public String sourcePath() { return srcPath; }
    public Endpoint destination() { return dst; }
    public String destinationPath() { return dstPath; }
    public ConflictPolicy conflict() { return conflict; }
    public VerifyMode verification() { return verify; }
    public boolean usesTempFile() { return useTempFile; }
}
