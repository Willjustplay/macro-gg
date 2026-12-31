package com.example.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.ui.graphics.Color
import com.example.data.ActionCalibrationKind
import com.example.data.ActionCalibrationOverride
import com.example.data.CalibratableActionItem
import com.example.data.DeviceScreenCalibration
import com.example.data.Macro
import com.example.data.ResolutionScaleMode
import com.example.data.ResolutionScaler
import com.example.vision.TextConditionEvaluator
import kotlin.math.roundToInt

/**
 * Dedicated passwordless Auto-Scale Resolusi Layar + Per-Device Local Calibration bottom sheet.
 * Accessible from the macro list even when [Macro.isLocked] is true so users on ANY device
 * (Phones 16:9..21:9, Tablets 16:10/4:3, Foldables, Emulators, CloudPhones) can adapt scaling,
 * calibrate notch/offset/scale, and recalibrate creator-approved Image/Number actions freely.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AutoScaleSettingsSheet(
    macro: Macro,
    screenW: Int,
    screenH: Int,
    calibration: DeviceScreenCalibration = DeviceScreenCalibration(),
    calibratableItems: List<CalibratableActionItem> = emptyList(),
    actionCalibrations: Map<String, ActionCalibrationOverride> = emptyMap(),
    onSave: (autoScale: Boolean, sourceWidth: Int, sourceHeight: Int, scaleMode: ResolutionScaleMode) -> Unit,
    onSaveCalibration: (DeviceScreenCalibration) -> Unit = {},
    onLaunchVisualCalibration: (() -> Unit)? = null,
    onDetectNotchInsets: (() -> IntArray)? = null,
    onSaveActionCalibrationNumber: (storageKey: String, label: String, number: Double) -> Unit = { _, _, _ -> },
    onToggleActionCalibration: (storageKey: String, enabled: Boolean) -> Unit = { _, _ -> },
    onResetActionCalibration: (storageKey: String, label: String) -> Unit = { _, _ -> },
    onLaunchActionCrop: ((storageKey: String, label: String) -> Unit)? = null,
    onLaunchActionRegion: ((storageKey: String, label: String) -> Unit)? = null,
    onDismiss: () -> Unit
) {
    var autoScale by remember(macro.id) { mutableStateOf(macro.autoScaleResolution) }
    var sourceWText by remember(macro.id) {
        mutableStateOf(if (macro.sourceWidth > 0) macro.sourceWidth.toString() else "")
    }
    var sourceHText by remember(macro.id) {
        mutableStateOf(if (macro.sourceHeight > 0) macro.sourceHeight.toString() else "")
    }
    var scaleMode by remember(macro.id) { mutableStateOf(macro.scaleMode) }
    var draftCal by remember(calibration) { mutableStateOf(calibration.sanitized()) }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                "Auto-Scale & Kalibrasi Layar",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            Text(
                if (macro.isLocked) {
                    "Macro '${macro.name}' terkunci — Auto-Scale & Kalibrasi tetap bebas diatur tanpa sandi untuk menyesuaikan layar perangkat ini."
                } else {
                    "Menyesuaikan klik, swipe, zoom, rekaman, area & deteksi gambar secara otomatis ke semua jenis layar (HP 16:9–21:9, Tablet 16:10/4:3, Foldable, Emulator & CloudPhone)."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            HorizontalDivider()

            AutoScaleControlsBlock(
                macro = macro,
                screenW = screenW,
                screenH = screenH,
                autoScale = autoScale,
                onAutoScaleChange = { autoScale = it },
                sourceWText = sourceWText,
                onSourceWChange = { sourceWText = it },
                sourceHText = sourceHText,
                onSourceHChange = { sourceHText = it },
                scaleMode = scaleMode,
                onScaleModeChange = { scaleMode = it },
                calibration = draftCal
            )

            DeviceCalibrationBlock(
                macro = macro.copy(
                    sourceWidth = sourceWText.toIntOrNull()?.coerceAtLeast(0) ?: macro.sourceWidth,
                    sourceHeight = sourceHText.toIntOrNull()?.coerceAtLeast(0) ?: macro.sourceHeight,
                    autoScaleResolution = autoScale,
                    scaleMode = scaleMode
                ),
                screenW = screenW,
                screenH = screenH,
                calibration = draftCal,
                onCalibrationChange = { draftCal = it.sanitized() },
                onDetectNotchInsets = onDetectNotchInsets,
                onLaunchVisualCalibration = onLaunchVisualCalibration?.let { launch ->
                    {
                        onSaveCalibration(draftCal.sanitized())
                        launch()
                    }
                }
            )

            if (calibratableItems.isNotEmpty()) {
                ActionCalibrationSectionBlock(
                    rootMacroId = macro.id,
                    items = calibratableItems,
                    overrides = actionCalibrations,
                    onSaveNumber = onSaveActionCalibrationNumber,
                    onToggleEnabled = onToggleActionCalibration,
                    onReset = onResetActionCalibration,
                    onLaunchCrop = onLaunchActionCrop,
                    onLaunchRegion = onLaunchActionRegion
                )
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = onDismiss, modifier = Modifier.weight(1f)) { Text("Batal") }
                Button(
                    onClick = {
                        val savedW = (sourceWText.toIntOrNull() ?: 0).coerceIn(0, 10000)
                        val savedH = (sourceHText.toIntOrNull() ?: 0).coerceIn(0, 10000)
                        onSaveCalibration(draftCal.sanitized())
                        onSave(autoScale, savedW, savedH, scaleMode)
                    },
                    modifier = Modifier.weight(1.4f)
                ) { Text("Simpan") }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DeviceCalibrationBlock(
    macro: Macro,
    screenW: Int,
    screenH: Int,
    calibration: DeviceScreenCalibration,
    onCalibrationChange: (DeviceScreenCalibration) -> Unit,
    onDetectNotchInsets: (() -> IntArray)? = null,
    onLaunchVisualCalibration: (() -> Unit)? = null
) {
    val cal = calibration.sanitized()
    val previewTransform = ResolutionScaler.forMacro(macro, screenW, screenH, cal)

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
        border = if (cal.hasActiveAdjustment) {
            BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.65f))
        } else null
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(Modifier.weight(1f).padding(end = 10.dp)) {
                    Text(
                        "🎯 Kalibrasi Perangkat Ini (Lokal)",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        "Tersimpan khusus di HP ini saja (tidak mengubah file macro/.wjm). Perbaiki geser akibat poni/notch, nav-bar, atau beda rasio layar.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = cal.enabled,
                    onCheckedChange = { onCalibrationChange(cal.copy(enabled = it)) }
                )
            }

            Text(
                text = if (cal.hasActiveAdjustment) {
                    "Aktif: ${previewTransform.describe()}"
                } else {
                    "Nonaktif / Default (0 geser, 100% skala)"
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (cal.hasActiveAdjustment) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
            )

            Text(
                "Mode Skala Lokal (Override HP Ini):",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(
                    selected = cal.scaleModeOverride == null,
                    onClick = { onCalibrationChange(cal.copy(scaleModeOverride = null)) },
                    label = { Text("Ikuti Macro", style = MaterialTheme.typography.labelSmall) }
                )
                ResolutionScaleMode.entries.forEach { m ->
                    FilterChip(
                        selected = cal.scaleModeOverride == m,
                        onClick = { onCalibrationChange(cal.copy(enabled = true, scaleModeOverride = m)) },
                        label = { Text(m.label, style = MaterialTheme.typography.labelSmall) }
                    )
                }
            }

            CalibrationStepperRow(
                label = "Geser X: ${if (cal.offsetX >= 0) "+${cal.offsetX}" else "${cal.offsetX}"} px",
                steps = listOf(
                    "-10" to { onCalibrationChange(cal.copy(enabled = true, offsetX = cal.offsetX - 10)) },
                    "-1" to { onCalibrationChange(cal.copy(enabled = true, offsetX = cal.offsetX - 1)) },
                    "+1" to { onCalibrationChange(cal.copy(enabled = true, offsetX = cal.offsetX + 1)) },
                    "+10" to { onCalibrationChange(cal.copy(enabled = true, offsetX = cal.offsetX + 10)) }
                )
            )
            CalibrationStepperRow(
                label = "Geser Y: ${if (cal.offsetY >= 0) "+${cal.offsetY}" else "${cal.offsetY}"} px",
                steps = listOf(
                    "-10" to { onCalibrationChange(cal.copy(enabled = true, offsetY = cal.offsetY - 10)) },
                    "-1" to { onCalibrationChange(cal.copy(enabled = true, offsetY = cal.offsetY - 1)) },
                    "+1" to { onCalibrationChange(cal.copy(enabled = true, offsetY = cal.offsetY + 1)) },
                    "+10" to { onCalibrationChange(cal.copy(enabled = true, offsetY = cal.offsetY + 10)) }
                )
            )
            CalibrationStepperRow(
                label = "Skala X: ${(cal.scaleX * 100f).roundToInt()}%",
                steps = listOf(
                    "-5%" to { onCalibrationChange(cal.copy(enabled = true, scaleX = cal.scaleX - 0.05f)) },
                    "-1%" to { onCalibrationChange(cal.copy(enabled = true, scaleX = cal.scaleX - 0.01f)) },
                    "+1%" to { onCalibrationChange(cal.copy(enabled = true, scaleX = cal.scaleX + 0.01f)) },
                    "+5%" to { onCalibrationChange(cal.copy(enabled = true, scaleX = cal.scaleX + 0.05f)) }
                )
            )
            CalibrationStepperRow(
                label = "Skala Y: ${(cal.scaleY * 100f).roundToInt()}%",
                steps = listOf(
                    "-5%" to { onCalibrationChange(cal.copy(enabled = true, scaleY = cal.scaleY - 0.05f)) },
                    "-1%" to { onCalibrationChange(cal.copy(enabled = true, scaleY = cal.scaleY - 0.01f)) },
                    "+1%" to { onCalibrationChange(cal.copy(enabled = true, scaleY = cal.scaleY + 0.01f)) },
                    "+5%" to { onCalibrationChange(cal.copy(enabled = true, scaleY = cal.scaleY + 0.05f)) }
                )
            )

            Text(
                "Margin Area Game / Notch (px): Kiri ${cal.insetLeft} • Atas ${cal.insetTop} • Kanan ${cal.insetRight} • Bawah ${cal.insetBottom}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (onDetectNotchInsets != null) {
                    OutlinedButton(
                        onClick = {
                            val ins = onDetectNotchInsets()
                            if (ins.size >= 4) {
                                onCalibrationChange(
                                    cal.copy(
                                        enabled = true,
                                        insetLeft = ins[0],
                                        insetTop = ins[1],
                                        insetRight = ins[2],
                                        insetBottom = ins[3]
                                    )
                                )
                            }
                        },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Text("🔍 Deteksi Notch/Bar", style = MaterialTheme.typography.labelSmall)
                    }
                }
                if (onLaunchVisualCalibration != null) {
                    Button(
                        onClick = onLaunchVisualCalibration,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Text("📐 Pilih Area Game di Layar", style = MaterialTheme.typography.labelSmall)
                    }
                }
                OutlinedButton(
                    onClick = { onCalibrationChange(DeviceScreenCalibration()) },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Text("Reset", style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

@Composable
private fun CalibrationStepperRow(
    label: String,
    steps: List<Pair<String, () -> Unit>>
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f)
        )
        steps.forEach { (stepLabel, onClick) ->
            OutlinedButton(
                onClick = onClick,
                modifier = Modifier.height(32.dp),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(stepLabel, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AutoScaleControlsBlock(
    macro: Macro,
    screenW: Int,
    screenH: Int,
    autoScale: Boolean,
    onAutoScaleChange: (Boolean) -> Unit,
    sourceWText: String,
    onSourceWChange: (String) -> Unit,
    sourceHText: String,
    onSourceHChange: (String) -> Unit,
    scaleMode: ResolutionScaleMode,
    onScaleModeChange: (ResolutionScaleMode) -> Unit,
    calibration: DeviceScreenCalibration = DeviceScreenCalibration()
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(Modifier.weight(1f).padding(end = 10.dp)) {
                    Text(
                        "Aktifkan Auto-Scale Semua Perangkat",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        "Mendukung HP (16:9–21:9), Tablet (16:10 / 4:3), Foldable, Emulator & CloudPhone. Bebas diubah meski macro dikunci.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(checked = autoScale, onCheckedChange = onAutoScaleChange)
            }

            if (autoScale) {
                val parsedSrcW = sourceWText.toIntOrNull()?.coerceAtLeast(0) ?: 0
                val parsedSrcH = sourceHText.toIntOrNull()?.coerceAtLeast(0) ?: 0
                val previewTransform = ResolutionScaler.forMacro(
                    macro.copy(
                        sourceWidth = parsedSrcW,
                        sourceHeight = parsedSrcH,
                        autoScaleResolution = autoScale,
                        scaleMode = scaleMode
                    ),
                    screenW,
                    screenH,
                    calibration
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = sourceWText,
                        onValueChange = { onSourceWChange(it.filter(Char::isDigit).take(4)) },
                        label = { Text("Lebar asal (px)") },
                        placeholder = { Text("$screenW") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = sourceHText,
                        onValueChange = { onSourceHChange(it.filter(Char::isDigit).take(4)) },
                        label = { Text("Tinggi asal (px)") },
                        placeholder = { Text("$screenH") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = {
                            val wVal = sourceWText.ifBlank { screenW.toString() }
                            val hVal = sourceHText.ifBlank { screenH.toString() }
                            onSourceWChange(hVal)
                            onSourceHChange(wVal)
                        }
                    ) {
                        Icon(Icons.Filled.SwapHoriz, contentDescription = "Tukar Portrait/Landscape")
                    }
                }

                Text(
                    "Preset Resolusi Asal (HP, Tablet, Foldable, Emulator):",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(
                        selected = parsedSrcW == screenW && parsedSrcH == screenH,
                        onClick = {
                            onSourceWChange(screenW.toString())
                            onSourceHChange(screenH.toString())
                        },
                        label = { Text("Layar Ini (${screenW}×${screenH})", style = MaterialTheme.typography.labelSmall) }
                    )
                    ResolutionScaler.DEVICE_PRESETS.forEach { preset ->
                        val pw = preset.width
                        val ph = preset.height
                        if (pw != screenW || ph != screenH) {
                            FilterChip(
                                selected = (parsedSrcW == pw && parsedSrcH == ph) || (parsedSrcW == ph && parsedSrcH == pw),
                                onClick = {
                                    onSourceWChange(pw.toString())
                                    onSourceHChange(ph.toString())
                                },
                                label = { Text(preset.label, style = MaterialTheme.typography.labelSmall) }
                            )
                        }
                    }
                }

                Text(
                    "Mode Proyeksi Layar:",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ResolutionScaleMode.entries.forEach { m ->
                        FilterChip(
                            selected = scaleMode == m,
                            onClick = { onScaleModeChange(m) },
                            label = { Text(m.label, style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }

                Text(
                    text = when {
                        parsedSrcW <= 0 || parsedSrcH <= 0 ->
                            "Resolusi asal belum disetel (deteksi gambar tetap multi-scale otomatis; isi resolusi asal agar klik & swipe ikut diskalakan). Layar ini: ${screenW}×${screenH}."
                        previewTransform.isScaling ->
                            "Skala aktif: ${previewTransform.describe()} • ${scaleMode.description}"
                        else ->
                            "Resolusi asal cocok dengan layar ini (${screenW}×${screenH}) — berjalan 1:1. ${scaleMode.description}"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (previewTransform.isScaling) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ActionCalibrationSectionBlock(
    rootMacroId: String,
    items: List<CalibratableActionItem>,
    overrides: Map<String, ActionCalibrationOverride>,
    onSaveNumber: (storageKey: String, label: String, number: Double) -> Unit,
    onToggleEnabled: (storageKey: String, enabled: Boolean) -> Unit,
    onReset: (storageKey: String, label: String) -> Unit,
    onLaunchCrop: ((storageKey: String, label: String) -> Unit)? = null,
    onLaunchRegion: ((storageKey: String, label: String) -> Unit)? = null
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
        border = BorderStroke(1.dp, Color(0xFF06B6D4).copy(alpha = 0.55f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    "🎯 Kalibrasi Aksi (${items.size})",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF06B6D4)
                )
                Text(
                    "Hanya aksi Gambar & Angka (OCR) yang diizinkan pembuat. Disimpan lokal di perangkat ini tanpa mengubah macro terkunci / .wjm.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            items.forEach { item ->
                val ov = overrides[item.storageKey]
                val hasOverride = ov?.hasAnyOverride() == true
                val accent = if (item.kind == ActionCalibrationKind.IMAGE) Color(0xFF06B6D4) else Color(0xFFF59E0B)
                val defaultNumStr = (ov?.targetNumber ?: item.defaultTargetNumber)?.let { n ->
                    if (n == n.toLong().toDouble()) n.toLong().toString()
                    else java.math.BigDecimal.valueOf(n).stripTrailingZeros().toPlainString()
                }.orEmpty()
                var numInput by remember(item.storageKey, ov?.targetNumber) { mutableStateOf(defaultNumStr) }
                var numError by remember(item.storageKey) { mutableStateOf<String?>(null) }

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(
                        1.dp,
                        if (hasOverride && ov?.enabled == true) accent.copy(alpha = 0.7f)
                        else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
                    )
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(Modifier.weight(1f).padding(end = 8.dp)) {
                                val icon = if (item.kind == ActionCalibrationKind.IMAGE) "🖼" else "🔢"
                                Text(
                                    text = "$icon ${item.displayLabel}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                                val statusParts = buildList {
                                    if (item.macroId != rootMacroId) add("Macro: ${item.macroName}")
                                    if (ov == null || !ov.hasAnyOverride()) {
                                        add("Bawaan macro")
                                    } else {
                                        if (!ov.enabled) add("Nonaktif (pakai bawaan)")
                                        if (ov.hasImageOverride()) add("Gambar lokal")
                                        if (ov.hasNumberOverride()) {
                                            val n = ov.targetNumber!!
                                            val ns = if (n == n.toLong().toDouble()) n.toLong().toString()
                                            else java.math.BigDecimal.valueOf(n).stripTrailingZeros().toPlainString()
                                            add("Angka ${item.compareMode?.shortLabel.orEmpty()} $ns")
                                        }
                                        if (ov.fullScreenRegionOverride) add("Area: Layar Penuh")
                                        else if (ov.region != null) add("Area: ${ov.region!!.width}×${ov.region!!.height}")
                                    }
                                }
                                Text(
                                    text = statusParts.joinToString(" • "),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (hasOverride && ov?.enabled == true) accent else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (hasOverride) {
                                Switch(
                                    checked = ov?.enabled == true,
                                    onCheckedChange = { onToggleEnabled(item.storageKey, it) }
                                )
                            }
                        }

                        if (item.kind == ActionCalibrationKind.NUMBER && item.supportsNumberEdit && item.spec.allowEditNumber) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedTextField(
                                    value = numInput,
                                    onValueChange = {
                                        numInput = it
                                        numError = null
                                    },
                                    label = { Text("Nilai (${item.compareMode?.shortLabel ?: "="})") },
                                    placeholder = { Text("cth: 500000 atau 500K") },
                                    isError = numError != null,
                                    singleLine = true,
                                    modifier = Modifier.weight(1f)
                                )
                                Button(
                                    onClick = {
                                        val parsed = TextConditionEvaluator.parseSmartNumber(numInput)
                                        if (parsed == null) {
                                            numError = "Angka tidak valid"
                                        } else {
                                            numError = null
                                            onSaveNumber(item.storageKey, item.displayLabel, parsed)
                                        }
                                    },
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
                                ) {
                                    Text("Simpan", style = MaterialTheme.typography.labelMedium)
                                }
                            }
                            if (numError != null) {
                                Text(
                                    text = numError!!,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                        }

                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (item.kind == ActionCalibrationKind.IMAGE && item.spec.allowReplaceImage && onLaunchCrop != null) {
                                Button(
                                    onClick = { onLaunchCrop(item.storageKey, item.displayLabel) },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                                ) {
                                    Text("✂ Ganti Gambar di Layar", style = MaterialTheme.typography.labelSmall)
                                }
                            }
                            if (item.spec.allowAdjustRegion && onLaunchRegion != null) {
                                OutlinedButton(
                                    onClick = { onLaunchRegion(item.storageKey, item.displayLabel) },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                                ) {
                                    val regLabel = if (item.kind == ActionCalibrationKind.IMAGE) "📐 Pilih Area Scan" else "📐 Pilih Area OCR"
                                    Text(regLabel, style = MaterialTheme.typography.labelSmall)
                                }
                            }
                            if (hasOverride) {
                                OutlinedButton(
                                    onClick = { onReset(item.storageKey, item.displayLabel) },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                                ) {
                                    Text("Reset", style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

