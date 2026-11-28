package app.x360pocket.fatx

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Fixtures sintéticas (bytes montados no teste). Não usam dados de jogos nem de consoles. */
class FatxSuperblockParserTest {

    private fun header(magic: String, order: ByteOrder, vol: Int, spc: Int, root: Int): ByteArray =
        ByteBuffer.allocate(16).order(order).apply {
            put(magic.toByteArray(Charsets.ISO_8859_1))
            putInt(vol); putInt(spc); putInt(root)
        }.array()

    @Test fun lerSuperblocoXbox360BigEndian() {
        val r = FatxSuperblockParser.parse(header("XTAF", ByteOrder.BIG_ENDIAN, 0x11223344, 32, 1))
        val sb = (r as FatxParseResult.Ok).superblock
        assertEquals(FatxByteOrder.BIG_ENDIAN_XBOX_360, sb.byteOrder)
        assertEquals(0x11223344L, sb.volumeId)
        assertEquals(32L, sb.sectorsPerCluster)
        assertEquals(1L, sb.rootDirFirstCluster)
    }

    @Test fun lerSuperblocoXboxOriginalLittleEndian() {
        val r = FatxSuperblockParser.parse(header("FATX", ByteOrder.LITTLE_ENDIAN, 7, 4, 1))
        val sb = (r as FatxParseResult.Ok).superblock
        assertEquals(FatxByteOrder.LITTLE_ENDIAN_XBOX_ORIGINAL, sb.byteOrder)
        assertEquals(4L, sb.sectorsPerCluster)
    }

    @Test fun rejeitaAssinaturaDesconhecida() {
        val r = FatxSuperblockParser.parse(header("NTFS", ByteOrder.BIG_ENDIAN, 1, 32, 1))
        assertTrue(r is FatxParseResult.Invalid)
    }

    @Test fun rejeitaDadosTruncados() {
        assertTrue(FatxSuperblockParser.parse(ByteArray(8)) is FatxParseResult.Invalid)
    }

    @Test fun rejeitaSetoresPorClusterInvalido() {
        assertTrue(FatxSuperblockParser.parse(header("XTAF", ByteOrder.BIG_ENDIAN, 1, 3, 1)) is FatxParseResult.Invalid)
        assertTrue(FatxSuperblockParser.parse(header("XTAF", ByteOrder.BIG_ENDIAN, 1, 0, 1)) is FatxParseResult.Invalid)
    }
}
