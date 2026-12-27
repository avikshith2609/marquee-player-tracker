package com.brouken.player.mkv

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.SeekPoint
import androidx.media3.extractor.SniffFailure
import androidx.media3.extractor.TrackOutput
import androidx.media3.extractor.mkv.MatroskaExtractor
import androidx.media3.extractor.text.SubtitleParser

/**
 * Matroska videos without a usable index ("cues") can be sought in too. Media3 says such a video can't be: every
 * seek in it, whether to skip an intro, 10 seconds on or to where it was left, starts it over from the beginning.
 *
 * The pieces ("clusters") such a file is made of each say their own time, so the right one is found by looking:
 * a guess from the size of the file, and from what's found there a better one, a few times at most.
 */
class UnindexedMatroskaFactory(private val inner: ExtractorsFactory) : ExtractorsFactory {

    override fun createExtractors(): Array<Extractor> = wrap(inner.createExtractors())

    override fun createExtractors(uri: Uri, responseHeaders: Map<String, List<String>>): Array<Extractor> =
        wrap(inner.createExtractors(uri, responseHeaders))

    @Deprecated("Deprecated in Java")
    @Suppress("DEPRECATION")
    override fun experimentalSetTextTrackTranscodingEnabled(textTrackTranscodingEnabled: Boolean): ExtractorsFactory {
        inner.experimentalSetTextTrackTranscodingEnabled(textTrackTranscodingEnabled)
        return this
    }

    override fun setSubtitleParserFactory(subtitleParserFactory: SubtitleParser.Factory): ExtractorsFactory {
        inner.setSubtitleParserFactory(subtitleParserFactory)
        return this
    }

    override fun setParseHagcMetadata(parseHagcMetadata: Boolean): ExtractorsFactory {
        inner.setParseHagcMetadata(parseHagcMetadata)
        return this
    }

    private fun wrap(all: Array<Extractor>): Array<Extractor> =
        Array(all.size) { i -> if (all[i].underlyingImplementation is MatroskaExtractor) UnindexedMatroska(all[i]) else all[i] }
}

internal class UnindexedMatroska(private val inner: Extractor) : Extractor {

    private var input: ExtractorInput? = null
    private var headRead = false
    /** How long a unit of the clusters' times is. */
    private var unitNs = 1_000_000L
    /** Where the first cluster is, or a few bytes before it; 0 until it's known. */
    private var first = 0L
    private var estimate: Estimate? = null
    private var search: Search? = null
    private val buffer = ByteArray(64 * 1024)

    override fun sniff(input: ExtractorInput) = inner.sniff(input)

    override fun getSniffFailureDetails(): List<SniffFailure> = inner.sniffFailureDetails

    override fun getUnderlyingImplementation(): Extractor = inner.underlyingImplementation

    override fun release() = inner.release()

    override fun init(output: ExtractorOutput) = inner.init(object : ExtractorOutput {
        override fun track(id: Int, type: Int): TrackOutput = output.track(id, type)
        override fun endTracks() = output.endTracks()
        override fun seekMap(seekMap: SeekMap) = output.seekMap(usable(seekMap))
    })

    /** The file's own index, or when it has none, one that estimates. */
    private fun usable(own: SeekMap): SeekMap {
        val input = input ?: return own
        val length = input.length
        val duration = own.durationUs
        if (own.isSeekable || length <= 0 || duration == C.TIME_UNSET || duration <= 0) {
            estimate = null
            return own
        }
        // (it's told so at the first cluster, just after its header, or at the end, after an index of no use)
        if (first == 0L && input.position < length / 2) first = maxOf(0L, input.position - CLUSTER_HEADER)
        return Estimate(duration, first, length).also { estimate = it }
    }

    override fun seek(position: Long, timeUs: Long) {
        inner.seek(position, timeUs)
        val estimate = estimate
        // (from the very beginning there's nothing to look for)
        search = if (estimate != null && position > 0) Search(estimate, timeUs) else null
    }

    override fun read(input: ExtractorInput, seekPosition: PositionHolder): Int {
        this.input = input
        if (!headRead) {
            headRead = true
            if (input.position == 0L) readHead(input)
        }
        search?.let { search ->
            if (!search.look(input, seekPosition)) return Extractor.RESULT_SEEK
            this.search = null
        }
        val result = inner.read(input, seekPosition)
        // (off to read the index at the end: from here, the first cluster)
        if (result == Extractor.RESULT_SEEK && estimate == null && first == 0L) first = maxOf(0L, input.position - CLUSTER_HEADER)
        return result
    }

    private fun readHead(input: ExtractorInput) {
        val n = peek(input, HEAD)
        for (i in 0 until n - 12) {
            // TimecodeScale
            if (buffer[i] != 0x2A.toByte() || buffer[i + 1] != 0xD7.toByte() || buffer[i + 2] != 0xB1.toByte()) continue
            val size = (buffer[i + 3].toInt() and 0xFF) - 0x80
            if (size !in 1..8) continue
            val scale = number(i + 4, size)
            if (scale in 1..1_000_000_000L) unitNs = scale
            break
        }
        input.resetPeekPosition()
    }

    private fun peek(input: ExtractorInput, most: Int): Int {
        input.resetPeekPosition()
        var n = 0
        while (n < most) {
            val read = input.peek(buffer, n, most - n)
            if (read == C.RESULT_END_OF_INPUT) break
            n += read
        }
        input.resetPeekPosition()
        return n
    }

    private fun number(at: Int, size: Int): Long {
        var value = 0L
        for (i in 0 until size) value = value shl 8 or (buffer[at + i].toLong() and 0xFF)
        return value
    }

    /** Goes on to the next cluster that starts before [until]; its time, or -1 if there's none. */
    private fun nextCluster(input: ExtractorInput, until: Long): Long {
        while (input.position < until) {
            val n = peek(input, buffer.size)
            if (n < CLUSTER_START) return -1
            for (i in 0..n - CLUSTER_START) {
                val time = clusterTime(i)
                if (time < 0) continue
                if (input.position + i >= until) return -1
                input.skipFully(i)
                return time
            }
            input.skipFully(n - CLUSTER_START + 1)
        }
        return -1
    }

    /** The time of the cluster that starts at [at] in the buffer, in microseconds; -1 if none does. */
    private fun clusterTime(at: Int): Long {
        if (buffer[at] != 0x1F.toByte() || buffer[at + 1] != 0x43.toByte() || buffer[at + 2] != 0xB6.toByte() || buffer[at + 3] != 0x75.toByte()) return -1
        val size = buffer[at + 4].toInt() and 0xFF
        if (size == 0) return -1
        var p = at + 4 + Integer.numberOfLeadingZeros(size) - 24 + 1
        // (a checksum may come first)
        if (buffer[p] == 0xBF.toByte() && buffer[p + 1] == 0x84.toByte()) p += 6
        if (buffer[p] != 0xE7.toByte()) return -1
        val length = (buffer[p + 1].toInt() and 0xFF) - 0x80
        if (length !in 1..8) return -1
        val units = number(p + 2, length)
        return if (units < 0) -1 else (units * (unitNs / 1000.0)).toLong()
    }

    /** Where in the file a time should be, going by its size. */
    internal class Estimate(private val duration: Long, val first: Long, val length: Long) : SeekMap {
        override fun isSeekable() = true

        override fun getDurationUs() = duration

        override fun getSeekPoints(timeUs: Long): SeekMap.SeekPoints {
            val aim = aim(timeUs)
            val position = if (aim <= NEAR) first else first + ((length - first) * ((aim - NEAR / 2) / duration.toDouble())).toLong()
            return SeekMap.SeekPoints(SeekPoint(timeUs, position.coerceIn(first, length)))
        }
    }

    /**
     * The search for the cluster to play [timeUs] from, by false position (the Illinois method): a straight line
     * between the last cluster known to be before the time and the first known to be after it says where to look
     * next, and an end that stays put twice counts for less. One to three looks in most videos.
     */
    private inner class Search(estimate: Estimate, timeUs: Long) {
        private val aim = aim(timeUs)
        private val goal = aim - NEAR / 2
        private var before = estimate.first
        private var after = estimate.length
        /** Nothing starts between here and [after]. */
        private var end = estimate.length
        /** How far off the two are, in time. */
        private var short = -goal.toDouble()
        private var over = (estimate.durationUs - goal).toDouble().coerceAtLeast(1.0)
        private var side = 0
        private var tries = 0
        private var settled = false

        /** True when [input] is where to play from; otherwise [go] says where to look next. */
        fun look(input: ExtractorInput, go: PositionHolder): Boolean {
            while (true) {
                val from = input.position
                val time = nextCluster(input, if (settled) Long.MAX_VALUE else end)
                if (settled) return true
                if (time in 0..aim) {
                    // Near enough before it, with room for a whole picture (a key frame) in between
                    if (aim - time <= NEAR || tries >= TRIES) return true
                    before = input.position
                    short = (time - goal).toDouble()
                    if (side < 0) over /= 2
                    side = -1
                } else {
                    after = if (time >= 0) input.position else from
                    if (time >= 0) over = (time - goal).toDouble()
                    end = from
                    if (side > 0) short /= 2
                    side = 1
                }
                tries++
                settled = end - before <= SMALL || tries > TRIES
                val next = if (settled) before
                else (before + ((after - before) * (-short / (over - short))).toLong()).coerceIn(before + 1, end - 1)
                val ahead = next - input.position
                if (ahead !in 0..SKIP) {
                    go.position = next
                    return false
                }
                input.skipFully(ahead.toInt())
            }
        }
    }

    companion object {
        private const val HEAD = 48 * 1024
        /** The most a cluster's own header takes; and that with its checksum and time. */
        private const val CLUSTER_HEADER = 12
        private const val CLUSTER_START = 30
        /** Playing may start this much before the time asked for (what's before it isn't shown). */
        private const val NEAR = 12_000_000L
        private const val KEY_FRAME = 2_500_000L
        private const val TRIES = 10
        private const val SMALL = 32 * 1024L
        private const val SKIP = 1024 * 1024L

        private fun aim(timeUs: Long) = maxOf(0L, timeUs - KEY_FRAME)

    }
}
