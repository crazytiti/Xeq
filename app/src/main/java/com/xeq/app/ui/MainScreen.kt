package com.xeq.app.ui

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.xeq.app.R
import com.xeq.app.XeqApp
import com.xeq.app.audio.BandMapper
import com.xeq.app.model.AppState
import com.xeq.app.model.OutputBinding
import com.xeq.app.model.OutputKinds
import com.xeq.app.model.Preset
import com.xeq.app.model.UI_BAND_COUNT
import com.xeq.app.model.UI_BAND_FREQS
import com.xeq.app.service.XeqService
import java.util.UUID

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MainScreen(app: XeqApp) {
    val context = LocalContext.current
    val state by app.state.collectAsState()
    val preset = state.presets.firstOrNull { it.id == state.activePresetId }
        ?: app.state.value.presets.firstOrNull()
        ?: return

    // Frequencies the effect really uses: the device band frequencies when the device gives exactly
    // 10 bands, otherwise the UI control points (the curve is interpolated onto the device bands).
    val shownFreqs = (0 until UI_BAND_COUNT).map { i ->
        val f = if (app.engine.deviceBandCount == UI_BAND_COUNT)
            app.engine.deviceBandFreqs.getOrNull(i)?.toInt() ?: 0
        else 0
        if (f > 0) f else UI_BAND_FREQS[i]
    }

    // Curve the effect actually applies, drawn as a second line: user gains + bass + loudness.
    val appliedCurve = preset.gainsDb.mapIndexed { i, g ->
        val f = shownFreqs[i].toFloat()
        (g + BandMapper.bassShelf(f, preset.bassHz, preset.bassBoostDb) +
            BandMapper.loudnessContour(f, preset.loudness)).coerceIn(-12f, 12f)
    }

    val applyNow: () -> Unit = {
        val s = app.state.value
        if (!s.enabled) {
            // Keep the handle while bypassed, releasing it gives control to another client.
            if (app.engine.isRunning) app.engine.setEnabled(false) else app.engine.stop()
        } else {
            if (!app.engine.isRunning) app.engine.start(0)
            app.engine.setEnabled(true)
            val p = s.presets.firstOrNull { it.id == s.activePresetId }
            if (p != null) app.engine.apply(p, s.limiter, s.autoGain)
        }
    }

    fun editPreset(target: Preset, transform: (Preset) -> Preset) {
        app.update { s ->
            s.copy(presets = s.presets.map { if (it.id == target.id) transform(it) else it })
        }
        applyNow()
    }

    LaunchedEffect(Unit) {
        ContextCompat.startForegroundService(context, Intent(context, XeqService::class.java))
        applyNow()
    }

    var message by remember { mutableStateOf<String?>(null) }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        message = try {
            context.contentResolver.openOutputStream(uri)?.use { it.write(app.store.encode(app.state.value).toByteArray()) }
            "Exported to ${uri.lastPathSegment}"
        } catch (t: Throwable) {
            "Export failed: ${t.message ?: t.javaClass.simpleName}"
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val text = try {
            context.contentResolver.openInputStream(uri)?.use { it.readBytes().decodeToString() }
        } catch (_: Throwable) {
            null
        }
        val imported = text?.let { app.store.decode(it) }
        if (imported == null) {
            message = "Import failed: not a Xeq JSON file"
        } else {
            app.update { imported }
            applyNow()
            message = "Imported ${imported.presets.size} presets, ${imported.bindings.size} rules"
        }
    }

    Scaffold { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .padding(12.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            StatusCard(app, state, applyNow)

            PresetSection(app, state, preset, applyNow)

            SectionCard("10 bands") {
                EqGraph(
                    gains = preset.gainsDb,
                    onGain = { index, db ->
                        editPreset(preset) { p ->
                            p.copy(gainsDb = p.gainsDb.toMutableList().also { it[index] = db })
                        }
                    },
                    accent = MaterialTheme.colorScheme.primary,
                    freqs = shownFreqs,
                    overlay = appliedCurve,
                )
                Text(
                    "Orange line = curve actually applied (bass boost + loudness included). " +
                        "Tap a slider to set it, drag it, double tap to return to 0.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (app.engine.deviceBandCount != UI_BAND_COUNT) {
                    Text(
                        "This device allocates ${app.engine.deviceBandCount} bands, the 10 control points " +
                            "are interpolated onto them in log-frequency.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    preset.gainsDb.forEachIndexed { index, value ->
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            VerticalSlider(
                                value = value,
                                onValue = { db ->
                                    editPreset(preset) { p ->
                                        p.copy(gainsDb = p.gainsDb.toMutableList().also { it[index] = db })
                                    }
                                },
                                range = -12f..12f,
                                accent = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                freqLabel(shownFreqs[index]),
                                style = MaterialTheme.typography.labelSmall,
                            )
                            Text(
                                "%+.1f".format(value),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.secondary,
                            )
                        }
                    }
                }
            }

            SectionCard("Pre-gain, bass, loudness, balance") {
                ValueLabel("Pre-gain", "%+.1f dB".format(preset.preGainDb))
                Slider(
                    value = preset.preGainDb,
                    onValueChange = { v -> editPreset(preset) { it.copy(preGainDb = v) } },
                    valueRange = -12f..12f,
                )
                if (app.engine.autoTrimDb < 0f) {
                    ValueLabel(
                        "Auto-trim applied",
                        "%+.1f dB (this preset peaks at %+.1f dB)".format(app.engine.autoTrimDb, app.engine.peakDb),
                    )
                }

                ValueLabel("Bass boost", "%+.1f dB @ %d Hz".format(preset.bassBoostDb, preset.bassHz))
                Slider(
                    value = preset.bassBoostDb,
                    onValueChange = { v -> editPreset(preset) { it.copy(bassBoostDb = v) } },
                    valueRange = 0f..12f,
                )

                ValueLabel("Loudness", "%.0f %%".format(preset.loudness * 100f))
                Slider(
                    value = preset.loudness,
                    onValueChange = { v -> editPreset(preset) { it.copy(loudness = v) } },
                    valueRange = 0f..1f,
                )
                if (preset.loudness > 0f) {
                    ValueLabel("At 100 Hz", "%+.1f dB".format(BandMapper.loudnessContour(100f, preset.loudness)))
                    ValueLabel("At 10 kHz", "%+.1f dB".format(BandMapper.loudnessContour(10000f, preset.loudness)))
                    Text(
                        "Applied as band gain, so the values above are the exact gains sent to the effect.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                ValueLabel("Balance", "%+.1f dB on the %s".format(
                    6f * preset.balance,
                    if (preset.balance > 0.01f) "right" else if (preset.balance < -0.01f) "left" else "center",
                ))
                Slider(
                    value = preset.balance,
                    onValueChange = { v -> editPreset(preset) { it.copy(balance = v) } },
                    valueRange = -1f..1f,
                )
                if (app.engine.channelCount >= 2) {
                    ValueLabel(
                        "Left channel",
                        "%+.1f dB".format(BandMapper.balanceDb(0, preset.balance, app.engine.channelCount)),
                    )
                    ValueLabel(
                        "Right channel",
                        "%+.1f dB".format(BandMapper.balanceDb(1, preset.balance, app.engine.channelCount)),
                    )
                } else {
                    Text(
                        "The current output is mono, balance cannot be applied on it.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Row {
                    Chip("return to center", false) {
                        editPreset(preset) { it.copy(balance = 0f) }
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Auto-gain (anti-clipping)", modifier = Modifier.weight(1f))
                    Switch(
                        checked = state.autoGain,
                        onCheckedChange = { v -> app.update { it.copy(autoGain = v) }; applyNow() },
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Anti-clipping limiter", modifier = Modifier.weight(1f))
                    Switch(
                        checked = state.limiter,
                        onCheckedChange = { v -> app.update { it.copy(limiter = v) }; applyNow() },
                    )
                }
            }

            BindingSection(app, state, preset, applyNow)

            SectionCard("Export / import") {
                if (message != null) {
                    Text(
                        message!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Box(Modifier.height(6.dp)) {}
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { exportLauncher.launch("xeq-presets.json") },
                        modifier = Modifier.weight(1f),
                    ) { Text("Export") }
                    Button(
                        onClick = { importLauncher.launch(arrayOf("application/json", "text/plain")) },
                        modifier = Modifier.weight(1f),
                    ) { Text("Import") }
                }
                Text(
                    "One JSON file with the presets and the output rules. Import replaces the current state.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

private fun freqLabel(hz: Int) = if (hz >= 1000) "${hz / 1000}k" else "$hz"

@Composable
private fun StatusCard(app: XeqApp, state: AppState, apply: () -> Unit) {
    val device = app.monitor.current()
    SectionCard("Status") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(if (state.enabled) "Active" else "Bypassed", modifier = Modifier.weight(1f))
            Button(
                onClick = {
                    app.update { it.copy(enabled = !it.enabled) }
                    apply()
                },
            ) { Text(if (state.enabled) "Bypass" else "Enable") }
        }
        ValueLabel("Output", "${OutputKinds.label(device.kind)} ${device.name}")

        // Only what is needed to understand why nothing is applied.
        val problem = when {
            !app.engine.isRunning -> "Effect not started"
            !app.engine.hasControl -> "Effect owned by another app: nothing is applied"
            app.engine.lastError != null -> app.engine.lastError!!
            else -> null
        }
        if (problem != null) {
            Text(
                problem,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PresetSection(app: XeqApp, state: AppState, preset: Preset, apply: () -> Unit) {
    SectionCard("Presets") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            state.presets.forEach { p ->
                Chip(p.name, p.id == preset.id) {
                    app.update { it.copy(activePresetId = p.id) }
                    apply()
                }
            }
            Chip("+ new", false) {
                val id = UUID.randomUUID().toString().take(8)
                app.update { s ->
                    s.copy(
                        presets = s.presets + Preset(id, "Custom ${s.presets.size + 1}"),
                        activePresetId = id,
                    )
                }
                apply()
            }
            Chip("duplicate", false) {
                val id = UUID.randomUUID().toString().take(8)
                app.update { s ->
                    s.copy(
                        presets = s.presets + preset.copy(id = id, name = preset.name + " copy"),
                        activePresetId = id,
                    )
                }
                apply()
            }
            Chip("reset to 0", false) {
                app.update { s ->
                    s.copy(presets = s.presets.map { if (it.id == preset.id) it.flat() else it })
                }
                apply()
            }
            if (state.presets.size > 1) {
                Chip("delete", false) {
                    app.update { s ->
                        val rest = s.presets.filter { it.id != preset.id }
                        if (rest.isEmpty()) s else s.copy(presets = rest, activePresetId = rest.first().id)
                    }
                    apply()
                }
            }
        }
        OutlinedTextField(
            value = preset.name,
            onValueChange = { name ->
                app.update { s ->
                    s.copy(presets = s.presets.map { if (it.id == preset.id) it.copy(name = name) else it })
                }
            },
            label = { Text("Preset name") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BindingSection(app: XeqApp, state: AppState, preset: Preset, apply: () -> Unit) {
    SectionCard("Presets linked to an output") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Auto-apply on device change", modifier = Modifier.weight(1f))
            Switch(
                checked = state.autoApply,
                onCheckedChange = { v -> app.update { it.copy(autoApply = v) } },
            )
        }

        Text(
            "Add a rule: output type + name pattern -> preset. Example: Bluetooth, \"*JBL*\" -> Bass.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        androidx.compose.foundation.layout.Box(Modifier.height(8.dp)) {}

        state.bindings.forEach { binding ->
            Column(Modifier.padding(vertical = 6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        OutputKinds.label(binding.kind),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text("  ", modifier = Modifier.width(6.dp))
                    Text(
                        binding.namePattern ?: "*",
                        style = MaterialTheme.typography.labelMedium,
                    )
                    Text("  ->  ", modifier = Modifier.width(10.dp))
                    Text(
                        state.presets.firstOrNull { it.id == binding.presetId }?.name ?: "?",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                    Text("  ", modifier = Modifier.weight(1f))
                    Text(
                        "delete",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.clickable {
                            app.update { s ->
                                s.copy(bindings = s.bindings.filter { b -> b.id != binding.id })
                            }
                            apply()
                        },
                    )
                }
            }
        }

        var kind by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(OutputKinds.BT_A2DP) }
        var pattern by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf("") }

        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            OutputKinds.ALL.forEach { k ->
                Chip(OutputKinds.label(k), k == kind) { kind = k }
            }
        }
        OutlinedTextField(
            value = pattern,
            onValueChange = { pattern = it },
            label = { Text("Name pattern (e.g. *JBL*)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Button(
            onClick = {
                app.update { s ->
                    s.copy(bindings = s.bindings + OutputBinding(
                        id = UUID.randomUUID().toString().take(8),
                        presetId = preset.id,
                        kind = kind,
                        namePattern = if (pattern.isBlank()) null else pattern,
                    ))
                }
                apply()
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Link this preset to ${OutputKinds.label(kind)}") }
    }
}
