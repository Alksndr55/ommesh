package dev.cm4ker.meshnet.app.radio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class StreamFrameDecoderTest {
    @Test
    fun decodesSplitChunksAndMultipleFrames() {
        val dec = StreamFrameDecoder()
        val f1 = byteArrayOf(0x3E, 0x03, 0x00, 0x01, 0x02, 0x03)
        val f2 = byteArrayOf(0x3E, 0x02, 0x00, 0x0A, 0x0B)
        val combined = f1 + f2

        val out = mutableListOf<ByteArray>()
        for (b in combined) {
            out.addAll(dec.push(byteArrayOf(b)))
        }
        assertEquals(2, out.size)
        assertArrayEquals(byteArrayOf(0x01, 0x02, 0x03), out[0])
        assertArrayEquals(byteArrayOf(0x0A, 0x0B), out[1])
    }

    @Test
    fun resynchronizesAfterStrayGreaterThanBeforeValidFrame() {
        val dec = StreamFrameDecoder()
        // Stray '>' followed immediately by a real frame '>' len=2 payload=[0x05, 0x01]
        // lo = 0x3E ('>'), hi = 0x02 -> length = 0x023E (574 > 512), so decoder must
        // preserve lo='>' and treat hi=0x02 as the new LEN1!
        val stream = byteArrayOf(0x3E, 0x3E, 0x02, 0x00, 0x05, 0x01)
        val frames = dec.push(stream)
        assertEquals(1, frames.size)
        assertArrayEquals(byteArrayOf(0x05, 0x01), frames[0])
    }

    @Test
    fun ignoresZeroLengthAndOversizeAndRecovers() {
        val dec = StreamFrameDecoder(maxFrameSize = 172)
        val stream = byteArrayOf(
            // noise
            'h'.code.toByte(), 'i'.code.toByte(),
            // zero-length frame
            0x3E, 0x00, 0x00,
            // oversize frame (len = 0x0100 = 256 > 172)
            0x3E, 0x00, 0x01,
            // valid frame
            0x3E, 0x01, 0x00, 0x00
        )
        val frames = dec.push(stream)
        assertEquals(1, frames.size)
        assertArrayEquals(byteArrayOf(0x00), frames[0])
    }
}
