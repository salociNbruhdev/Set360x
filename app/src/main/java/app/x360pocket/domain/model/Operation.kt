package app.x360pocket.domain.model

enum class OperationType(val label: String) {
    ISO_TO_GOD("ISO → GOD"),
    ISO_TO_XEX_FOLDER("ISO → Pasta do jogo (XEX)"),
    FTP_TRANSFER("Transferência FTP"),
    FILE_OPERATION("Operação de arquivos"),
}

enum class OperationStatus(val label: String) {
    RUNNING("Em andamento"),
    COMPLETED("Concluída"),
    FAILED("Falhou"),
    CANCELLED("Cancelada"),
    INTERRUPTED("Interrompida"),
}

/** Estado de maturidade de cada funcionalidade, exibido na UI para nunca simular suporte inexistente. */
enum class FeatureStatus(val label: String) {
    NOT_IMPLEMENTED("Não implementado"),
    PARTIAL("Parcial"),
    IMPLEMENTED("Implementado"),
    HARDWARE_PENDING("Teste em hardware pendente"),
}
