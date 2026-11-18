package com.fitnessrider.ui.editor

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.fitnessrider.audio.SoundEffectPlayer
import com.fitnessrider.model.SoundEffectCategory
import com.fitnessrider.model.SoundEffectLibrary
import com.fitnessrider.model.SoundEffectPreset
import com.fitnessrider.model.WorkoutSoundEffect
import com.fitnessrider.model.clampedSoundEffectOffsetMs
import com.fitnessrider.theme.*

@Composable
fun SoundEffectPickerDialog(
    initialEffect: WorkoutSoundEffect,
    segmentDurationMs: Int,
    onDismiss: () -> Unit,
    onSave: (WorkoutSoundEffect) -> Unit
) {
    val context = LocalContext.current
    val soundEffectPlayer = remember { SoundEffectPlayer(context) }

    var editingOffsetMs by remember {
        mutableIntStateOf(clampedSoundEffectOffsetMs(initialEffect.offsetMs, segmentDurationMs))
    }
    var selectedEffectId by remember { mutableStateOf(initialEffect.effectId) }
    var selectedCustomFileName by remember { mutableStateOf(initialEffect.customFileName) }
    var customTitle by remember {
        mutableStateOf(
            initialEffect.title.ifBlank {
                SoundEffectLibrary.preset(initialEffect.effectId)?.title ?: ""
            }
        )
    }
    var selectedCategory by remember {
        mutableStateOf<SoundEffectCategory?>(
            if (initialEffect.customFileName.isNotBlank()) SoundEffectCategory.CUSTOM else null
        )
    }
    var customFiles by remember { mutableStateOf(soundEffectPlayer.listCustomFiles()) }

    DisposableEffect(Unit) {
        onDispose {
            soundEffectPlayer.stopAll()
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            val importedName = soundEffectPlayer.importCustomFile(uri)
            if (importedName != null) {
                customFiles = soundEffectPlayer.listCustomFiles()
                selectedCategory = SoundEffectCategory.CUSTOM
                selectedEffectId = SoundEffectLibrary.CUSTOM_EFFECT_ID
                selectedCustomFileName = importedName
                val dotIdx = importedName.lastIndexOf('.')
                customTitle = if (dotIdx > 0) importedName.substring(0, dotIdx) else importedName
                soundEffectPlayer.playCustomFile(importedName)
            } else {
                Toast.makeText(context, "匯入音效失敗", Toast.LENGTH_SHORT).show()
            }
        }
    }

    val canSave = selectedCustomFileName.isNotBlank() || SoundEffectLibrary.preset(selectedEffectId) != null

    Dialog(
        onDismissRequest = {
            soundEffectPlayer.stopAll()
            onDismiss()
        },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .fillMaxHeight(0.86f),
            shape = RoundedCornerShape(16.dp),
            color = CardBackground
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(CardHeaderBackground)
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "設定課程特殊音效",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = TextPrimary
                    )
                    TextButton(onClick = {
                        soundEffectPlayer.stopAll()
                        onDismiss()
                    }) {
                        Text("取消", color = TextSecondary)
                    }
                }
                HorizontalDivider(color = CardBorder)

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = CardHeaderBackground,
                        border = BorderStroke(1.dp, CardBorder)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text("觸發時間點", fontSize = 12.sp, color = TextSecondary)
                                val sec = editingOffsetMs / 1000
                                Text(
                                    text = String.format("%02d:%02d (%d 秒)", sec / 60, sec % 60, sec),
                                    fontSize = 18.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = FontFamily.Monospace,
                                    color = AccentOrange
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf(-5000 to "-5s", -1000 to "-1s", 1000 to "+1s", 5000 to "+5s").forEach { (delta, label) ->
                                    OutlinedButton(
                                        onClick = {
                                            editingOffsetMs = clampedSoundEffectOffsetMs(editingOffsetMs + delta, segmentDurationMs)
                                        },
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                        modifier = Modifier.height(32.dp)
                                    ) {
                                        Text(label, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                    }

                    OutlinedTextField(
                        value = customTitle,
                        onValueChange = { customTitle = it },
                        label = { Text("顯示名稱 (選填)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CategoryFilterChip(
                            title = "全部音效",
                            isSelected = selectedCategory == null,
                            onClick = { selectedCategory = null }
                        )
                        SoundEffectCategory.entries.forEach { category ->
                            CategoryFilterChip(
                                title = category.localizedTitle,
                                isSelected = selectedCategory == category,
                                onClick = { selectedCategory = category }
                            )
                        }
                    }

                    val showCategories = if (selectedCategory == null) {
                        listOf(
                            SoundEffectCategory.MOTIVATION,
                            SoundEffectCategory.COUNTDOWN,
                            SoundEffectCategory.FUN
                        )
                    } else {
                        listOf(selectedCategory!!).filter { it != SoundEffectCategory.CUSTOM }
                    }

                    showCategories.forEach { category ->
                        Text(
                            text = category.localizedTitle,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = TextSecondary
                        )
                        val presets = SoundEffectLibrary.presets(category)
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            presets.chunked(2).forEach { rowPresets ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    rowPresets.forEach { preset ->
                                        val isSelected = selectedCustomFileName.isBlank() && selectedEffectId == preset.id
                                        PresetPickerCard(
                                            preset = preset,
                                            isSelected = isSelected,
                                            onSelect = {
                                                selectedEffectId = preset.id
                                                selectedCustomFileName = ""
                                                customTitle = preset.title
                                            },
                                            onPreview = { soundEffectPlayer.playPreset(preset.id) },
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                    if (rowPresets.size == 1) {
                                        Spacer(modifier = Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    }

                    if (selectedCategory == null || selectedCategory == SoundEffectCategory.CUSTOM) {
                        HorizontalDivider(color = CardBorder)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "自訂匯入音效 (${customFiles.size})",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                color = TextSecondary
                            )
                            Button(
                                onClick = { importLauncher.launch(arrayOf("audio/*")) },
                                colors = ButtonDefaults.buttonColors(containerColor = TopBarGreen),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("匯入音檔", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }

                        if (customFiles.isEmpty()) {
                            Text(
                                text = "尚未匯入自訂音檔，可點擊右上角「匯入音檔」選取 MP3、M4A 或 WAV 檔。",
                                fontSize = 12.sp,
                                color = TextMuted
                            )
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                customFiles.forEach { fileName ->
                                    val isSelected = selectedCustomFileName == fileName
                                    val dotIdx = fileName.lastIndexOf('.')
                                    val cleanName = if (dotIdx > 0) fileName.substring(0, dotIdx) else fileName
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = if (isSelected) TopBarGreen.copy(alpha = 0.12f) else CardHeaderBackground,
                                        border = BorderStroke(
                                            1.dp,
                                            if (isSelected) TopBarGreenDark else CardBorder
                                        ),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                selectedEffectId = SoundEffectLibrary.CUSTOM_EFFECT_ID
                                                selectedCustomFileName = fileName
                                                customTitle = cleanName
                                            }
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text("🔊", fontSize = 18.sp)
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(cleanName, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
                                                Text(fileName, fontSize = 11.sp, color = TextSecondary)
                                            }
                                            IconButton(
                                                onClick = { soundEffectPlayer.playCustomFile(fileName) },
                                                modifier = Modifier.size(32.dp)
                                            ) {
                                                Icon(Icons.Default.PlayArrow, contentDescription = "試聽", tint = AccentOrange)
                                            }
                                            IconButton(
                                                onClick = {
                                                    soundEffectPlayer.deleteCustomFile(fileName)
                                                    customFiles = soundEffectPlayer.listCustomFiles()
                                                    if (selectedCustomFileName == fileName) {
                                                        selectedCustomFileName = ""
                                                        selectedEffectId = SoundEffectLibrary.DEFAULT_EFFECT_ID
                                                        customTitle = SoundEffectLibrary.preset(SoundEffectLibrary.DEFAULT_EFFECT_ID)?.title ?: ""
                                                    }
                                                },
                                                modifier = Modifier.size(32.dp)
                                            ) {
                                                Icon(Icons.Default.Delete, contentDescription = "刪除音檔", tint = AccentRed, modifier = Modifier.size(18.dp))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                HorizontalDivider(color = CardBorder)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(onClick = {
                        if (selectedCustomFileName.isNotBlank()) {
                            soundEffectPlayer.playCustomFile(selectedCustomFileName)
                        } else {
                            soundEffectPlayer.playPreset(selectedEffectId)
                        }
                    }) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("試聽")
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Button(
                        enabled = canSave,
                        colors = ButtonDefaults.buttonColors(containerColor = TopBarGreen),
                        onClick = {
                            soundEffectPlayer.stopAll()
                            onSave(
                                initialEffect.copy(
                                    offsetMs = editingOffsetMs,
                                    effectId = if (selectedCustomFileName.isNotBlank()) SoundEffectLibrary.CUSTOM_EFFECT_ID else selectedEffectId,
                                    title = customTitle.trim(),
                                    customFileName = selectedCustomFileName
                                )
                            )
                        }
                    ) {
                        Text("儲存音效", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
private fun CategoryFilterChip(
    title: String,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = if (isSelected) TopBarGreenDark else CardHeaderBackground,
        border = BorderStroke(1.dp, if (isSelected) TopBarGreenDark else CardBorder),
        modifier = Modifier
            .clip(RoundedCornerShape(20.dp))
            .clickable(onClick = onClick)
    ) {
        Text(
            text = title,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            color = if (isSelected) Color.White else TextPrimary,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
        )
    }
}

@Composable
private fun PresetPickerCard(
    preset: SoundEffectPreset,
    isSelected: Boolean,
    onSelect: () -> Unit,
    onPreview: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (isSelected) AccentOrange.copy(alpha = 0.12f) else CardHeaderBackground,
        border = BorderStroke(1.dp, if (isSelected) AccentOrange else CardBorder),
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onSelect)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(preset.emoji, fontSize = 20.sp)
            Spacer(modifier = Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(preset.title, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = TextPrimary, maxLines = 1)
                val subtitle = if (preset.scenarioHint.isNotBlank()) {
                    String.format("%.1fs • %s", preset.durationHintMs / 1000.0, preset.scenarioHint)
                } else {
                    String.format("%.1fs", preset.durationHintMs / 1000.0)
                }
                Text(
                    text = subtitle,
                    fontSize = 11.sp,
                    color = TextSecondary,
                    maxLines = 1
                )
            }
            if (isSelected) {
                Icon(
                    Icons.Default.CheckCircle,
                    contentDescription = null,
                    tint = AccentOrange,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(2.dp))
            }
            IconButton(
                onClick = onPreview,
                modifier = Modifier
                    .size(28.dp)
                    .background(CardBackground, CircleShape)
            ) {
                Icon(
                    Icons.Default.PlayArrow,
                    contentDescription = "試聽",
                    tint = TopBarGreenDark,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}
