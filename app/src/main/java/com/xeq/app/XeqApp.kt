package com.xeq.app

import android.app.Application
import com.xeq.app.audio.AudioEngine
import com.xeq.app.audio.DeviceMonitor
import com.xeq.app.data.Store
import com.xeq.app.model.AppState
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File

/** Single owner of the engine, the store and the device monitor. */
class XeqApp : Application() {

    lateinit var store: Store
    lateinit var monitor: DeviceMonitor
    val engine = AudioEngine()
    val state = MutableStateFlow(AppState())

    override fun onCreate() {
        super.onCreate()
        store = Store(File(filesDir, "state.json"))
        monitor = DeviceMonitor(this)
        state.value = store.load()
    }

    fun update(transform: (AppState) -> AppState) {
        val next = transform(state.value)
        state.value = next
        store.save(next)
    }
}
