package com.xeq.app.audio

import com.xeq.app.model.UI_BAND_COUNT
import com.xeq.app.model.UI_BAND_FREQS
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.min

/**
 * Maps the 10 user control points onto whatever band count the device effect
 * implementation actually allocates (the AIDL HAL caps DynamicsProcessing at 32 bands).
 * Interpolation is done in log-frequency so the perceived curve is preserved.
 */
object BandMapper {

    /** Gain in dB the user asked for at a given frequency. */
    fun gainAt(freqHz: Float, gainsDb: List<Float>): Float {
        if (gainsDb.isEmpty()) return 0f
        val n = min(gainsDb.size, UI_BAND_COUNT)
        if (n == 1) return gainsDb[0]
        if (freqHz <= UI_BAND_FREQS[0]) return gainsDb[0]
        if (freqHz >= UI_BAND_FREQS[n - 1]) return gainsDb[n - 1]
        for (i in 0 until n - 1) {
            val f0 = UI_BAND_FREQS[i].toFloat()
            val f1 = UI_BAND_FREQS[i + 1].toFloat()
            if (freqHz <= f1) {
                val t = (ln(freqHz / f0) / ln(f1 / f0)).toFloat()
                return gainsDb[i] + (gainsDb[i + 1] - gainsDb[i]) * t
            }
        }
        return gainsDb[n - 1]
    }

    /** Low shelf for bass boost: full gain below bassHz, tapering to 0 at 4x bassHz. */
    fun bassShelf(freqHz: Float, bassHz: Int, bassDb: Float): Float {
        if (bassDb == 0f) return 0f
        val fc = bassHz.coerceIn(20, 1000).toFloat()
        if (freqHz <= fc) return bassDb
        val t = (ln(freqHz / fc) / ln(4f)).toFloat()
        return bassDb * (1f - t).coerceIn(0f, 1f)
    }

    /**
     * Loudness contour in dB, at full amount (100 %). Anchored on the Fletcher-Munson targets:
     * +8 dB at 100 Hz, +6 dB at 10 kHz, 0 dB in the midrange. The values between the anchors are
     * interpolated in log-frequency with a cosine easing, so the curve is smooth and flat at the
     * anchor points instead of having corners.
     */
    private val LOUD_ANCHORS = listOf(
        20f to 7.0f,
        100f to 8.0f,
        300f to 3.0f,
        1000f to 0.0f,
        3000f to 2.0f,
        10000f to 6.0f,
        16000f to 6.0f,
        20000f to 5.0f,
    )

    fun loudnessContour(freqHz: Float, amount: Float): Float {
        if (amount <= 0f) return 0f
        val f = freqHz.coerceIn(20f, 20000f)

        var lo = LOUD_ANCHORS.first()
        var hi = LOUD_ANCHORS.last()
        for (i in 0 until LOUD_ANCHORS.size - 1) {
            if (f <= LOUD_ANCHORS[i + 1].first) {
                lo = LOUD_ANCHORS[i]
                hi = LOUD_ANCHORS[i + 1]
                break
            }
        }
        if (lo.first == hi.first) return lo.second * amount

        val t = (ln(f / lo.first) / ln(hi.first / lo.first)).toFloat()
        val eased = (1f - cos(Math.PI.toDouble() * t).toFloat()) / 2f
        return (lo.second + (hi.second - lo.second) * eased) * amount
    }

    /**
     * Per-channel balance offset in dB (-6..+6). Channel 0 is left, channel 1 is right, so a
     * positive value means more on the right, which is the convention every player uses.
     */
    fun balanceDb(channel: Int, balance: Float, channelCount: Int): Float {
        if (channelCount < 2) return 0f
        val b = balance.coerceIn(-1f, 1f)
        return if (channel == 0) -b * 6f else b * 6f
    }
}
