package com.watchai.groknative

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Process
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

internal const val SAMPLE_RATE = 24_000
private const val FRAME_BYTES = SAMPLE_RATE * 2 / 25

internal class MicrophoneCapture(
    private val source: Int = MediaRecorder.AudioSource.MIC,
    private val onStarted: () -> Unit,
    private val onAudio: (ByteArray, Int) -> Unit,
    private val onStopped: (String?) -> Unit,
) {
    private val recording = AtomicBoolean(true)

    fun start() {
        Thread(::record, "WatchAI microphone").start()
    }

    fun stop() {
        recording.set(false)
    }

    // MainActivity checks RECORD_AUDIO before creating the capture.
    @SuppressLint("MissingPermission")
    private fun record() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
        var recorder: AudioRecord? = null
        var error: String? = null
        try {
            val minimum = AudioRecord.getMinBufferSize(
                SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
            )
            check(minimum > 0)
            val input = AudioRecord(
                source, SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT, maxOf(minimum, FRAME_BYTES * 3),
            )
            recorder = input
            check(input.state == AudioRecord.STATE_INITIALIZED)
            if (!recording.get()) return
            input.startRecording()
            check(input.recordingState == AudioRecord.RECORDSTATE_RECORDING)
            onStarted()
            val buffer = ByteArray(FRAME_BYTES)
            while (recording.get()) {
                val count = input.read(buffer, 0, buffer.size)
                check(count > 0)
                if (recording.get()) onAudio(buffer, count)
            }
        } catch (_: RuntimeException) {
            if (recording.get()) error = "Impossible de lire le microphone."
        } finally {
            recorder?.let {
                runCatching {
                    if (it.recordingState == AudioRecord.RECORDSTATE_RECORDING) it.stop()
                }
                it.release()
            }
            onStopped(error)
        }
    }
}

internal class AudioPlayback(private val onError: () -> Unit) {
    private val packets = ArrayBlockingQueue<ByteArray>(64)
    private val playing = AtomicBoolean(true)
    private val interruptTurn = AtomicBoolean(false)
    private val worker = Thread(::play, "WatchAI speaker")

    fun start() = worker.start()

    fun enqueue(pcm: ByteArray): Boolean = playing.get() && packets.offer(pcm)

    fun clear() {
        packets.clear()
        interruptTurn.set(true)
    }

    fun stop() {
        playing.set(false)
        packets.clear()
        worker.interrupt()
    }

    private fun play() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
        var track: AudioTrack? = null
        try {
            val minimum = AudioTrack.getMinBufferSize(
                SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT,
            )
            check(minimum > 0)
            val output = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build())
                .setAudioFormat(AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build())
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setBufferSizeInBytes(maxOf(minimum, FRAME_BYTES * 2))
                .build()
            track = output
            check(output.state == AudioTrack.STATE_INITIALIZED)
            output.play()
            while (playing.get()) {
                val packet = packets.poll(60, TimeUnit.MILLISECONDS)
                if (interruptTurn.getAndSet(false)) {
                    output.pause()
                    output.flush()
                    output.play()
                }
                if (packet == null) continue
                var offset = 0
                while (offset < packet.size && playing.get() && !interruptTurn.get()) {
                    val size = minOf(FRAME_BYTES, packet.size - offset)
                    val written = output.write(packet, offset, size)
                    check(written > 0)
                    offset += written
                }
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        } catch (_: RuntimeException) {
            if (playing.get()) onError()
        } finally {
            track?.release()
        }
    }
}

internal fun waveFile(pcm: ByteArray): ByteArray =
    ByteBuffer.allocate(44 + pcm.size).order(ByteOrder.LITTLE_ENDIAN)
        .put("RIFF".toByteArray(Charsets.US_ASCII))
        .putInt(36 + pcm.size)
        .put("WAVEfmt ".toByteArray(Charsets.US_ASCII))
        .putInt(16)
        .putShort(1)
        .putShort(1)
        .putInt(SAMPLE_RATE)
        .putInt(SAMPLE_RATE * 2)
        .putShort(2)
        .putShort(16)
        .put("data".toByteArray(Charsets.US_ASCII))
        .putInt(pcm.size)
        .put(pcm)
        .array()
