package com.khumam.gbaduo.emu

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Streams interleaved stereo PCM16 from the core to the speaker. Call [pump] once per frame.
 *
 * Built for low latency:
 * - the core resamples straight to the device's own output rate, and the track asks for
 *   Android's low-latency path, so the system mixer adds no resampler or deep buffer;
 * - writes never block, and the track only ever holds about [targetFrames] of sound
 *   (a few video frames' worth, instead of several times Android's minimum buffer);
 * - the output rate is nudged by at most [MAX_RATE_SKEW] (inaudible) so the emulator's own
 *   frame clock and the speaker's clock can't drift apart and let the queue grow;
 * - if the device underruns anyway (crackle), the queue target grows a little, up to a cap.
 */
class AudioOut {
    private val sampleRate = AudioTrack.getNativeOutputSampleRate(AudioManager.STREAM_MUSIC)
        .takeIf { it in 8000..192000 } ?: 48000

    /** Samples in one GBA video frame at [sampleRate]. */
    private val framesPerVideoFrame = (sampleRate / 59.7275).toInt()

    private val minBufferFrames = AudioTrack.getMinBufferSize(
        sampleRate, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT,
    ) / 4

    private val track = AudioTrack.Builder()
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build(),
        )
        .setAudioFormat(
            AudioFormat.Builder()
                .setSampleRate(sampleRate)
                .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .build(),
        )
        .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
        // Capacity only; what is actually queued is kept near targetFrames below.
        .setBufferSizeInBytes(max(minBufferFrames, framesPerVideoFrame * MAX_QUEUE_VIDEO_FRAMES) * 4)
        .setTransferMode(AudioTrack.MODE_STREAM)
        .build()

    /** How much sound to keep queued: enough to ride out a slow frame, no more. */
    private var targetFrames = initialTarget()

    private var written = 0L
    private var lastUnderruns = 0
    private var framesSinceUnderrunCheck = 0
    private var rate = sampleRate.toDouble()
    private var lastPumpNanos = 0L
    private var graceFrames = 0

    private val scratch = ShortArray(8192)
    private val silence = ShortArray(8192)

    private fun initialTarget(): Int {
        // Burst = how much the mixer pulls at once; we need a couple of them queued.
        val burst = framesPerVideoFrame / 4
        return max(framesPerVideoFrame * 2 + framesPerVideoFrame / 2, burst * 4)
            .coerceAtMost(framesPerVideoFrame * MAX_TARGET_VIDEO_FRAMES)
    }

    fun start() {
        NativeCore.setAudioRate(sampleRate.toDouble())
        rate = sampleRate.toDouble()
        applyBufferLimit()
        written = track.playbackHeadPosition.toLong() and 0xFFFFFFFFL
        lastUnderruns = track.underrunCount
        track.play()
    }

    fun stop() {
        track.pause()
        track.flush()
        track.stop()
    }

    fun release() = track.release()

    /** Lets the track hold a little more than the target, so a write never blocks or overfills. */
    private fun applyBufferLimit() {
        track.bufferSizeInFrames = targetFrames + framesPerVideoFrame
    }

    /** Frames written but not yet played. */
    private fun queued(): Int {
        val played = track.playbackHeadPosition.toLong() and 0xFFFFFFFFL
        // The head position is a wrapping 32-bit count; compare modulo 2^32.
        val diff = (written - played) and 0xFFFFFFFFL
        return if (diff > Int.MAX_VALUE) 0 else diff.toInt()
    }

    /** Drains available audio from the core; writes it unless [mute] (still drained, to avoid buffer buildup). */
    fun pump(mute: Boolean) {
        if (mute) {
            while (NativeCore.audio(scratch) * 2 >= scratch.size) Unit
            lastPumpNanos = 0L
            return
        }
        val frames = NativeCore.audio(scratch)
        if (frames <= 0) return

        // Coming back from a pause or fast-forward: the track ran dry on purpose, so
        // those underruns say nothing about the device needing a longer queue.
        val now = System.nanoTime()
        if (now - lastPumpNanos > RESUME_GAP_NANOS) graceFrames = GRACE_FRAMES
        lastPumpNanos = now
        adaptToUnderruns()

        var queued = queued()
        // Ran dry (start, a stall, or after pause/fast-forward): pad with silence up to the
        // target once, instead of crackling for many frames while it refills.
        if (queued < framesPerVideoFrame / 2) {
            val pad = min(targetFrames - frames, silence.size / 2)
            if (pad > 0) {
                written += track.write(silence, 0, pad * 2, AudioTrack.WRITE_NON_BLOCKING) / 2
                queued += pad
            }
        }

        // Whatever doesn't fit is dropped: that is what keeps the delay from building up.
        val accepted = track.write(scratch, 0, frames * 2, AudioTrack.WRITE_NON_BLOCKING)
        if (accepted > 0) written += accepted / 2

        steerRate(queued())
    }

    /** Nudges the output rate so the queue settles at the target (more queued -> slightly fewer samples). */
    private fun steerRate(queued: Int) {
        val error = ((queued - targetFrames).toDouble() / targetFrames).coerceIn(-1.0, 1.0)
        val wanted = sampleRate * (1.0 - MAX_RATE_SKEW * error)
        if (abs(wanted - rate) >= 0.5) {
            rate = wanted
            NativeCore.setAudioRate(rate)
        }
    }

    /** Every second: if the device underran (it crackled), keep a little more sound queued. */
    private fun adaptToUnderruns() {
        if (graceFrames > 0) {
            graceFrames--
            lastUnderruns = track.underrunCount
            return
        }
        if (++framesSinceUnderrunCheck < 60) return
        framesSinceUnderrunCheck = 0
        val underruns = track.underrunCount
        if (underruns > lastUnderruns) {
            lastUnderruns = underruns
            val cap = framesPerVideoFrame * MAX_TARGET_VIDEO_FRAMES
            if (targetFrames < cap) {
                targetFrames = min(cap, targetFrames + framesPerVideoFrame / 2)
                applyBufferLimit()
            }
        }
    }

    private companion object {
        /** At most 0.5% pitch/speed change: below what ears notice. */
        const val MAX_RATE_SKEW = 0.005

        /** The queue target never grows past this many video frames (~100 ms). */
        const val MAX_TARGET_VIDEO_FRAMES = 6

        /** Track capacity, in video frames. */
        const val MAX_QUEUE_VIDEO_FRAMES = 10

        /** A gap this long between frames is a pause, not a slow device. */
        const val RESUME_GAP_NANOS = 250_000_000L

        /** Underruns this soon after starting or resuming are the refill, not the device. */
        const val GRACE_FRAMES = 30
    }
}
