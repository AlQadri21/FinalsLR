package com.finals.lr.platform.game

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class RawScreencapDecoderTest {
    @Test
    fun parsesSixteenByteRgbaHeader() {
        val width = 4
        val height = 3
        val bytes = makeRawFrame(width, height, format = 1, headerInts = 4)

        val header = RawScreencapDecoder.parseHeader(bytes)

        assertNotNull(header)
        assertEquals(width, header!!.width)
        assertEquals(height, header.height)
        assertEquals(RawScreencapDecoder.FORMAT_RGBA_8888, header.format)
        assertEquals(16, header.headerSize)
        assertEquals(width * height * 4, header.pixelByteCount)
    }

    @Test
    fun parsesTwelveByteLegacyRgbxHeader() {
        val width = 5
        val height = 2
        val bytes = makeRawFrame(width, height, format = 2, headerInts = 3)

        val header = RawScreencapDecoder.parseHeader(bytes)

        assertNotNull(header)
        assertEquals(width, header!!.width)
        assertEquals(height, header.height)
        assertEquals(RawScreencapDecoder.FORMAT_RGBX_8888, header.format)
        assertEquals(12, header.headerSize)
        assertEquals(width * height * 4, header.pixelByteCount)
    }

    @Test
    fun rejectsWrongPayloadSizeUnsupportedFormatAndInvalidDimensions() {
        val truncated = makeRawFrame(4, 3, format = 1, headerInts = 4).copyOf(20)
        val badFormat = makeRawFrame(4, 3, format = 5, headerInts = 4)
        val zeroWidth = makeRawFrame(0, 3, format = 1, headerInts = 4)

        assertNull(RawScreencapDecoder.parseHeader(truncated))
        assertNull(RawScreencapDecoder.parseHeader(badFormat))
        assertNull(RawScreencapDecoder.parseHeader(zeroWidth))
    }

    @Test
    fun parsesHeaderWhenBackingBufferIsLargerThanFileLength() {
        val frame = makeRawFrame(4, 3, format = 1, headerInts = 4)
        val oversizedBuffer = ByteArray(frame.size + 64)
        frame.copyInto(oversizedBuffer, destinationOffset = 0)

        val header = RawScreencapDecoder.parseHeader(oversizedBuffer, frame.size)

        assertNotNull(header)
        assertEquals(4, header!!.width)
        assertEquals(3, header.height)
        assertEquals(4 * 3 * 4, header.pixelByteCount)
        assertNull(RawScreencapDecoder.parseHeader(frame, length = oversizedBuffer.size))
        assertNull(RawScreencapDecoder.parseHeader(oversizedBuffer, length = 15))
    }

    private fun makeRawFrame(width: Int, height: Int, format: Int, headerInts: Int): ByteArray {
        val headerSize = headerInts * 4
        val pixelBytes = width * height * 4
        val buffer = ByteBuffer.allocate(headerSize + pixelBytes).order(ByteOrder.LITTLE_ENDIAN)
        buffer.putInt(width)
        buffer.putInt(height)
        buffer.putInt(format)
        if (headerInts == 4) {
            buffer.putInt(0) // dataspace
        }
        return buffer.array()
    }
}
