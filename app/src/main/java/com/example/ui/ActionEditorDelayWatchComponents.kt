package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.CropFree
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.Action
import com.example.data.ActionKind
import com.example.data.ClickAction
import com.example.data.DelayWatchAfterMatch
import com.example.data.DelayWatchConditionType
import com.example.data.DelayWatchConfig
import com.example.data.DelayWatchRule
import com.example.data.DelayWatchSupport
import com.example.data.ImageAsset
import com.example.data.ImageMatchMode
import com.example.data.MacroBranch
import com.example.data.Region
import com.example.data.VariableCompareOp
import com.example.data.VariableScope
import com.example.data.WaitAction
import com.example.data.create
import com.example.data.kind
import com.example.data.newId
import com.example.data.summary
import kotlin.math.roundToInt

private val DELAY_WATCH_CHILD_KINDS = listOf(
    ActionKind.CLICK,
    ActionKind.LONG_PRESS,
    ActionKind.SWIPE,
    ActionKind.WAIT,
    ActionKind.IMAGE,
    ActionKind.TEXT,
    ActionKind.COLOR,
    ActionKind.VARIABLE,
    ActionKind.CHECK_VARIABLE,
    ActionKind.NOTIFY,
    ActionKind.GOTO_BRANCH,
    ActionKind.JUMP,
    ActionKind.LAUNCH_APP,
    ActionKind.EXIT_APP,
    ActionKind.RUN_MACRO,
    ActionKind.RESTART,
    ActionKind.STOP
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DelayWatchEditorCard(
    action: Action,
    config: DelayWatchConfig,
    branches: List<MacroBranch>,
    images: List<ImageAsset>,
    imageFolders: List<String>,
    knownVariableNames: List<String>,
    screenW: Int,
    screenH: Int,
    onUpdateConfig: (DelayWatchConfig) -> Unit,
    onQuickSetDelayMs: (Long) -> Unit,
    onLaunchCropForRule: (updatedConfig: DelayWatchConfig, ruleId: String) -> Unit,
    onPickRegionForRule: (updatedConfig: DelayWatchConfig, ruleId: String) -> Unit,
    onPickChildTargetOnScreen: (updatedConfig: DelayWatchConfig, childActionId: String) -> Unit,
    onEditChildAction: (updatedConfig: DelayWatchConfig, childAction: Action) -> Unit
) {
    val accent = Color(0xFF8B5CF6)
    val configuredDelayMs = DelayWatchSupport.configuredDelayMs(action)
    val delayLabel = if (action is WaitAction) "Durasi Tunggu" else "Jeda Sesudah Aksi"
    val defaultImage = images.firstOrNull()?.name.orEmpty()

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = accent.copy(alpha = if (config.enabled) 0.11f else 0.04f),
        border = BorderStroke(
            width = if (config.enabled) 1.5.dp else 1.dp,
            color = accent.copy(alpha = if (config.enabled) 0.55f else 0.25f)
        )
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
                Row(
                    modifier = Modifier.weight(1f).padding(end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        Icons.Filled.Schedule,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(20.dp)
                    )
                    Column {
                        Text(
                            "⏱️ Pantau Selama Jeda (Gambar / Variabel)",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = accent
                        )
                        Text(
                            if (!config.enabled) {
                                "Cari gambar atau variabel di tengah jeda antar aksi lalu jalankan aksi khusus saat muncul"
                            } else {
                                val actCnt = config.activeRules().size
                                "$delayLabel: ${DelayWatchSupport.formatDurationShort(configuredDelayMs)} • $actCnt kondisi aktif"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Switch(
                    checked = config.enabled,
                    onCheckedChange = { on ->
                        val nextRules = if (on && config.rules.isEmpty()) {
                            listOf(
                                DelayWatchRule(
                                    conditionType = DelayWatchConditionType.IMAGE,
                                    imageName = defaultImage,
                                    clickOnFound = true,
                                    afterMatch = DelayWatchAfterMatch.END_DELAY_CONTINUE
                                )
                            )
                        } else {
                            config.rules
                        }
                        onUpdateConfig(config.copy(enabled = on, rules = nextRules))
                    }
                )
            }

            if (config.enabled) {
                // Quick delay duration helper if user has 0ms or wants quick 5s/10s/30s/60s presets
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (configuredDelayMs <= 0L) Color(0xFFF59E0B).copy(alpha = 0.14f)
                    else MaterialTheme.colorScheme.surface.copy(alpha = 0.55f),
                    border = BorderStroke(
                        1.dp,
                        if (configuredDelayMs <= 0L) Color(0xFFF59E0B).copy(alpha = 0.55f)
                        else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                    )
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            if (configuredDelayMs <= 0L) {
                                "⚠ $delayLabel masih 0 ms — pilih atau ketik durasi jeda agar pemantauan berjalan:"
                            } else {
                                "Durasi jeda yang dipantau: ${DelayWatchSupport.formatDurationShort(configuredDelayMs)} (${configuredDelayMs} ms)"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = if (configuredDelayMs <= 0L) Color(0xFFF59E0B) else MaterialTheme.colorScheme.onSurface
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(3_000L to "3d", 5_000L to "5d", 10_000L to "10d", 30_000L to "30d", 60_000L to "60d").forEach { (ms, lbl) ->
                                FilterChip(
                                    selected = configuredDelayMs == ms,
                                    onClick = { onQuickSetDelayMs(ms) },
                                    label = { Text(lbl, style = MaterialTheme.typography.labelSmall) }
                                )
                            }
                        }
                    }
                }

                // Scan interval selector
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        "Interval cek selama jeda (${config.checkIntervalMs} ms)",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(250L to "250ms (Cepat)", 400L to "400ms (Seimbang)", 800L to "800ms (Hemat)", 1500L to "1.5d").forEach { (ms, lbl) ->
                            FilterChip(
                                selected = config.checkIntervalMs == ms,
                                onClick = { onUpdateConfig(config.copy(checkIntervalMs = ms)) },
                                label = { Text(lbl, style = MaterialTheme.typography.labelSmall) }
                            )
                        }
                    }
                }

                HorizontalDivider()

                // Rules list
                config.rules.forEachIndexed { idx, rule ->
                    DelayWatchRuleCard(
                        index = idx,
                        totalRules = config.rules.size,
                        rule = rule,
                        branches = branches,
                        images = images,
                        imageFolders = imageFolders,
                        knownVariableNames = knownVariableNames,
                        screenW = screenW,
                        screenH = screenH,
                        onUpdateRule = { updatedRule ->
                            onUpdateConfig(
                                config.copy(
                                    rules = config.rules.map { if (it.id == rule.id) updatedRule else it }
                                )
                            )
                        },
                        onMoveRule = { delta ->
                            val target = (idx + delta).coerceIn(0, config.rules.lastIndex)
                            if (target != idx) {
                                val mutable = config.rules.toMutableList()
                                val item = mutable.removeAt(idx)
                                mutable.add(target, item)
                                onUpdateConfig(config.copy(rules = mutable))
                            }
                        },
                        onDeleteRule = {
                            onUpdateConfig(config.copy(rules = config.rules.filter { it.id != rule.id }))
                        },
                        onLaunchCrop = { latestRule ->
                            val nextCfg = config.copy(
                                rules = config.rules.map { if (it.id == rule.id) latestRule else it }
                            )
                            onLaunchCropForRule(nextCfg, rule.id)
                        },
                        onPickRegion = { latestRule ->
                            val nextCfg = config.copy(
                                rules = config.rules.map { if (it.id == rule.id) latestRule else it }
                            )
                            onPickRegionForRule(nextCfg, rule.id)
                        },
                        onPickChildTarget = { latestRule, childId ->
                            val nextCfg = config.copy(
                                rules = config.rules.map { if (it.id == rule.id) latestRule else it }
                            )
                            onPickChildTargetOnScreen(nextCfg, childId)
                        },
                        onEditChild = { latestRule, child ->
                            val nextCfg = config.copy(
                                rules = config.rules.map { if (it.id == rule.id) latestRule else it }
                            )
                            onEditChildAction(nextCfg, child)
                        }
                    )
                }

                // Quick Add Rule buttons
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilledTonalButton(
                        onClick = {
                            val newRule = DelayWatchRule(
                                id = newId(),
                                conditionType = DelayWatchConditionType.IMAGE,
                                imageName = defaultImage,
                                clickOnFound = true,
                                afterMatch = DelayWatchAfterMatch.END_DELAY_CONTINUE
                            )
                            onUpdateConfig(config.copy(rules = config.rules + newRule))
                        },
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("🖼️ Pantau Gambar", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                    }
                    FilledTonalButton(
                        onClick = {
                            val defaultVar = knownVariableNames.firstOrNull() ?: "hitung"
                            val newRule = DelayWatchRule(
                                id = newId(),
                                conditionType = DelayWatchConditionType.VARIABLE,
                                variableName = defaultVar,
                                variableOp = VariableCompareOp.GREATER_OR_EQUAL,
                                targetValue = 1.0,
                                afterMatch = DelayWatchAfterMatch.END_DELAY_CONTINUE,
                                maxTriggers = 1
                            )
                            onUpdateConfig(config.copy(rules = config.rules + newRule))
                        },
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("🔢 Pantau Variabel", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DelayWatchRuleCard(
    index: Int,
    totalRules: Int,
    rule: DelayWatchRule,
    branches: List<MacroBranch>,
    images: List<ImageAsset>,
    imageFolders: List<String>,
    knownVariableNames: List<String>,
    screenW: Int,
    screenH: Int,
    onUpdateRule: (DelayWatchRule) -> Unit,
    onMoveRule: (Int) -> Unit,
    onDeleteRule: () -> Unit,
    onLaunchCrop: (DelayWatchRule) -> Unit,
    onPickRegion: (DelayWatchRule) -> Unit,
    onPickChildTarget: (DelayWatchRule, String) -> Unit,
    onEditChild: (DelayWatchRule, Action) -> Unit
) {
    val accent = if (rule.conditionType == DelayWatchConditionType.IMAGE) Color(0xFF06B6D4) else Color(0xFFF59E0B)
    var showAddChildDialog by remember(rule.id) { mutableStateOf(false) }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
        border = BorderStroke(1.dp, accent.copy(alpha = if (rule.enabled) 0.5f else 0.2f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Header row
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "Kondisi #${index + 1} • ${rule.conditionType.label}",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = accent
                    )
                    Text(
                        rule.conditionSummary(),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (index > 0) {
                        IconButton(onClick = { onMoveRule(-1) }, modifier = Modifier.size(30.dp)) {
                            Icon(Icons.Filled.ArrowUpward, contentDescription = "Naik", modifier = Modifier.size(16.dp))
                        }
                    }
                    if (index < totalRules - 1) {
                        IconButton(onClick = { onMoveRule(1) }, modifier = Modifier.size(30.dp)) {
                            Icon(Icons.Filled.ArrowDownward, contentDescription = "Turun", modifier = Modifier.size(16.dp))
                        }
                    }
                    Switch(
                        checked = rule.enabled,
                        onCheckedChange = { onUpdateRule(rule.copy(enabled = it)) }
                    )
                    IconButton(onClick = onDeleteRule, modifier = Modifier.size(30.dp)) {
                        Icon(
                            Icons.Filled.DeleteOutline,
                            contentDescription = "Hapus Kondisi",
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            // Optional label
            OutlinedTextField(
                value = rule.label,
                onValueChange = { onUpdateRule(rule.copy(label = it.take(40))) },
                label = { Text("Label kondisi (opsional)") },
                placeholder = {
                    Text(
                        if (rule.conditionType == DelayWatchConditionType.IMAGE) "cth: Popup Iklan / Tombol Klaim"
                        else "cth: Energi Penuh / Target Gold"
                    )
                },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            // Condition Type selector (IMAGE / VARIABLE)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DelayWatchConditionType.entries.forEach { t ->
                    FilterChip(
                        selected = rule.conditionType == t,
                        onClick = {
                            val nextMax = if (t == DelayWatchConditionType.VARIABLE &&
                                rule.afterMatch == DelayWatchAfterMatch.CONTINUE_REMAINING_DELAY &&
                                rule.maxTriggers == 0
                            ) 1 else rule.maxTriggers
                            onUpdateRule(rule.copy(conditionType = t, maxTriggers = nextMax))
                        },
                        label = {
                            Text(
                                if (t == DelayWatchConditionType.IMAGE) "🖼️ Gambar" else "🔢 Variabel",
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                    )
                }
            }

            // Condition-specific inputs
            when (rule.conditionType) {
                DelayWatchConditionType.IMAGE -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Gambar yang Dicari", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                        Button(
                            onClick = { onLaunchCrop(rule) },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Icon(Icons.Filled.Crop, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Mode Crop", style = MaterialTheme.typography.labelSmall)
                        }
                    }

                    if (images.isEmpty()) {
                        Text(
                            "Belum ada gambar di pustaka. Ketuk 'Mode Crop' di atas untuk menangkap gambar.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        var folderFilter by remember(rule.id) { mutableStateOf<String?>(null) }
                        if (imageFolders.isNotEmpty()) {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                item(key = "dw_all_${rule.id}") {
                                    FilterChip(
                                        selected = folderFilter == null,
                                        onClick = { folderFilter = null },
                                        label = { Text("Semua", style = MaterialTheme.typography.labelSmall) }
                                    )
                                }
                                item(key = "dw_root_${rule.id}") {
                                    FilterChip(
                                        selected = folderFilter == "",
                                        onClick = { folderFilter = "" },
                                        label = { Text("Utama", style = MaterialTheme.typography.labelSmall) }
                                    )
                                }
                                items(imageFolders, key = { "dw_${rule.id}_$it" }) { f ->
                                    FilterChip(
                                        selected = folderFilter == f,
                                        onClick = { folderFilter = f },
                                        label = { Text("📁 $f", style = MaterialTheme.typography.labelSmall) }
                                    )
                                }
                            }
                        }
                        val filteredImages = remember(images, folderFilter) {
                            when (folderFilter) {
                                null -> images
                                "" -> images.filter { it.folder.isBlank() }
                                else -> images.filter { it.folder == folderFilter }
                            }
                        }
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(filteredImages, key = { "dw_img_${rule.id}_${it.name}" }) { asset ->
                                val selected = asset.name == rule.imageName
                                val bmp = rememberAssetThumbnail(asset.path, asset.updatedAt)
                                Column(
                                    modifier = Modifier
                                        .width(76.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .border(
                                            width = if (selected) 2.dp else 1.dp,
                                            color = if (selected) accent else MaterialTheme.colorScheme.outlineVariant,
                                            shape = RoundedCornerShape(10.dp)
                                        )
                                        .background(
                                            if (selected) accent.copy(alpha = 0.16f)
                                            else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                                        )
                                        .clickable { onUpdateRule(rule.copy(imageName = asset.name)) }
                                        .padding(5.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(52.dp)
                                            .clip(RoundedCornerShape(7.dp))
                                            .background(Color(0xFF0F172A)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        if (bmp != null) {
                                            Image(
                                                bitmap = bmp,
                                                contentDescription = asset.displayName,
                                                contentScale = ContentScale.Fit,
                                                modifier = Modifier.size(48.dp)
                                            )
                                        }
                                    }
                                    Spacer(Modifier.height(3.dp))
                                    Text(
                                        asset.displayName.removeSuffix(".png"),
                                        style = MaterialTheme.typography.labelSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }

                    // Similarity slider + match mode
                    Column {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Kemiripan Gambar", style = MaterialTheme.typography.bodySmall)
                            Text("${(rule.threshold * 100).roundToInt()}%", fontWeight = FontWeight.Bold, color = accent)
                        }
                        Slider(
                            value = rule.threshold,
                            onValueChange = { onUpdateRule(rule.copy(threshold = it)) },
                            valueRange = 0.50f..0.99f
                        )
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ImageMatchMode.entries.forEach { m ->
                            FilterChip(
                                selected = rule.matchMode == m,
                                onClick = { onUpdateRule(rule.copy(matchMode = m)) },
                                label = { Text(m.shortLabel, style = MaterialTheme.typography.labelSmall) }
                            )
                        }
                    }

                    // Click on found toggle + offsets
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Klik otomatis di gambar saat muncul", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                        Switch(
                            checked = rule.clickOnFound,
                            onCheckedChange = { onUpdateRule(rule.copy(clickOnFound = it)) }
                        )
                    }
                    if (rule.clickOnFound) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            DelayWatchSignedNumberField("Offset X (px)", rule.clickOffsetX.toString(), Modifier.weight(1f)) {
                                onUpdateRule(rule.copy(clickOffsetX = it.toIntOrNull() ?: rule.clickOffsetX))
                            }
                            DelayWatchSignedNumberField("Offset Y (px)", rule.clickOffsetY.toString(), Modifier.weight(1f)) {
                                onUpdateRule(rule.copy(clickOffsetY = it.toIntOrNull() ?: rule.clickOffsetY))
                            }
                        }
                    }

                    // Optional scan region
                    DelayWatchRegionRow(
                        label = "Batasi area pencarian gambar",
                        region = rule.region,
                        screenW = screenW,
                        screenH = screenH,
                        onToggleRegion = { on ->
                            onUpdateRule(rule.copy(region = if (on) (rule.region ?: Region(0, 0, screenW, screenH)) else null))
                        },
                        onPickOnScreen = { onPickRegion(rule) }
                    )
                }

                DelayWatchConditionType.VARIABLE -> {
                    OutlinedTextField(
                        value = rule.variableName,
                        onValueChange = { onUpdateRule(rule.copy(variableName = it.take(36))) },
                        label = { Text("Nama Variabel") },
                        placeholder = { Text("cth: hitung, gold, energi") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (knownVariableNames.isNotEmpty()) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            knownVariableNames.take(8).forEach { vName ->
                                FilterChip(
                                    selected = rule.variableName.trim().equals(vName, ignoreCase = true),
                                    onClick = { onUpdateRule(rule.copy(variableName = vName)) },
                                    label = { Text(vName, style = MaterialTheme.typography.labelSmall) }
                                )
                            }
                        }
                    }

                    // Scope
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        VariableScope.entries.forEach { sc ->
                            FilterChip(
                                selected = rule.variableScope == sc,
                                onClick = { onUpdateRule(rule.copy(variableScope = sc)) },
                                label = { Text(sc.label, style = MaterialTheme.typography.labelSmall) }
                            )
                        }
                    }

                    // Optional Live OCR -> Variable before checking
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(Modifier.weight(1f).padding(end = 8.dp)) {
                            Text("Baca angka layar (OCR) ke variabel tiap scan", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                            Text(
                                "Perbarui nilai '${rule.variableName.ifBlank { "variabel" }}' secara live dari layar selama jeda",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = rule.readOcrBeforeCheck,
                            onCheckedChange = { onUpdateRule(rule.copy(readOcrBeforeCheck = it)) }
                        )
                    }
                    if (rule.readOcrBeforeCheck) {
                        DelayWatchRegionRow(
                            label = "Area baca angka OCR di layar",
                            region = rule.region,
                            screenW = screenW,
                            screenH = screenH,
                            onToggleRegion = { on ->
                                onUpdateRule(rule.copy(region = if (on) (rule.region ?: Region(0, 0, screenW, screenH)) else null))
                            },
                            onPickOnScreen = { onPickRegion(rule) }
                        )
                    }

                    // Operator
                    Text("Syarat Perbandingan:", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        VariableCompareOp.entries.forEach { op ->
                            FilterChip(
                                selected = rule.variableOp == op,
                                onClick = { onUpdateRule(rule.copy(variableOp = op)) },
                                label = { Text(op.label, style = MaterialTheme.typography.labelSmall) }
                            )
                        }
                    }

                    // Compare to Fixed Number vs Other Variable
                    var compareToVarMode by remember(rule.id) { mutableStateOf(rule.compareToVariable.isNotBlank()) }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(
                            selected = !compareToVarMode,
                            onClick = {
                                compareToVarMode = false
                                onUpdateRule(rule.copy(compareToVariable = ""))
                            },
                            label = { Text("Bandingkan Angka Tetap", style = MaterialTheme.typography.labelSmall) }
                        )
                        FilterChip(
                            selected = compareToVarMode,
                            onClick = { compareToVarMode = true },
                            label = { Text("Bandingkan Variabel Lain", style = MaterialTheme.typography.labelSmall) }
                        )
                    }

                    if (!compareToVarMode) {
                        var numText by remember(rule.id, rule.targetValue) {
                            mutableStateOf(
                                if (rule.targetValue == rule.targetValue.toLong().toDouble()) rule.targetValue.toLong().toString()
                                else rule.targetValue.toString()
                            )
                        }
                        OutlinedTextField(
                            value = numText,
                            onValueChange = { raw ->
                                numText = raw
                                val parsed = raw.trim().replace(',', '.').toDoubleOrNull()
                                if (parsed != null) {
                                    onUpdateRule(rule.copy(targetValue = parsed))
                                }
                            },
                            label = { Text("Nilai Target Pembanding") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else {
                        OutlinedTextField(
                            value = rule.compareToVariable,
                            onValueChange = { onUpdateRule(rule.copy(compareToVariable = it.take(36))) },
                            label = { Text("Nama Variabel Pembanding") },
                            placeholder = { Text("cth: batas_maks") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }

            HorizontalDivider()

            // Actions executed when matched
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    "Aksi Saat Muncul / Cocok (${rule.onMatchActions.size})",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF10B981)
                )
                if (rule.onMatchActions.isEmpty()) {
                    Text(
                        if (rule.conditionType == DelayWatchConditionType.IMAGE && rule.clickOnFound) {
                            "Belum ada aksi tambahan (hanya klik otomatis pada gambar)."
                        } else {
                            "Tambahkan aksi yang akan dijalankan saat kondisi ini muncul (mis. Klik, Swipe, Atur Variabel, Notifikasi)."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    rule.onMatchActions.forEachIndexed { cIdx, child ->
                        Surface(
                            shape = RoundedCornerShape(9.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onEditChild(rule, child) }
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        "${cIdx + 1}. ${child.kind.label}",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        child.summary(),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                if (isPositionableAction(child)) {
                                    IconButton(
                                        onClick = { onPickChildTarget(rule, child.id) },
                                        modifier = Modifier.size(30.dp)
                                    ) {
                                        Icon(
                                            Icons.Filled.MyLocation,
                                            contentDescription = "Atur Posisi di Layar",
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                                IconButton(
                                    onClick = { onEditChild(rule, child) },
                                    modifier = Modifier.size(30.dp)
                                ) {
                                    Icon(
                                        Icons.Filled.Edit,
                                        contentDescription = "Edit Aksi",
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        onUpdateRule(rule.copy(onMatchActions = rule.onMatchActions.filter { it.id != child.id }))
                                    },
                                    modifier = Modifier.size(30.dp)
                                ) {
                                    Icon(
                                        Icons.Filled.DeleteOutline,
                                        contentDescription = "Hapus Aksi",
                                        tint = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilledTonalButton(
                        onClick = {
                            val newClick = ClickAction(x = screenW / 2, y = screenH / 2, delayAfterMs = 250L)
                            val updatedRule = rule.copy(onMatchActions = rule.onMatchActions + newClick)
                            onUpdateRule(updatedRule)
                            onPickChildTarget(updatedRule, newClick.id)
                        },
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 5.dp)
                    ) {
                        Icon(Icons.Filled.MyLocation, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("+ Klik Layar", style = MaterialTheme.typography.labelSmall)
                    }
                    OutlinedButton(
                        onClick = { showAddChildDialog = true },
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 5.dp)
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("+ Tambah Aksi", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }

            HorizontalDivider()

            // After match behavior
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    "Setelah Aksi Selesai:",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    DelayWatchAfterMatch.entries.forEach { mode ->
                        FilterChip(
                            selected = rule.afterMatch == mode,
                            onClick = {
                                val nextMax = if (rule.conditionType == DelayWatchConditionType.VARIABLE &&
                                    mode == DelayWatchAfterMatch.CONTINUE_REMAINING_DELAY &&
                                    rule.maxTriggers == 0
                                ) 1 else rule.maxTriggers
                                onUpdateRule(rule.copy(afterMatch = mode, maxTriggers = nextMax))
                            },
                            label = { Text(mode.shortLabel, style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }
                Text(
                    rule.afterMatch.description,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (rule.afterMatch == DelayWatchAfterMatch.SWITCH_BRANCH ||
                    rule.afterMatch == DelayWatchAfterMatch.CALL_BRANCH_RETURN
                ) {
                    TargetBranchPickerRow(
                        title = if (rule.afterMatch == DelayWatchAfterMatch.CALL_BRANCH_RETURN) {
                            "Cabang Tujuan (Singgah → Lanjut Sisa Jeda):"
                        } else {
                            "Cabang Tujuan (Pindah Permanen):"
                        },
                        branches = branches,
                        selectedBranchId = rule.targetBranchId,
                        onSelect = { id, name ->
                            onUpdateRule(rule.copy(targetBranchId = id, targetBranchName = name))
                        }
                    )
                }

                if (rule.afterMatch == DelayWatchAfterMatch.CONTINUE_REMAINING_DELAY ||
                    rule.afterMatch == DelayWatchAfterMatch.CALL_BRANCH_RETURN ||
                    rule.afterMatch == DelayWatchAfterMatch.RESET_DELAY
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DelayWatchPositiveNumberField(
                            label = "Cooldown picu (ms)",
                            value = rule.cooldownMs.toString(),
                            modifier = Modifier.weight(1f)
                        ) {
                            onUpdateRule(rule.copy(cooldownMs = (it.toLongOrNull() ?: rule.cooldownMs).coerceAtLeast(0L)))
                        }
                        DelayWatchPositiveNumberField(
                            label = "Maks picu (0=∞)",
                            value = rule.maxTriggers.toString(),
                            modifier = Modifier.weight(1f)
                        ) {
                            onUpdateRule(rule.copy(maxTriggers = (it.toIntOrNull() ?: rule.maxTriggers).coerceIn(0, 99)))
                        }
                    }
                }
            }
        }
    }

    if (showAddChildDialog) {
        AlertDialog(
            onDismissRequest = { showAddChildDialog = false },
            title = { Text("Pilih Aksi Saat Muncul") },
            text = {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    DELAY_WATCH_CHILD_KINDS.forEach { k ->
                        FilterChip(
                            selected = false,
                            onClick = {
                                val created = k.create(screenW, screenH, imageName = images.firstOrNull()?.name.orEmpty())
                                val updatedRule = rule.copy(onMatchActions = rule.onMatchActions + created)
                                onUpdateRule(updatedRule)
                                showAddChildDialog = false
                                if (k != ActionKind.STOP && k != ActionKind.RESTART) {
                                    onEditChild(updatedRule, created)
                                }
                            },
                            label = { Text(k.label, style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showAddChildDialog = false }) { Text("Tutup") }
            }
        )
    }
}

@Composable
private fun DelayWatchRegionRow(
    label: String,
    region: Region?,
    screenW: Int,
    screenH: Int,
    onToggleRegion: (Boolean) -> Unit,
    onPickOnScreen: () -> Unit
) {
    val enabled = region != null
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                Text(
                    if (region != null) "Area: (${region.left},${region.top}) – (${region.right},${region.bottom})"
                    else "Seluruh layar (${screenW}×${screenH})",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(checked = enabled, onCheckedChange = onToggleRegion)
        }
        if (enabled) {
            FilledTonalButton(
                onClick = onPickOnScreen,
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
            ) {
                Icon(Icons.Filled.CropFree, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("📐 Pilih Area di Layar", style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

@Composable
private fun DelayWatchPositiveNumberField(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    onChange: (String) -> Unit
) {
    var text by remember(label, value) { mutableStateOf(value) }
    OutlinedTextField(
        value = text,
        onValueChange = { raw ->
            val filtered = raw.filter { it.isDigit() }
            text = filtered
            onChange(filtered)
        },
        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = modifier
    )
}

@Composable
private fun DelayWatchSignedNumberField(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    onChange: (String) -> Unit
) {
    var text by remember(label, value) { mutableStateOf(value) }
    OutlinedTextField(
        value = text,
        onValueChange = { raw ->
            val filtered = raw.filterIndexed { i, c -> c.isDigit() || (c == '-' && i == 0) }
            text = filtered
            onChange(filtered)
        },
        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = modifier
    )
}
