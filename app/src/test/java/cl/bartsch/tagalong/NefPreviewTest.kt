package cl.bartsch.tagalong

import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.ByteBuffer

class NefPreviewTest {
    /** Big-endian TIFF like a D780 NEF: IFD0 (small JPEG) -> SubIFD0 (full-size JPEG). */
    private fun nef(): ByteArray {
        val b = ByteBuffer.allocate(200)                       // big-endian by default, like a NEF
        b.put('M'.code.toByte()).put('M'.code.toByte()).putShort(42).putInt(8)
        fun ifd(at: Int, entries: List<IntArray>) {           // [tag, type, count, value]
            b.position(at); b.putShort(entries.size.toShort())
            entries.forEach { (tag, type, n, v) ->
                b.putShort(tag.toShort()).putShort(type.toShort()).putInt(n)
                if (type == 3) b.putShort(v.toShort()).putShort(0) else b.putInt(v)
            }
            b.putInt(0)                                        // no next IFD
        }
        ifd(8, listOf(intArrayOf(0x0100, 3, 1, 160), intArrayOf(0x0101, 3, 1, 120),
            intArrayOf(0x014A, 4, 1, 100), intArrayOf(0x0201, 4, 1, 5000), intArrayOf(0x0202, 4, 1, 1234)))
        ifd(100, listOf(intArrayOf(0x0100, 4, 1, 6048), intArrayOf(0x0101, 4, 1, 4024),
            intArrayOf(0x0201, 4, 1, 90000), intArrayOf(0x0202, 4, 1, 1_000_000)))
        return b.array()
    }

    @Test fun findsIfd0AndSubIfdJpegs() {
        val f = nef()
        val got = NefPreview.find({ off, len -> f.copyOfRange(off.toInt(), off.toInt() + len) })
        assertEquals(listOf(
            NefPreview.Jpeg("IFD0", 5000, 1234, 160, 120),
            NefPreview.Jpeg("IFD0/Sub0", 90000, 1_000_000, 6048, 4024),
        ), got)
    }
}
