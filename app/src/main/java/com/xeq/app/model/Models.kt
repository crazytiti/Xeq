package com.xeq.app.model

import kotlinx.serialization.Serializable

/** The 10 control points of the user-facing graphic EQ. */
const val UI_BAND_COUNT = 10
val UI_BAND_FREQS = intArrayOf(31, 62, 125, 250, 500, 1000, 2000, 4000, 8000, 16000)

const val MAX_BAND_DB = 12f
const val MAX_PREGAIN_DB = 12f

/** Output kinds a preset can be bound to. Mirrors AudioDeviceInfo types. */
object OutputKinds {
    const val ANY = "any"
    const val BUILTIN_SPEAKER = "builtin_speaker"
    const val BT_A2DP = "bt_a2dp"
    const val BT_LE = "bt_le"
    const val WIRED_HEADPHONE = "wired_headphone"
    const val USB_DAC = "usb_dac"
    const val HDMI = "hdmi"
    const val HEARING_AID = "hearing_aid"

    val ALL = listOf(
        ANY, BUILTIN_SPEAKER, BT_A2DP, BT_LE, WIRED_HEADPHONE, USB_DAC, HDMI, HEARING_AID
    )

    fun label(kind: String) = when (kind) {
        ANY -> "Any output"
        BUILTIN_SPEAKER -> "Phone speaker"
        BT_A2DP -> "Bluetooth (A2DP)"
        BT_LE -> "Bluetooth LE audio"
        WIRED_HEADPHONE -> "Wired headphone"
        USB_DAC -> "USB DAC"
        HDMI -> "HDMI"
        HEARING_AID -> "Hearing aid"
        else -> kind
    }
}

@Serializable
data class Preset(
    val id: String,
    val name: String,
    /** Gain in dB for each of the 10 UI bands. */
    val gainsDb: List<Float> = List(UI_BAND_COUNT) { 0f },
    val preGainDb: Float = 0f,
    /** Bass boost in dB, applied as a low shelf below bassHz. */
    val bassBoostDb: Float = 0f,
    val bassHz: Int = 100,
    /** 0..1 loudness contour + multiband compression amount. */
    val loudness: Float = 0f,
    /** -1..1 stereo balance. */
    val balance: Float = 0f,
) {
    fun flat() = Preset(id, name)
}

@Serializable
data class OutputBinding(
    val id: String,
    val presetId: String,
    /** Output kind (see OutputKinds), or ANY. */
    val kind: String = OutputKinds.ANY,
    /** Case-insensitive glob on the device name, e.g. "*JBL*". Null matches anything. */
    val namePattern: String? = null,
)

@Serializable
data class AppState(
    val enabled: Boolean = true,
    val activePresetId: String = "flat",
    val autoApply: Boolean = true,
    val limiter: Boolean = true,
    /** Keeps the sum pre-gain + band gain below 0 dBFS (anti-clipping). */
    val autoGain: Boolean = true,
    val presets: List<Preset> = defaultPresets(),
    val bindings: List<OutputBinding> = emptyList(),
)

fun defaultPresets(): List<Preset> = listOf(
    Preset("flat", "Flat"),
    Preset(
        "harman", "Harman target",
        gainsDb = listOf(4f, 3.5f, 2f, 0f, -1f, 0f, 1.5f, 3f, 3.5f, 2f),
        preGainDb = -3f,
    ),
    Preset(
        "bass", "Bass boost",
        gainsDb = listOf(6f, 5f, 3f, 1f, 0f, 0f, 0f, 0f, 0f, 0f),
        bassBoostDb = 5f,
        preGainDb = -4f,
    ),
    Preset(
        "vocal", "Vocal / podcasts",
        gainsDb = listOf(-3f, -2f, -1f, 1f, 3f, 4f, 3f, 1f, -1f, -2f),
        preGainDb = -2f,
    ),
    Preset(
        "speaker", "Phone speaker",
        gainsDb = listOf(-6f, -4f, -2f, 0f, 2f, 3f, 2f, 1f, 0f, -1f),
        preGainDb = -2f,
    ),
    Preset(
        "movie", "Movie / cinematic",
        gainsDb = listOf(5f, 4f, 2f, 0f, -1f, 1f, 2f, 3f, 3f, 2f),
        loudness = 0.35f,
        preGainDb = -4f,
    ),
)

/** Simple glob matcher used by OutputBinding ("*JBL*", "Sony*", exact name, or empty). */
fun matchesPattern(pattern: String?, name: String?): Boolean {
    if (pattern.isNullOrBlank()) return true
    if (name == null) return false
    val p = pattern.trim().lowercase()
    val n = name.trim().lowercase()
    if (p == "*") return true
    var i = 0
    var j = 0
    var star = -1
    var match = 0
    while (j < n.length) {
        if (i < p.length && (p[i] == n[j] || p[i] == '?')) {
            i++; j++
        } else if (i < p.length && p[i] == '*') {
            star = i++; match = j
        } else if (star >= 0) {
            i = star + 1; j = ++match
        } else {
            return false
        }
    }
    while (i < p.length && p[i] == '*') i++
    return i == p.length
}
