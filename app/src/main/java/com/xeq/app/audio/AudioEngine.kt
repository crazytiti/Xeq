package com.xeq.app.audio

import android.media.audiofx.AudioEffect
import android.media.audiofx.DynamicsProcessing
import com.xeq.app.model.MAX_BAND_DB
import com.xeq.app.model.Preset
import com.xeq.app.model.UI_BAND_COUNT
import com.xeq.app.model.UI_BAND_FREQS
import kotlin.math.abs

enum class EngineMode {
    /** Not started. */
    NONE,

    /** Effect attached to audio session 0: the global output mix, all apps. */
    GLOBAL,

    /** Effect attached to a single app session (fallback when global is refused). */
    SESSION,

    /** Device does not expose the DynamicsProcessing effect. */
    UNSUPPORTED,

    /** Effect exists but another client owns it: nothing can be written on it. */
    NO_CONTROL,
}

/**
 * Owns the DynamicsProcessing effect. No root, no recording, no audio proxy:
 * the effect is installed on the audio server itself.
 *
 * AudioFlinger gives control of an effect to the handle with the highest priority; a handle without
 * control may only read parameters. That is why setEnabled() and setConfig() answer
 * "AudioEffect: invalid parameter operation" when another app already owns the effect on session 0.
 * The engine asks for the normal priority first, then for a high priority to take control back.
 */
class AudioEngine {

    private companion object {
        const val NORMAL_PRIORITY = 0
        const val HIGH_PRIORITY = 100
    }

    private var dp: DynamicsProcessing? = null
    private var lastPreset: Preset? = null
    private var lastLimiter: Boolean = false
    private var lastAutoGain: Boolean = true
    private var desiredEnabled = true

    var mode: EngineMode = EngineMode.NONE
        private set
    var channelCount: Int = 2
        private set
    var deviceBandCount: Int = 0
        private set
    var lastError: String? = null
        private set
    var hasControl: Boolean = false
        private set
    var usedPriority: Int = NORMAL_PRIORITY
        private set

    /** Last enable state actually accepted by the effect. */
    var effectEnabled: Boolean = false
        private set

    /** Center frequencies of the bands actually allocated, for the UI graph. */
    var deviceBandFreqs: List<Float> = emptyList()

    /**
     * What the effect really has, band by band. `deviceBandFreqs` is the state read at open;
     * `effectiveFreqs` is updated after every write. The framework's getters return a local copy,
     * so a refused write is only visible through the exception `checkStatus()` throws - that is what
     * fills `rejectedBands`, and the gain is then computed on the frequency the device kept.
     */
    val effectiveFreqs = FloatArray(UI_BAND_COUNT)
    val rejectedBands = BooleanArray(UI_BAND_COUNT)

    /** True when the platform lists a DynamicsProcessing effect at all. */
    var platformExposesEffect: Boolean = false
        private set

    /** Highest gain the current preset can produce, in dB (for the anti-clipping trim). */
    var peakDb: Float = 0f
        private set

    /** Trim actually applied on the input gain, in dB (0 when nothing was needed). */
    var autoTrimDb: Float = 0f
        private set

    /** Called after control is regained, so the UI and the notification can refresh. */
    var onChanged: (() -> Unit)? = null

    val isRunning: Boolean get() = dp != null

    /**
     * Creates the effect. session 0 = global output mix.
     * Returns the mode actually obtained.
     */
    fun start(session: Int = 0, priority: Int = NORMAL_PRIORITY): EngineMode {
        stop()
        lastError = null
        platformExposesEffect = runCatching {
            AudioEffect.queryEffects().any { it.type == AudioEffect.EFFECT_TYPE_DYNAMICS_PROCESSING }
        }.getOrDefault(false)

        val cfg = DynamicsProcessing.Config.Builder(
            DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
            2,
            true, UI_BAND_COUNT,   // PreEQ: the 10 graphic bands
            true, UI_BAND_COUNT,   // MBC: loudness / bass control
            false, 0,              // PostEQ: unused
            true                   // Limiter: clipping protection
        ).build()

        for (p in intArrayOf(priority, HIGH_PRIORITY)) {
            usedPriority = p
            try {
                dp = DynamicsProcessing(p, session, cfg)
            } catch (t: Throwable) {
                lastError = "create (priority $p): ${t.message ?: t.javaClass.simpleName}"
                mode = EngineMode.UNSUPPORTED
                return mode
            }

            hasControl = runCatching { dp!!.hasControl() }.getOrDefault(false)
            if (hasControl) break
            if (p == HIGH_PRIORITY) break

            // Read-only handle: release it and ask again with a higher priority.
            runCatching { dp!!.release() }
            dp = null
        }

        val effect = dp ?: return mode
        channelCount = maxOf(1, effect.channelCount)
        deviceBandCount = maxOf(1, effect.getPreEqByChannelIndex(0).bandCount)
        readBandFrequencies()
        mode = if (session == 0) EngineMode.GLOBAL else EngineMode.SESSION

        if (!hasControl) {
            mode = EngineMode.NO_CONTROL
            lastError = "no control of the effect: another app owns it. Close the other equalizer " +
                "apps (and any OEM sound effect) then re-enable."
            return mode
        }

        effect.setControlStatusListener { _, control ->
            hasControl = control
            if (control) {
                setEnabled(desiredEnabled)
                lastPreset?.let { apply(it, lastLimiter, lastAutoGain) }
                onChanged?.invoke()
            }
        }

        setEnabled(desiredEnabled)
        lastPreset?.let { apply(it, lastLimiter, lastAutoGain) }
        return mode
    }

    fun stop() {
        val effect = dp ?: return
        try {
            effect.release()
        } catch (_: Throwable) {
        }
        dp = null
        mode = EngineMode.NONE
        hasControl = false
        deviceBandCount = 0
        deviceBandFreqs = emptyList()
        for (i in effectiveFreqs.indices) effectiveFreqs[i] = 0f
        for (i in rejectedBands.indices) rejectedBands[i] = false
        peakDb = 0f
        autoTrimDb = 0f
        effectEnabled = false
    }

    /** Re-reads the effect after a route change or a lost control. */
    fun reinit(session: Int = 0): EngineMode = start(session)

    private fun readBandFrequencies() {
        val effect = dp ?: return
        val eq = effect.getPreEqByChannelIndex(0)
        deviceBandFreqs = (0 until eq.bandCount).map { band ->
            val b = effect.getPreEqBandByChannelIndex(0, band)
            if (b.cutoffFrequency > 0f) b.cutoffFrequency else UI_BAND_FREQS[band % UI_BAND_COUNT].toFloat()
        }
        for (i in effectiveFreqs.indices) effectiveFreqs[i] = deviceBandFreqs.getOrNull(i) ?: 0f
        for (i in rejectedBands.indices) rejectedBands[i] = false
    }

    /**
     * Pushes the whole preset (EQ + pre-gain + bass + loudness + balance) to the effect.
     *
     * Three rules of this effect, learned from the framework source:
     * 1. every value is in **dB** (the framework sends the float as it is), not in millibels;
     * 2. writing on a Config object returned by a getter changes nothing: only the matching
     *    `setXxxByChannelIndex()` call sends it to the effect;
     * 3. a band with `enabled = false` is **muted**, not bypassed. Bands therefore stay enabled
     *    and are made neutral instead (gain 0, ratio 1, threshold 0).
     */
    fun apply(preset: Preset, limiterEnabled: Boolean, autoGain: Boolean = true) {
        val effect = dp ?: return
        lastPreset = preset
        lastLimiter = limiterEnabled
        lastAutoGain = autoGain
        if (!hasControl) return

        val bands = deviceBandCount

        // Peak the effect can reach with this preset, used to keep the signal under 0 dBFS.
        var peak = 0f
        for (band in 0 until bands) {
            val f = bandFrequency(band)
            val g = BandMapper.gainAt(f, preset.gainsDb) +
                BandMapper.bassShelf(f, preset.bassHz, preset.bassBoostDb) +
                BandMapper.loudnessContour(f, preset.loudness)
            if (g > peak) peak = g
        }
        peakDb = peak

        // The trim must be identical on both channels: a per-channel trim would cancel the balance.
        val balanceMax = if (channelCount >= 2) 6f * abs(preset.balance) else 0f
        val worst = preset.preGainDb + balanceMax + peak
        autoTrimDb = if (autoGain && worst > 0f) -worst else 0f

        guard("apply") {
            for (ch in 0 until channelCount) {
                // --- Pre-gain + balance, on the input gain stage ---
                val input = (preset.preGainDb + autoTrimDb +
                    BandMapper.balanceDb(ch, preset.balance, channelCount)).coerceIn(-40f, 40f)
                effect.setInputGainbyChannel(ch, input)

                // --- PreEQ: the 10 graphic bands ---
                val eq = effect.getPreEqByChannelIndex(ch)
                eq.setEnabled(true)
                effect.setPreEqByChannelIndex(ch, eq)

                for (band in 0 until bands) {
                    val cfg = effect.getPreEqBandByChannelIndex(ch, band)
                    cfg.setEnabled(true)

                    // Try to align the band on the UI frequency. The effect validates the frequency
                    // against its own range (the AOSP implementation refuses anything below 220 Hz),
                    // and a refused band config loses the gain sent with it: that is why the bass
                    // boost was doing nothing. When it refuses, we keep the device's own frequency
                    // and send the gain on that band instead.
                    var freq = cfg.getCutoffFrequency()
                    if (bands == UI_BAND_COUNT && freq != UI_BAND_FREQS[band].toFloat()) {
                        cfg.setCutoffFrequency(UI_BAND_FREQS[band].toFloat())
                        if (sendBand(effect, ch, band, cfg)) {
                            freq = UI_BAND_FREQS[band].toFloat()
                            rejectedBands[band] = false
                        } else {
                            rejectedBands[band] = true
                            cfg.setCutoffFrequency(freq)
                        }
                    }
                    effectiveFreqs[band] = freq

                    // Loudness is added here, not in the MBC stage: an EQ band gain is the exact dB
                    // the user asked for, while a compressor would fight the contour.
                    val db = (BandMapper.gainAt(freq, preset.gainsDb) +
                        BandMapper.bassShelf(freq, preset.bassHz, preset.bassBoostDb) +
                        BandMapper.loudnessContour(freq, preset.loudness))
                        .coerceIn(-MAX_BAND_DB, MAX_BAND_DB)

                    cfg.setGain(db)
                    if (!sendBand(effect, ch, band, cfg)) rejectedBands[band] = true
                }

                // --- MBC: left neutral. The loudness contour is applied on the EQ, so a compressor
                // here would reduce exactly the gain the user asked for. Bands stay enabled because a
                // disabled band is muted, not bypassed.
                val mbc = effect.getMbcByChannelIndex(ch)
                mbc.setEnabled(false)
                effect.setMbcByChannelIndex(ch, mbc)

                for (band in 0 until bands) {
                    val cfg = effect.getMbcBandByChannelIndex(ch, band)
                    if (bands == UI_BAND_COUNT) {
                        cfg.setCutoffFrequency(bandFrequency(band))
                    }
                    cfg.setEnabled(true)              // never false: a disabled band is muted
                    cfg.setThreshold(0f)              // 0 dB = no compression
                    cfg.setRatio(1f)
                    cfg.setKneeWidth(0f)
                    cfg.setAttackTime(5f)
                    cfg.setReleaseTime(50f)
                    cfg.setNoiseGateThreshold(-128f)  // gate off
                    cfg.setExpanderRatio(1f)
                    cfg.setPreGain(0f)
                    cfg.setPostGain(0f)
                    effect.setMbcBandByChannelIndex(ch, band, cfg)
                }

                // --- Limiter: safety net only, it must not act as a compressor ---
                val limiter = effect.getLimiterByChannelIndex(ch)
                limiter.setLinkGroup(0)
                limiter.setEnabled(limiterEnabled)
                if (limiterEnabled) {
                    limiter.setThreshold(-1f)     // only peaks above -1 dBFS are caught
                    limiter.setRatio(10f)
                    limiter.setAttackTime(3f)
                    limiter.setReleaseTime(60f)
                } else {
                    limiter.setThreshold(0f)
                    limiter.setRatio(1f)
                }
                limiter.setPostGain(0f)
                effect.setLimiterByChannelIndex(ch, limiter)
            }
        }
    }

    /**
     * Enables or disables the effect. A disabled effect passes the audio through unchanged and the
     * handle is kept: releasing it would hand control back to another client.
     */
    fun setEnabled(enabled: Boolean): Boolean {
        val effect = dp ?: return false
        desiredEnabled = enabled
        val status = try {
            effect.setEnabled(enabled)
        } catch (t: Throwable) {
            lastError = "enable: ${t.message ?: t.javaClass.simpleName}"
            return false
        }
        if (status != AudioEffect.SUCCESS) {
            lastError = "enable: status $status"
            return false
        }
        effectEnabled = enabled
        return true
    }

    private fun guard(op: String, block: () -> Unit) {
        try {
            block()
        } catch (t: Throwable) {
            lastError = "$op: ${t.message ?: t.javaClass.simpleName}"
        }
    }

    private fun bandFrequency(band: Int): Float {
        if (band < effectiveFreqs.size && effectiveFreqs[band] > 0f) return effectiveFreqs[band]
        if (deviceBandFreqs.size > band && deviceBandFreqs[band] > 0f) return deviceBandFreqs[band]
        return UI_BAND_FREQS[band % UI_BAND_COUNT].toFloat()
    }

    /**
     * Sends one band config. The framework throws IllegalArgumentException when the effect answers
     * with a status other than SUCCESS, so the return value tells whether the write was accepted.
     */
    private fun sendBand(
        effect: DynamicsProcessing,
        ch: Int,
        band: Int,
        cfg: DynamicsProcessing.EqBand,
    ): Boolean {
        return try {
            effect.setPreEqBandByChannelIndex(ch, band, cfg)
            true
        } catch (t: Throwable) {
            lastError = "band $ch/$band refused: ${t.message ?: t.javaClass.simpleName}"
            false
        }
    }

    /** Effective curve as the device will apply it, for the graph. */
    fun effectiveCurve(preset: Preset): List<Float> {
        if (!isRunning) return preset.gainsDb
        val bands = if (deviceBandCount > 0) deviceBandCount else UI_BAND_COUNT
        return (0 until bands).map { band ->
            val f = bandFrequency(band)
            (BandMapper.gainAt(f, preset.gainsDb) + BandMapper.bassShelf(f, preset.bassHz, preset.bassBoostDb))
                .coerceIn(-MAX_BAND_DB, MAX_BAND_DB)
        }
    }
}
