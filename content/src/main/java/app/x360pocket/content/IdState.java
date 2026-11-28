package app.x360pocket.content;

/** Quão confiável é a identificação de um item. */
public enum IdState {
    /** Cabeçalho STFS válido e de acordo com as pastas (título e tipo). */
    IDENTIFIED("Identificado"),
    /** Cabeçalho válido, mas pasta e cabeçalho discordam no Title ID ou no tipo. */
    MISMATCH("Pasta diverge do cabeçalho"),
    /** Cabeçalho válido, mas o SHA-1 do cabeçalho não confere. */
    SUSPECT("Cabeçalho não confere (possível corrupção ou modificação)"),
    /** Arquivo sem assinatura STFS. */
    NOT_PACKAGE("Não é um pacote STFS"),
    TRUNCATED("Arquivo truncado"),
    UNREADABLE("Não foi possível ler"),
    /** Pasta .data (partes do GOD) sem o arquivo de cabeçalho correspondente. */
    ORPHAN_DATA("Partes de dados sem cabeçalho");

    private final String label;

    IdState(String label) { this.label = label; }

    public String label() { return label; }
}
