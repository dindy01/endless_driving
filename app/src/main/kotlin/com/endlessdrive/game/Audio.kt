package com.endlessdrive.game

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.util.Log
import com.endlessdrive.engine.Synth

/**
 * Plays the engine's [Synth] through one streaming AudioTrack on its own thread. No audio assets, no SoundPool.
 * If anything about audio fails, it turns itself off and the game carries on silently.
 */
class Audio {
    val synth = Synth()
    @Volatile private var running = false
    private var thread: Thread? = null

    /** Starts the mixer (activity resumed). Safe to call repeatedly. */
    fun start() {
        if (running || !threadEnabled) return
        running = true
        thread = Thread({ mixLoop() }, "audio-mixer").apply { isDaemon = true; priority = Thread.MAX_PRIORITY; start() }
    }

    /** Stops the mixer and releases the track (activity paused). */
    fun stop() {
        running = false
        thread?.let { runCatching { it.join(400) } }
        thread = null
        synth.silence()
    }

    private fun mixLoop() {
        var track: AudioTrack? = null
        try {
            val min = AudioTrack.getMinBufferSize(Synth.RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
            if (min <= 0) return
            track = AudioTrack(
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build(),
                AudioFormat.Builder().setSampleRate(Synth.RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build(),
                maxOf(min, BLOCK * 4 * 3), AudioTrack.MODE_STREAM, AudioManager.AUDIO_SESSION_ID_GENERATE,
            )
            if (track.state != AudioTrack.STATE_INITIALIZED) return
            track.play()
            val out = ShortArray(BLOCK * 2)
            while (running) {
                synth.render(out, BLOCK)
                if (track.write(out, 0, out.size) < 0) break
            }
        } catch (e: Throwable) {
            Log.w("Audio", "audio disabled", e)
        } finally {
            running = false
            runCatching { track?.pause(); track?.flush() }
            runCatching { track?.release() }
        }
    }

    companion object {
        private const val BLOCK = 512

        /** Tests switch the mixer thread off (there is no audio device to block on). */
        @JvmStatic var threadEnabled = true
    }
}
