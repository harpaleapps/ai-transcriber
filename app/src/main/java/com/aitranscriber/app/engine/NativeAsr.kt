package com.aitranscriber.app.engine

import java.nio.ByteBuffer

/**
 * The Rust library in `native/`. Handles are raw pointers: only [AsrEngine] may call this, always from its one thread,
 * and it frees each handle once. Failures arrive as [RuntimeException].
 */
internal object NativeAsr {
    init {
        System.loadLibrary("aitranscriber")
    }

    @JvmStatic external fun load(asr: ByteBuffer, vad: ByteBuffer, paragraphs: ByteBuffer): Long
    @JvmStatic external fun free(models: Long)

    @JvmStatic external fun liveNew(models: Long, lang: String, words: String): Long
    @JvmStatic external fun livePush(live: Long, pcm: FloatArray, n: Int): String
    @JvmStatic external fun liveFinish(live: Long): String
    @JvmStatic external fun liveFree(live: Long)

    @JvmStatic external fun fileNew(models: Long, lang: String, words: String): Long
    @JvmStatic external fun filePush(file: Long, pcm: FloatArray, n: Int)
    @JvmStatic external fun fileFinish(file: Long)
    @JvmStatic external fun fileNext(file: Long): String?
    @JvmStatic external fun filePosition(file: Long): Float
    @JvmStatic external fun fileFree(file: Long)
}
