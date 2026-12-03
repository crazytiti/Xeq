package com.xeq.app.audio

import android.bluetooth.BluetoothManager
import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import com.xeq.app.model.OutputBinding
import com.xeq.app.model.OutputKinds
import com.xeq.app.model.matchesPattern

data class DeviceInfo(
    val kind: String,
    val name: String,
    val address: String,
)

/**
 * Watches the active audio output. When a device is connected (Bluetooth speaker, USB DAC,
 * wired headphones...) the first matching binding decides which preset is applied.
 */
class DeviceMonitor(private val context: Context) {

    private val audioManager = context.getSystemService(AudioManager::class.java)
    private var callback: AudioDeviceCallback? = null

    fun start(onChange: (DeviceInfo) -> Unit) {
        stop()
        val cb = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<AudioDeviceInfo>) {
                val device = best(addedDevices.toList())
                if (device != null) onChange(describe(device))
            }

            override fun onAudioDevicesRemoved(removedDevices: Array<AudioDeviceInfo>) {
                onChange(current())
            }
        }
        callback = cb
        try {
            audioManager.registerAudioDeviceCallback(cb, null)
        } catch (_: Throwable) {
        }
    }

    fun stop() {
        val cb = callback ?: return
        try {
            audioManager.unregisterAudioDeviceCallback(cb)
        } catch (_: Throwable) {
        }
        callback = null
    }

    /** The output Android is actually using right now. */
    fun current(): DeviceInfo {
        val devices: List<AudioDeviceInfo> = try {
            audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList()
        } catch (_: Throwable) {
            emptyList()
        }
        val device = best(devices)
        return device?.let { describe(it) } ?: DeviceInfo(OutputKinds.ANY, "unknown", "")
    }

    fun resolve(state: com.xeq.app.model.AppState, device: DeviceInfo): OutputBinding? {
        val direct = state.bindings.filter { it.kind == OutputKinds.ANY || it.kind == device.kind }
        val named = direct.filter { matchesPattern(it.namePattern, device.name) }
        return (named.firstOrNull { !it.namePattern.isNullOrBlank() }
            ?: named.firstOrNull()
            ?: direct.firstOrNull())
    }

    /** Prefers a "real" external device over the built-in speaker, as Android does. */
    private fun best(devices: List<AudioDeviceInfo>): AudioDeviceInfo? =
        devices.firstOrNull { !isBuiltIn(it.type) } ?: devices.firstOrNull()

    private fun isBuiltIn(type: Int) =
        type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER ||
            type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE ||
            type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE

    private fun describe(device: AudioDeviceInfo): DeviceInfo {
        val kind = kindOf(device.type)
        val name = bluetoothName(device.address) ?: device.address
        return DeviceInfo(kind, name, device.address)
    }

    private fun bluetoothName(address: String): String? {
        if (address.isBlank()) return null
        return try {
            val manager = context.getSystemService(BluetoothManager::class.java)
            val adapter = manager?.adapter ?: return null
            val remote = adapter.getRemoteDevice(address)
            remote.name
        } catch (_: Throwable) {
            null
        }
    }

    private fun kindOf(type: Int): String = when (type) {
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> OutputKinds.BUILTIN_SPEAKER
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> OutputKinds.BT_A2DP
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> OutputKinds.BT_LE
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
        AudioDeviceInfo.TYPE_WIRED_HEADSET,
        AudioDeviceInfo.TYPE_USB_HEADSET -> OutputKinds.WIRED_HEADPHONE
        AudioDeviceInfo.TYPE_USB_DEVICE -> OutputKinds.USB_DAC
        AudioDeviceInfo.TYPE_HDMI,
        AudioDeviceInfo.TYPE_HDMI_EARC,
        AudioDeviceInfo.TYPE_HDMI_ARC -> OutputKinds.HDMI
        AudioDeviceInfo.TYPE_HEARING_AID -> OutputKinds.HEARING_AID
        else -> OutputKinds.ANY
    }
}
