package com.cleo.cleos.ai

import android.os.SystemClock
import java.io.File
import java.io.RandomAccessFile
import kotlin.concurrent.thread
import kotlin.math.max
import kotlin.math.min

/**
 * The sound of a call, written while it is on: the person from the microphone and the TA from
 * the player, mixed into one 16 kHz mono WAV in the order they were heard.
 *
 * The microphone is only listened to on the person's turn (CallMic drops frames while the TA
 * talks, or the TA would hear itself), so the two never double: what the microphone does not
 * give is silence, and the TA's own samples are laid on that same timeline as they play.
 *
 * Everything is written through one thread so no two writes can interleave, and the header is
 * filled at the end: a call cut off by the process dying leaves a file with a zero-length
 * header, which the library screen reads as broken and drops.
 */
internal class CallRecording(
    dir: File,
    val companionId: Long,
    val conversationId: Long,
    val callId: Long,
    val name: String,
    /** Wall-clock start of what is kept: the moment the TA picked up. */
    val startedAt: Long,
) {
    private val rate = Voice.RATE
    val file = File(dir, "call_${startedAt}_${System.nanoTime() % 1_000_000}.wav")

    private val lock = Any()
    private val out = RandomAccessFile(file, "rw").apply {
        setLength(0)
        write(ByteArray(HEADER))
    }
    private val began = SystemClock.elapsedRealtime()

    /** How many samples are already in the file: where the mix is. */
    private var written = 0L

    /** Microphone frames waiting to be written, oldest first; only the head may be half used. */
    private val micQueue = ArrayDeque<ShortArray>()
    private var micAt = 0
    private var micSamples = 0

    /** The TA's sound, by where in the file it belongs. Starts only go up. */
    private val segments = ArrayDeque<Segment>()

    private var running = true
    private var closed = false

    @Volatile
    var failed = false
        private set

    private val worker = thread(start = false, isDaemon = true, name = "call-recording") { loop() }

    init {
        runCatching { worker.start() }.onFailure { failed = true; running = false }
    }

    /** One frame from the microphone, as it was heard. */
    fun mic(frame: ShortArray, n: Int) {
        if (n <= 0 || closed) return
        val copy = frame.copyOf(n)
        synchronized(lock) {
            if (closed) return
            micQueue.addLast(copy)
            micSamples += n
            // A mixer that fell far behind (a slow disk, a stalled thread) drops the oldest
            // rather than growing without bound: a call is not worth an OOM.
            while (micSamples > MAX_QUEUED && micQueue.isNotEmpty()) {
                micSamples -= micQueue.removeFirst().size
                micAt = 0
            }
        }
    }

    /** What the TA is about to play ([samples] at [sampleRate]), laid on the timeline as it starts. */
    fun sound(samples: FloatArray, sampleRate: Int) {
        if (samples.isEmpty() || closed) return
        val at16 = resample(samples, sampleRate)
        if (at16.isEmpty()) return
        val at = position()
        synchronized(lock) {
            if (closed) return
            segments.addLast(Segment(at, at16))
        }
    }

    /** The TA was cut off: what it had not played yet is not heard, so it is not kept. */
    fun cut() {
        synchronized(lock) {
            if (closed) return
            val now = written
            val kept = ArrayList<Segment>(segments.size)
            for (segment in segments) {
                val end = segment.start + segment.samples.size
                when {
                    // Already in the file: heard.
                    end <= now -> kept += segment
                    // Not begun: never heard.
                    segment.start >= now -> Unit
                    // Begun: what played is kept, the rest goes.
                    else -> kept += Segment(segment.start, segment.samples.copyOf((now - segment.start).toInt()))
                }
            }
            if (kept.size != segments.size) {
                segments.clear()
                kept.forEach { segments.addLast(it) }
            }
        }
    }

    /** Closes the file and says how long it is, in milliseconds; 0 when nothing was kept. */
    fun finish(): Long {
        synchronized(lock) { running = false }
        runCatching { worker.join(1500) }
        synchronized(lock) {
            if (closed) return written * 1000 / rate
            closed = true
            val bytes = (written * 2).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            return try {
                out.seek(0)
                out.write(Voice.wavHeader(bytes))
                out.setLength(HEADER + bytes.toLong())
                out.close()
                written * 1000 / rate
            } catch (_: Exception) {
                failed = true
                runCatching { out.close() }
                0
            }
        }
    }

    fun delete() {
        runCatching { out.close() }
        runCatching { file.delete() }
    }

    private fun loop() {
        try {
            while (true) {
                val pending = synchronized(lock) {
                    if (!running) return
                    if (written >= MAX_SAMPLES) { running = false; return }
                    position() - written
                }
                if (pending < rate / 100) {
                    Thread.sleep(5)
                    continue
                }
                writeBlock(min(pending, MAX_BLOCK.toLong()).toInt())
            }
        } catch (_: Exception) {
            // A recording is a convenience: failing to write it must never take the call down.
            failed = true
            synchronized(lock) { running = false }
        }
    }

    /** [n] samples of the mix, starting where the file ends. */
    private fun writeBlock(n: Int) {
        val block = ShortArray(n)
        synchronized(lock) {
            if (closed) return
            var at = 0
            while (at < n && micQueue.isNotEmpty()) {
                val frame = micQueue.first()
                val take = min(frame.size - micAt, n - at)
                System.arraycopy(frame, micAt, block, at, take)
                at += take
                micAt += take
                micSamples -= take
                if (micAt >= frame.size) {
                    micQueue.removeFirst()
                    micAt = 0
                }
            }
            val from = written
            val to = written + n
            for (segment in segments) {
                val start = segment.start
                val end = start + segment.samples.size
                if (end <= from) continue
                if (start >= to) break
                var i = max(start, from)
                while (i < end && i < to) {
                    val mixed = block[(i - from).toInt()] + segment.samples[(i - start).toInt()]
                    block[(i - from).toInt()] = mixed.coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                    i++
                }
            }
            while (segments.isNotEmpty() && segments.first().start + segments.first().samples.size <= to) segments.removeFirst()
            written = to
            val bytes = ByteArray(n * 2)
            for (i in 0 until n) {
                val v = block[i].toInt()
                bytes[i * 2] = (v and 0xFF).toByte()
                bytes[i * 2 + 1] = (v shr 8 and 0xFF).toByte()
            }
            out.write(bytes)
        }
    }

    private fun position(): Long = (SystemClock.elapsedRealtime() - began) * rate / 1000

    /** [samples] (mono, -1..1, at [sampleRate]) as 16 kHz samples, by straight-line interpolation. */
    private fun resample(samples: FloatArray, sampleRate: Int): ShortArray {
        fun q(v: Float) = (v.coerceIn(-1f, 1f) * Short.MAX_VALUE).toInt().toShort()
        if (sampleRate <= 0) return ShortArray(0)
        if (sampleRate == rate) return ShortArray(samples.size) { q(samples[it]) }
        val n = (samples.size.toLong() * rate / sampleRate).toInt().coerceAtLeast(0)
        if (n == 0) return ShortArray(0)
        val out = ShortArray(n)
        for (i in 0 until n) {
            val x = i.toDouble() * sampleRate / rate
            val j = x.toInt().coerceIn(0, samples.size - 1)
            val k = min(j + 1, samples.size - 1)
            val t = (x - j).toFloat()
            out[i] = q(samples[j] * (1 - t) + samples[k] * t)
        }
        return out
    }

    private class Segment(val start: Long, val samples: ShortArray)

    private companion object {
        const val HEADER = 44

        /** Half a second at a time, at most, when the mixer has fallen behind. */
        const val MAX_BLOCK = 8000

        /** Two seconds of microphone waiting to be written. */
        const val MAX_QUEUED = 32_000

        /** Two hours: past this the file is closed rather than filling the phone. */
        const val MAX_SAMPLES = 2L * 60 * 60 * 16_000
    }
}
