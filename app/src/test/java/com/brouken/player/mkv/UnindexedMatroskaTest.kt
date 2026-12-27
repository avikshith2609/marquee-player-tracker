package com.brouken.player.mkv

import androidx.media3.common.C
import androidx.media3.common.DataReader
import androidx.media3.extractor.DefaultExtractorInput
import androidx.media3.extractor.DiscardingTrackOutput
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.TrackOutput
import androidx.media3.extractor.mkv.MatroskaExtractor
import androidx.media3.extractor.text.DefaultSubtitleParserFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.util.Random

/** A made-up Matroska video without an index: seeking in it lands where it should. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = android.app.Application::class)
class UnindexedMatroskaTest {

    private class Times : ExtractorOutput {
        val times = ArrayList<Long>()
        var map: SeekMap? = null
        override fun track(id: Int, type: Int): TrackOutput = object : TrackOutput {
            private val sink = DiscardingTrackOutput()
            override fun format(format: androidx.media3.common.Format) = Unit
            override fun sampleData(input: DataReader, length: Int, allowEndOfInput: Boolean, part: Int) = sink.sampleData(input, length, allowEndOfInput, part)
            override fun sampleData(data: androidx.media3.common.util.ParsableByteArray, length: Int, part: Int) = sink.sampleData(data, length, part)
            override fun sampleMetadata(timeUs: Long, flags: Int, size: Int, offset: Int, cryptoData: TrackOutput.CryptoData?) { times += timeUs }
        }
        override fun endTracks() = Unit
        override fun seekMap(seekMap: SeekMap) { map = seekMap }
    }

    private fun id(vararg b: Int) = ByteArray(b.size) { b[it].toByte() }

    private fun element(id: ByteArray, data: ByteArray): ByteArray {
        val n = data.size
        return id + byteArrayOf(0x10.or(n ushr 24).toByte(), (n ushr 16).toByte(), (n ushr 8).toByte(), n.toByte()) + data
    }

    private fun number(value: Long, size: Int) = ByteArray(size) { (value ushr 8 * (size - 1 - it)).toByte() }

    /** [seconds] of pictures, a cluster every 5 s, the second half three times the size of the first. */
    private fun video(seconds: Int, checksums: Boolean): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(element(id(0x1A, 0x45, 0xDF, 0xA3), element(id(0x42, 0x82), "matroska".toByteArray())))
        out.write(id(0x18, 0x53, 0x80, 0x67, 0x01, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF))
        out.write(element(id(0xEC), ByteArray(4000)))
        out.write(element(id(0x15, 0x49, 0xA9, 0x66), element(id(0x2A, 0xD7, 0xB1), number(1_000_000, 3)) +
            element(id(0x44, 0x89), number(java.lang.Double.doubleToLongBits(seconds * 1000.0), 8))))
        out.write(element(id(0x16, 0x54, 0xAE, 0x6B), element(id(0xAE), element(id(0xD7), number(1, 1)) + element(id(0x73, 0xC5), number(1, 1)) +
            element(id(0x83), number(1, 1)) + element(id(0x86), "V_VP8".toByteArray()) +
            element(id(0xE0), element(id(0xB0), number(1280, 2)) + element(id(0xBA), number(720, 2))))))
        val random = Random(7)
        for (at in 0 until seconds step 5) {
            var cluster = if (checksums) element(id(0xBF), ByteArray(4)).let { id(0xBF, 0x84) + ByteArray(4) } else ByteArray(0)
            cluster += id(0xE7, 0x84) + number(at * 1000L, 4)
            for (frame in 0 until 25) {
                val picture = ByteArray((if (at < seconds / 2) 1000 else 3000) + random.nextInt(500)).also { random.nextBytes(it) }
                cluster += element(id(0xA3), id(0x81) + number(frame * 200L, 2) + byteArrayOf(if (frame == 0) 0x80.toByte() else 0) + picture)
            }
            out.write(element(id(0x1F, 0x43, 0xB6, 0x75), cluster))
        }
        return out.toByteArray()
    }

    private fun reader(data: ByteArray, from: Long) = object : DataReader {
        var at = from.toInt()
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (at >= data.size) return C.RESULT_END_OF_INPUT
            val n = minOf(length, data.size - at, 1460)
            System.arraycopy(data, at, buffer, offset, n)
            at += n
            return n
        }
    }

    /** Reads until [samples] pictures have come; how many times it had to go elsewhere in the file. */
    private fun read(extractor: Extractor, data: ByteArray, from: Long, out: Times, samples: Int): Int {
        var input = DefaultExtractorInput(reader(data, from), from, data.size.toLong())
        val go = PositionHolder()
        var jumps = 0
        val before = out.times.size
        while (out.times.size - before < samples) {
            when (extractor.read(input, go)) {
                Extractor.RESULT_END_OF_INPUT -> return jumps
                Extractor.RESULT_SEEK -> {
                    jumps++
                    assertTrue("it keeps looking", jumps < 30)
                    input = DefaultExtractorInput(reader(data, go.position), go.position, data.size.toLong())
                }
            }
        }
        return jumps
    }

    private fun matroska() = MatroskaExtractor(DefaultSubtitleParserFactory())

    @Test
    fun media3AloneCantSeekInIt() {
        val out = Times()
        val alone = matroska()
        alone.init(out)
        read(alone, video(60, false), 0, out, 3)
        assertFalse(out.map!!.isSeekable)
    }

    @Test
    fun seeksLandJustBefore() {
        for (checksums in listOf(false, true)) {
            val data = video(1300, checksums)
            val out = Times()
            val extractor = UnindexedMatroskaFactory(ExtractorsFactory { arrayOf(matroska()) }).createExtractors()[0]
            extractor.init(out)
            read(extractor, data, 0, out, 40)
            val map = out.map!!
            assertTrue(map.isSeekable)
            assertEquals(1_300_000_000L, map.durationUs)
            assertEquals(0L, out.times[0])
            for (second in listOf(700, 6, 0, 1, 12, 95, 1299, 650, 1000, 30, 3)) {
                val target = second * 1_000_000L
                val points = map.getSeekPoints(target)
                assertEquals(target, points.first.timeUs)
                out.times.clear()
                extractor.seek(points.first.position, target)
                val jumps = read(extractor, data, points.first.position, out, 30)
                val first = out.times[0]
                println("to $second s: from ${first / 1000} ms, $jumps jumps")
                assertTrue("$second s started at $first", first <= target && target - first <= 21_000_000L)
                assertTrue("$jumps jumps to $second s", jumps <= 8)
                assertTrue(out.times.zipWithNext().all { (a, b) -> b > a })
            }
        }
    }
}
