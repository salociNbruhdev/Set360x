package app.x360pocket.fatx

enum class FatxByteOrder {
    /** Magic "FATX" no início da partição; campos little-endian (Xbox original). */
    LITTLE_ENDIAN_XBOX_ORIGINAL,

    /** Magic "XTAF" no início da partição; campos big-endian (Xbox 360). */
    BIG_ENDIAN_XBOX_360,
}

/**
 * Campos do superbloco FATX lidos dos 16 primeiros bytes da partição.
 * [rootDirFirstCluster]: campo em 0x0C — interpretação a validar contra Velocity-Next e hardware real.
 */
data class FatxSuperblock(
    val byteOrder: FatxByteOrder,
    val volumeId: Long,
    val sectorsPerCluster: Long,
    val rootDirFirstCluster: Long,
)

sealed interface FatxParseResult {
    data class Ok(val superblock: FatxSuperblock) : FatxParseResult
    data class Invalid(val reason: String) : FatxParseResult
}

/**
 * Parser somente-leitura do superbloco. NÃO localiza partições (offsets variam por dispositivo e
 * precisam ser validados em hardware): recebe os bytes que começam no início da partição.
 */
object FatxSuperblockParser {
    const val MIN_SIZE = 16

    fun parse(bytes: ByteArray): FatxParseResult {
        if (bytes.size < MIN_SIZE) {
            return FatxParseResult.Invalid("Dados insuficientes: ${bytes.size} bytes (mínimo $MIN_SIZE).")
        }
        val magic = String(bytes, 0, 4, Charsets.ISO_8859_1)
        val order = when (magic) {
            "FATX" -> FatxByteOrder.LITTLE_ENDIAN_XBOX_ORIGINAL
            "XTAF" -> FatxByteOrder.BIG_ENDIAN_XBOX_360
            else -> return FatxParseResult.Invalid("Assinatura FATX/XTAF não encontrada.")
        }
        val volumeId = readU32(bytes, 4, order)
        val sectorsPerCluster = readU32(bytes, 8, order)
        val rootCluster = readU32(bytes, 12, order)

        if (sectorsPerCluster == 0L || sectorsPerCluster > 128L || (sectorsPerCluster and (sectorsPerCluster - 1)) != 0L) {
            return FatxParseResult.Invalid("Setores por cluster inválido: $sectorsPerCluster.")
        }
        if (rootCluster == 0L) {
            return FatxParseResult.Invalid("Cluster raiz inválido: 0.")
        }
        return FatxParseResult.Ok(FatxSuperblock(order, volumeId, sectorsPerCluster, rootCluster))
    }

    private fun readU32(b: ByteArray, off: Int, order: FatxByteOrder): Long {
        val v = (0..3).map { b[off + it].toLong() and 0xFF }
        return when (order) {
            FatxByteOrder.LITTLE_ENDIAN_XBOX_ORIGINAL -> v[0] or (v[1] shl 8) or (v[2] shl 16) or (v[3] shl 24)
            FatxByteOrder.BIG_ENDIAN_XBOX_360 -> v[3] or (v[2] shl 8) or (v[1] shl 16) or (v[0] shl 24)
        }
    }
}
