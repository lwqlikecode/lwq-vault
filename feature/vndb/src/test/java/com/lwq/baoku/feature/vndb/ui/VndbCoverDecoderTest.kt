package com.lwq.baoku.feature.vndb.ui

import android.os.Looper
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.zip.CRC32
import java.util.zip.Deflater
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VndbCoverDecoderTest {
    @Test
    fun decodeRunsBothBitmapFactoryStagesOffMainAndSamplesLargeSource() = runBlocking {
        val bytes = png(200, 100)
        val boundsThreads = mutableListOf<Thread>()
        val sampledThreads = mutableListOf<Thread>()
        val sampleSizes = mutableListOf<Int>()
        val decoder = VndbCoverDecoder(
            boundsDecoder = { source ->
                boundsThreads += Thread.currentThread()
                decodeCoverBounds(source)
            },
            sampledDecoder = { source, sampleSize ->
                sampledThreads += Thread.currentThread()
                sampleSizes += sampleSize
                decodeCoverBitmap(source, sampleSize)
            },
        )

        val bitmap = decoder.decode(bytes, targetWidth = 50, targetHeight = 25)

        assertNotNull(bitmap)
        assertEquals(4, sampleSizes.single())
        assertEquals(1, boundsThreads.size)
        assertEquals(1, sampledThreads.size)
        val mainThread = Looper.getMainLooper().thread
        assertTrue("bounds decode must move off main", boundsThreads.single() != mainThread)
        assertTrue("sampled decode must move off main", sampledThreads.single() != mainThread)
        assertEquals(50, bitmap!!.width)
        assertEquals(25, bitmap.height)
    }

    @Test
    fun decodeSkipsBothBitmapStagesUntilTargetSizeIsKnown() = runBlocking {
        var boundsCalls = 0
        var sampledCalls = 0
        val decoder = VndbCoverDecoder(
            boundsDecoder = {
                boundsCalls += 1
                CoverBounds(200, 100)
            },
            sampledDecoder = { _, _ ->
                sampledCalls += 1
                null
            },
        )

        assertNull(decoder.decode(png(200, 100), targetWidth = 0, targetHeight = 25))
        assertEquals(0, boundsCalls)
        assertEquals(0, sampledCalls)
    }

    @Test
    fun decodeRecomputesSamplingWhenTargetSizeChanges() = runBlocking {
        val bytes = png(200, 100)
        val sampleSizes = mutableListOf<Int>()
        val decoder = VndbCoverDecoder(
            sampledDecoder = { source, sampleSize ->
                sampleSizes += sampleSize
                decodeCoverBitmap(source, sampleSize)
            },
        )

        val larger = decoder.decode(bytes, targetWidth = 100, targetHeight = 50)
        val smaller = decoder.decode(bytes, targetWidth = 50, targetHeight = 25)

        assertNotNull(larger)
        assertNotNull(smaller)
        assertEquals(listOf(2, 4), sampleSizes)
        assertEquals(100, larger!!.width)
        assertEquals(50, larger.height)
        assertEquals(50, smaller!!.width)
        assertEquals(25, smaller.height)
    }

    private fun png(width: Int, height: Int): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))

        fun chunk(type: String, data: ByteArray) {
            out.write(ByteBuffer.allocate(4).putInt(data.size).array())
            val typeBytes = type.toByteArray(Charsets.US_ASCII)
            out.write(typeBytes)
            out.write(data)
            val crc = CRC32()
            crc.update(typeBytes)
            crc.update(data)
            out.write(ByteBuffer.allocate(4).putInt(crc.value.toInt()).array())
        }

        chunk(
            "IHDR",
            ByteBuffer.allocate(13)
                .putInt(width)
                .putInt(height)
                .put(8)
                .put(2)
                .put(0)
                .put(0)
                .put(0)
                .array(),
        )
        val raw = ByteArray((width * 3 + 1) * height)
        val compressed = ByteArrayOutputStream()
        val deflater = Deflater()
        deflater.setInput(raw)
        deflater.finish()
        val buffer = ByteArray(8 * 1024)
        while (!deflater.finished()) {
            val count = deflater.deflate(buffer)
            compressed.write(buffer, 0, count)
        }
        deflater.end()
        chunk("IDAT", compressed.toByteArray())
        chunk("IEND", ByteArray(0))
        return out.toByteArray()
    }
}
