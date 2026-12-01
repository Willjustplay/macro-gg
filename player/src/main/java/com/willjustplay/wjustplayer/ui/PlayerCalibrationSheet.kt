package com.willjustplay.wjustplayer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.unit.dp
import com.example.data.DeviceScreenCalibration
import com.example.data.Macro
import com.example.data.ResolutionScaleMode
import com.example.data.ResolutionScaler
import kotlin.math.roundToInt

/**
 * Per-device local screen calibration bottom sheet for Wjust Player.
 * Stored strictly locally on this device — never modifies imported `.wjm` macros
 * or their tamper-protection signatures.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PlayerCalibrationSheet(
    calibration: DeviceScreenCalibration,
    activeMacro: Macro?,
    screenW: Int,
    screenH: Int,
    onSave: (DeviceScreenCalibration) -> Unit,
    onLaunchVisualCalibration: () -> Unit,
    onDetectNotchInsets: () -> IntArray,
    onDismiss: () -> Unit
) {
    var draft by remember(calibration) { mutableStateOf(calibration.sanitized()) }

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
                "🎯 Kalibrasi Layar Perangkat",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            Text(
                "Sesuaikan posisi klik, swipe & area deteksi khusus untuk HP ini tanpa mengubah file .wjm terenkripsi. Cocok jika klik meleset karena poni/notch, nav-bar, atau rasio layar berbeda.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            HorizontalDivider()

            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                border = if (draft.hasActiveAdjustment) {
                    BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.7f))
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
                                "Aktifkan Kalibrasi Perangkat Ini",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                "Layar HP ini: ${screenW}×${screenH}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = draft.enabled,
                            onCheckedChange = { draft = draft.copy(enabled = it).sanitized() }
                        )
                    }

                    val previewText = if (activeMacro != null) {
                        val t = ResolutionScaler.forMacro(activeMacro, screenW, screenH, draft)
                        val srcLabel = if (activeMacro.sourceWidth > 0 && activeMacro.sourceHeight > 0) {
                            "${activeMacro.sourceWidth}×${activeMacro.sourceHeight}"
                        } else "otomatis"
                        "Macro '${activeMacro.name}' (asal $srcLabel): ${if (t.isScaling) t.describe() else "1:1 (${screenW}×${screenH})"}"
                    } else if (draft.hasActiveAdjustment) {
                        "Aktif: ${draft.describe()}"
                    } else {
                        "Nonaktif / Default (0 geser, 100% skala)"
                    }
                    Text(
                        text = previewText,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (draft.hasActiveAdjustment) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Text(
                        "Mode Skala Khusus HP Ini (Override .wjm):",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(
                            selected = draft.scaleModeOverride == null,
                            onClick = { draft = draft.copy(scaleModeOverride = null).sanitized() },
                            label = { Text("Ikuti Macro", style = MaterialTheme.typography.labelSmall) }
                        )
                        ResolutionScaleMode.entries.forEach { m ->
                            FilterChip(
                                selected = draft.scaleModeOverride == m,
                                onClick = { draft = draft.copy(enabled = true, scaleModeOverride = m).sanitized() },
                                label = { Text(m.label, style = MaterialTheme.typography.labelSmall) }
                            )
                        }
                    }

                    PlayerCalStepperRow(
                        label = "Geser X: ${if (draft.offsetX >= 0) "+${draft.offsetX}" else "${draft.offsetX}"} px",
                        steps = listOf(
                            "-10" to { draft = draft.copy(enabled = true, offsetX = draft.offsetX - 10).sanitized() },
                            "-1" to { draft = draft.copy(enabled = true, offsetX = draft.offsetX - 1).sanitized() },
                            "+1" to { draft = draft.copy(enabled = true, offsetX = draft.offsetX + 1).sanitized() },
                            "+10" to { draft = draft.copy(enabled = true, offsetX = draft.offsetX + 10).sanitized() }
                        )
                    )
                    PlayerCalStepperRow(
                        label = "Geser Y: ${if (draft.offsetY >= 0) "+${draft.offsetY}" else "${draft.offsetY}"} px",
                        steps = listOf(
                            "-10" to { draft = draft.copy(enabled = true, offsetY = draft.offsetY - 10).sanitized() },
                            "-1" to { draft = draft.copy(enabled = true, offsetY = draft.offsetY - 1).sanitized() },
                            "+1" to { draft = draft.copy(enabled = true, offsetY = draft.offsetY + 1).sanitized() },
                            "+10" to { draft = draft.copy(enabled = true, offsetY = draft.offsetY + 10).sanitized() }
                        )
                    )
                    PlayerCalStepperRow(
                        label = "Skala X: ${(draft.scaleX * 100f).roundToInt()}%",
                        steps = listOf(
                            "-5%" to { draft = draft.copy(enabled = true, scaleX = draft.scaleX - 0.05f).sanitized() },
                            "-1%" to { draft = draft.copy(enabled = true, scaleX = draft.scaleX - 0.01f).sanitized() },
                            "+1%" to { draft = draft.copy(enabled = true, scaleX = draft.scaleX + 0.01f).sanitized() },
                            "+5%" to { draft = draft.copy(enabled = true, scaleX = draft.scaleX + 0.05f).sanitized() }
                        )
                    )
                    PlayerCalStepperRow(
                        label = "Skala Y: ${(draft.scaleY * 100f).roundToInt()}%",
                        steps = listOf(
                            "-5%" to { draft = draft.copy(enabled = true, scaleY = draft.scaleY - 0.05f).sanitized() },
                            "-1%" to { draft = draft.copy(enabled = true, scaleY = draft.scaleY - 0.01f).sanitized() },
                            "+1%" to { draft = draft.copy(enabled = true, scaleY = draft.scaleY + 0.01f).sanitized() },
                            "+5%" to { draft = draft.copy(enabled = true, scaleY = draft.scaleY + 0.05f).sanitized() }
                        )
                    )

                    Text(
                        "Margin Area Game / Notch (px): Kiri ${draft.insetLeft} • Atas ${draft.insetTop} • Kanan ${draft.insetRight} • Bawah ${draft.insetBottom}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                val ins = onDetectNotchInsets()
                                if (ins.size >= 4) {
                                    draft = draft.copy(
                                        enabled = true,
                                        insetLeft = ins[0],
                                        insetTop = ins[1],
                                        insetRight = ins[2],
                                        insetBottom = ins[3]
                                    ).sanitized()
                                }
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Text("🔍 Deteksi Notch/Bar", style = MaterialTheme.typography.labelSmall)
                        }
                        Button(
                            onClick = {
                                onSave(draft.sanitized())
                                onLaunchVisualCalibration()
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Text("📐 Pilih Area Game di Layar", style = MaterialTheme.typography.labelSmall)
                        }
                        OutlinedButton(
                            onClick = { draft = DeviceScreenCalibration() },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Text("Reset", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = onDismiss, modifier = Modifier.weight(1f)) { Text("Batal") }
                Button(
                    onClick = { onSave(draft.sanitized()) },
                    modifier = Modifier.weight(1.4f)
                ) { Text("Simpan Kalibrasi") }
            }
        }
    }
}

@Composable
private fun PlayerCalStepperRow(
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
