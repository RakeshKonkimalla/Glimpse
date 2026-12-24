package com.glimpse.app.voice

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** One tap, one bounded clip. Never writes the microphone input to disk. */
object QuestionRecorder {
    private const val RATE = 16000

    @SuppressLint("MissingPermission") // Caller checks RECORD_AUDIO before opening the microphone.
    suspend fun listen(): ByteArray? = withContext(Dispatchers.IO) {
        val chunk = ShortArray(RATE / 20) // 50 ms
        val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        require(min > 0) { "Microphone format unavailable" }
        val recorder = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT, maxOf(min, chunk.size * 4))
        val pcm = ByteArrayOutputStream()
        var samples = 0
        var lastVoice = -1
        try {
            recorder.startRecording()
            check(recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING)
            while (samples < RATE * 12) {
                currentCoroutineContext().ensureActive()
                val n = recorder.read(chunk, 0, chunk.size)
                check(n > 0) { "Microphone read failed" }
                val block = ByteBuffer.allocate(2*n).order(ByteOrder.LITTLE_ENDIAN)
                var energy = 0.0
                for (i in 0 until n) { val v=chunk[i]; block.putShort(v); energy += v.toDouble()*v }
                pcm.write(block.array()); samples += n
                if (energy / n > 160.0 * 160) lastVoice = samples
                if (lastVoice < 0 && samples >= RATE*4 || lastVoice >= 0 && samples-lastVoice >= RATE*3/2) break
            }
        } finally { runCatching { recorder.stop() }; recorder.release() }
        if (lastVoice < 0) return@withContext null
        val data = pcm.toByteArray()
        ByteBuffer.allocate(44+data.size).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()); putInt(36+data.size); put("WAVEfmt ".toByteArray()); putInt(16)
            putShort(1); putShort(1); putInt(RATE); putInt(2*RATE); putShort(2); putShort(16)
            put("data".toByteArray()); putInt(data.size); put(data)
        }.array()
    }
}
