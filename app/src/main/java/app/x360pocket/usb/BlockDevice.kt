package app.x360pocket.usb

/**
 * Fronteira entre o transporte (USB Host / SCSI) e os leitores de sistema de arquivos (FATX, etc.).
 * Implementação real via USB Host ainda NÃO existe (etapa 5); candidata: libaums (Apache-2.0)
 * como camada de bloco, com leitor FATX próprio por cima.
 */
interface BlockDevice {
    val blockSize: Int
    val blockCount: Long
    val isReadOnly: Boolean

    /** Lê [length] bytes a partir de [offsetBytes]; deve lançar IOException em falha de leitura. */
    fun read(offsetBytes: Long, length: Int): ByteArray
}
