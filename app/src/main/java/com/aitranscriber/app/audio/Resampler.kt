package com.aitranscriber.app.audio

import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** What the recognizer hears: 16 kHz mono. */
const val SAMPLE_RATE = 16_000

/** Streaming conversion of mono audio to [SAMPLE_RATE], low-pass filtered so higher pitches do not fold back. */
class Resampler(inputRate: Int) {
    private val up: Int
    private val down: Int
    private val half: Int
    private val filters: Array<FloatArray>

    private var buffer: FloatArray // input from sample `base` on; starts with silence before the first sample
    private var base: Long
    private var produced = 0L

    init {
        require(inputRate > 0) { "Invalid sample rate $inputRate" }
        val divisor = gcd(inputRate, SAMPLE_RATE)
        up = SAMPLE_RATE / divisor
        down = inputRate / divisor
        val cutoff = min(1.0, up.toDouble() / down) * 0.94
        half = ceil(ZERO_CROSSINGS / cutoff).toInt()
        // one filter per position an output sample can have between two input samples
        filters = Array(if (up == down) 0 else up) { phase ->
            val raw = DoubleArray(2 * half) { k ->
                val x = k - half + 1 - phase.toDouble() / up
                val window = 0.5 + 0.5 * cos(PI * x / half)
                val t = PI * x * cutoff
                window * if (t == 0.0) 1.0 else sin(t) / t
            }
            val sum = raw.sum()
            FloatArray(raw.size) { (raw[it] / sum).toFloat() }
        }
        buffer = FloatArray(half - 1)
        base = -(half - 1).toLong()
    }

    fun process(input: FloatArray): FloatArray = if (up == down) input else convert(input)

    /** The last samples, held back until now because they needed the audio after them. */
    fun flush(): FloatArray = if (up == down) FloatArray(0) else convert(FloatArray(half))

    private fun convert(input: FloatArray): FloatArray {
        buffer += input
        val end = base + buffer.size
        // output n sits at input position n * down / up and needs `half` samples past it
        val last = maxOf(produced, ((end - half) * up + down - 1).floorDiv(down.toLong()))
        val out = FloatArray((last - produced).toInt())
        for (i in out.indices) {
            val position = (produced + i) * down
            val first = (position / up - half + 1 - base).toInt()
            val filter = filters[(position % up).toInt()]
            out[i] = dot(buffer, first, filter)
        }
        produced = last
        val keepFrom = (produced * down / up - half + 1 - base).toInt().coerceIn(0, buffer.size)
        buffer = buffer.copyOfRange(keepFrom, buffer.size)
        base += keepFrom
        return out
    }

    private fun dot(samples: FloatArray, from: Int, filter: FloatArray): Float {
        // four sums side by side, which the processor can work on at the same time
        var a = 0f
        var b = 0f
        var c = 0f
        var d = 0f
        var k = 0
        val fours = filter.size and 3.inv()
        while (k < fours) {
            a += samples[from + k] * filter[k]
            b += samples[from + k + 1] * filter[k + 1]
            c += samples[from + k + 2] * filter[k + 2]
            d += samples[from + k + 3] * filter[k + 3]
            k += 4
        }
        while (k < filter.size) {
            a += samples[from + k] * filter[k]
            k++
        }
        return a + b + c + d
    }

    private companion object {
        const val ZERO_CROSSINGS = 16

        tailrec fun gcd(a: Int, b: Int): Int = if (b == 0) a else gcd(b, a % b)
    }
}
