package app.x360pocket.transfer;

/** O que fazer quando o arquivo de destino já existe. */
public enum ConflictPolicy {
    /** Pula se existir com o mesmo tamanho (conteúdo NÃO é comparado); tamanho diferente falha sem sobrescrever. */
    SKIP_SAME_SIZE,
    /** Falha o item se existir. */
    FAIL,
    /** Substitui só depois de a cópia nova estar completa e conferida. Escolha explícita do usuário. */
    OVERWRITE
}
