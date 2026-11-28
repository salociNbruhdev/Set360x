package app.x360pocket.transfer;

public enum VerifyMode {
    /** Confere o tamanho final no destino. Não prova que o conteúdo é idêntico. */
    SIZE,
    /** Além do tamanho, relê origem e destino e compara SHA-256. Exige que ambos permitam leitura por fluxo. */
    HASH
}
