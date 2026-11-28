package app.x360pocket.ftp;

/** Diferencia "enviado" de "verificado" e de "não verificável". */
public enum Verification {
    /** Servidor informou o tamanho e ele bate com o esperado. Não prova integridade do conteúdo. */
    SIZE_MATCHED,
    /** Transferência terminou sem erro, mas o servidor não permite conferir o tamanho. */
    UNVERIFIABLE
}
