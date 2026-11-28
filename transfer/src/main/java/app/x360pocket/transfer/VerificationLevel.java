package app.x360pocket.transfer;

/** Diferencia "copiado" de "verificado" e de "não verificável". */
public enum VerificationLevel {
    SIZE_MATCHED,
    HASH_MATCHED,
    /** Terminou sem erro, mas o destino não permitiu conferir o tamanho. */
    UNVERIFIED
}
