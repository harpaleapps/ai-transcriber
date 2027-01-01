package com.aitranscriber.app.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn

/** The microphone as 0.1 s blocks of 16 kHz mono samples, until [running] says stop. Needs RECORD_AUDIO. */
@SuppressLint("MissingPermission")
fun microphone(running: () -> Boolean): Flow<FloatArray> = flow {
    val block = SAMPLE_RATE / 10
    val format = AudioFormat.ENCODING_PCM_FLOAT
    val minimum = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, format)
    val recorder = AudioRecord(
        MediaRecorder.AudioSource.VOICE_RECOGNITION, SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, format,
        maxOf(minimum, SAMPLE_RATE * Float.SIZE_BYTES), // one second, to ride out a busy moment
    )
    try {
        if (recorder.state != AudioRecord.STATE_INITIALIZED) throw IOException("The microphone is not available")
        recorder.startRecording()
        if (recorder.recordingState != AudioRecord.RECORDSTATE_RECORDING) throw IOException("The microphone is in use by another app")
        while (running()) {
            val samples = FloatArray(block)
            val n = recorder.read(samples, 0, block, AudioRecord.READ_BLOCKING)
            if (n < 0) throw IOException("The microphone stopped working")
            emit(if (n == block) samples else samples.copyOf(n))
        }
    } finally {
        recorder.release()
    }
}.flowOn(Dispatchers.IO)
