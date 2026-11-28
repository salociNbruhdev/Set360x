package app.x360pocket.conversion.xdvdfs;

import java.util.Collections;
import java.util.List;
import java.util.Map;

public final class ExtractionResult {
    private final ImageSummary summary;
    private final boolean verified;
    private final Map<String, String> sha256;
    private final List<String> warnings;

    ExtractionResult(ImageSummary summary, boolean verified, Map<String, String> sha256, List<String> warnings) {
        this.summary = summary;
        this.verified = verified;
        this.sha256 = Collections.unmodifiableMap(sha256);
        this.warnings = Collections.unmodifiableList(warnings);
    }

    public ImageSummary summary() { return summary; }

    /** true se todos os arquivos foram relidos do destino e bateram (tamanho e SHA-256). */
    public boolean verified() { return verified; }

    /** Caminho relativo -> SHA-256 (hex) dos bytes lidos da imagem. */
    public Map<String, String> sha256() { return sha256; }

    public List<String> warnings() { return warnings; }
}
