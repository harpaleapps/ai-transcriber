package com.aitranscriber.app

import com.aitranscriber.app.audio.Resampler
import com.aitranscriber.app.audio.SAMPLE_RATE
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ResamplerTest {
    private fun tone(rate: Int, hz: Double, seconds: Double = 1.0) =
        FloatArray((rate * seconds).toInt()) { sin(2 * PI * hz * it / rate).toFloat() }

    private fun convert(rate: Int, input: FloatArray, block: Int = input.size): FloatArray {
        val resampler = Resampler(rate)
        var out = FloatArray(0)
        for (from in input.indices step block) out += resampler.process(input.copyOfRange(from, minOf(from + block, input.size)))
        return out + resampler.flush()
    }

    private val rates = listOf(8_000, 11_025, 16_000, 22_050, 32_000, 44_100, 48_000, 96_000)

    @Test
    fun keepsLengthAndSpeechFrequencies() {
        for (rate in rates) {
            val out = convert(rate, tone(rate, 1_000.0))
            assertEquals("length at $rate", SAMPLE_RATE, out.size)
            val expected = tone(SAMPLE_RATE, 1_000.0)
            // the edges fade in and out of silence
            val worst = (500 until out.size - 500).maxOf { abs(out[it] - expected[it]) }
            assertTrue("error $worst at $rate", worst < 0.01)
        }
    }

    @Test
    fun removesWhatWouldFoldBack() {
        val out = convert(48_000, tone(48_000, 11_000.0))
        val rms = sqrt(out.drop(500).dropLast(500).map { it * it }.average())
        assertTrue("rms $rms", rms < 0.002)
    }

    @Test
    fun blockSizeMakesNoDifference() {
        for (rate in rates) {
            val input = tone(rate, 440.0, 0.3)
            val whole = convert(rate, input)
            for (block in listOf(1, 7, 1024)) assertArrayEquals("$rate by $block", whole, convert(rate, input, block), 0f)
        }
    }
}
