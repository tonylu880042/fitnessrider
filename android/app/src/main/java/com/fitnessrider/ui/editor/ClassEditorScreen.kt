package com.fitnessrider.ui.editor

import com.fitnessrider.audio.PLAYBACK_RATE_RANGE
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.fitnessrider.audio.SoundEffectPlayer
import com.fitnessrider.audio.WaveformAnalyzer
import com.fitnessrider.data.ClassRepository
import com.fitnessrider.data.MusicSource
import com.fitnessrider.model.*
import com.fitnessrider.theme.*
import com.fitnessrider.ui.components.HandPositionBadge
import com.fitnessrider.ui.components.TopNavBar
import com.fitnessrider.ui.components.WaveformCanvas
import com.fitnessrider.ui.musiclibrary.MusicLibraryScreen
import com.fitnessrider.ui.musiclibrary.StreamingDurationFields
import com.fitnessrider.ui.musiclibrary.streamingDurationMsFromInput
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.UUID
import kotlin.math.roundToInt

internal data class ImportedTrackInfo(
    val fileName: String,
    val durationMs: Int,
    val bpm: Double,
    val displayTitle: String? = null
)

internal fun resolveUniqueMusicFileName(desiredName: String, existingNames: Set<String>): String {
    if (!existingNames.contains(desiredName)) return desiredName
    val dotIndex = desiredName.lastIndexOf('.')
    val base = if (dotIndex > 0) desiredName.substring(0, dotIndex) else desiredName
    val ext = if (dotIndex > 0) desiredName.substring(dotIndex) else ""
    var suffix = 1
    var candidate: String
    do {
        candidate = "${base}_$suffix$ext"
        suffix++
    } while (existingNames.contains(candidate))
    return candidate
}

internal fun musicTitleFromFileName(fileName: String): String {
    val dotIndex = fileName.lastIndexOf('.')
    return if (dotIndex > 0) fileName.substring(0, dotIndex) else fileName
}

internal fun buildSegmentsForImportedTracks(
    tracks: List<ImportedTrackInfo>,
    classId: String,
    startOrderIndex: Int
): List<WorkoutSegment> {
    return tracks.mapIndexed { index, track ->
        WorkoutSegment(
            id = UUID.randomUUID().toString(),
            classId = classId,
            orderIndex = startOrderIndex + index,
            title = track.displayTitle ?: musicTitleFromFileName(track.fileName),
            musicFileName = track.fileName,
            durationMs = if (track.durationMs > 0) track.durationMs else 300_000,
            baseBpm = if (track.bpm > 0) track.bpm else 128.0,
            cues = listOf(
                WorkoutCue(
                    id = UUID.randomUUID().toString(),
                    offsetMs = 0,
                    posture = PostureType.SEATED_FLAT,
                    targetRpm = 85,
                    resistanceLevel = "LEVEL 4",
                    message = "坐姿平路巡航"
                )
            )
        )
    }
}

internal fun segmentWithAnalyzedTrack(segment: WorkoutSegment, durationMs: Int, bpm: Double): WorkoutSegment {
    if (isStreamingSegment(segment)) return segment
    if (durationMs == 300_000 && bpm == 128.0) return segment
    val needsBpmUpdate = segment.baseBpm == 128.0 && bpm != 128.0
    val needsDurationUpdate = durationMs > 0 && durationMs != segment.durationMs
    if (!needsBpmUpdate && !needsDurationUpdate) return segment
    return segment.copy(
        baseBpm = if (needsBpmUpdate) bpm else segment.baseBpm,
        durationMs = if (needsDurationUpdate) durationMs else segment.durationMs
    )
}

internal fun reindexedSegments(segments: List<WorkoutSegment>): List<WorkoutSegment> =
    segments.mapIndexed { index, seg -> seg.copy(orderIndex = index) }

internal fun segmentsAfterMove(segments: List<WorkoutSegment>, index: Int, offset: Int): List<WorkoutSegment> {
    val target = index + offset
    if (index !in segments.indices || target !in segments.indices) return segments
    val mutable = segments.toMutableList()
    val moved = mutable.removeAt(index)
    mutable.add(target, moved)
    return reindexedSegments(mutable)
}

internal fun segmentsAfterRemoval(segments: List<WorkoutSegment>, index: Int): List<WorkoutSegment> {
    if (index !in segments.indices) return segments
    val mutable = segments.toMutableList()
    mutable.removeAt(index)
    return reindexedSegments(mutable)
}

internal fun selectedIndexAfterMove(selectedIndex: Int, movedFromIndex: Int, movedToIndex: Int): Int {
    return when (selectedIndex) {
        movedFromIndex -> movedToIndex
        movedToIndex -> movedFromIndex
        else -> selectedIndex
    }
}

internal fun renamedSegmentTitle(original: String, input: String): String {
    val trimmed = input.trim()
    return if (trimmed.isEmpty()) original else trimmed
}

internal fun selectedIndexAfterRemoval(selectedIndex: Int, removedIndex: Int, newSize: Int): Int {
    val shifted = if (selectedIndex > removedIndex) selectedIndex - 1 else selectedIndex
    return shifted.coerceIn(0, (newSize - 1).coerceAtLeast(0))
}

@Composable
fun ClassEditorScreen(
    initialClass: WorkoutClass,
    onSave: (WorkoutClass) -> Unit,
    onCancel: () -> Unit
) {
    val context = LocalContext.current
    val repository = remember { ClassRepository(context) }
    val previewSfxPlayer = remember { SoundEffectPlayer(context) }
    val previewPlayer = remember {
        ExoPlayer.Builder(context).build().apply {
            repeatMode = Player.REPEAT_MODE_OFF
        }
    }
    LaunchedEffect(previewSfxPlayer, previewPlayer) {
        previewSfxPlayer.onDuckingChanged = { isDucking ->
            previewPlayer.volume = if (isDucking) 0.22f else 1.0f
        }
    }
    DisposableEffect(previewPlayer, previewSfxPlayer) {
        onDispose {
            previewSfxPlayer.stopAll()
            previewPlayer.release()
        }
    }

    var workoutClass by remember { mutableStateOf(initialClass) }
    var selectedSegmentIndex by remember { mutableStateOf(0) }
    var isEditingCueDialogVisible by remember { mutableStateOf(false) }
    var currentEditingCue by remember { mutableStateOf<WorkoutCue?>(null) }
    var currentEditingSoundEffect by remember { mutableStateOf<WorkoutSoundEffect?>(null) }
    var timelineTabIndex by remember { mutableIntStateOf(0) }
    var isBpmDialogVisible by remember { mutableStateOf(false) }
    var segmentPendingDeleteIndex by remember { mutableStateOf<Int?>(null) }
    var segmentPendingRenameIndex by remember { mutableStateOf<Int?>(null) }
    var isStreamingDurationDialogVisible by remember { mutableStateOf(false) }
    var renameInput by remember { mutableStateOf(TextFieldValue("")) }
    var isPlaylistDialogVisible by remember { mutableStateOf(false) }
    var playlistInput by remember { mutableStateOf("") }

    var waveformSamples by remember { mutableStateOf(FloatArray(0)) }
    var previewPlayheadMs by remember { mutableStateOf(0) }
    var isPreviewPlaying by remember { mutableStateOf(false) }
    var previewLastSfxOffsetMs by remember { mutableIntStateOf(-1) }
    val previewTriggeredSfxIds = remember { mutableStateListOf<String>() }

    val coroutineScope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val activeSegment = if (workoutClass.segments.isNotEmpty() && selectedSegmentIndex in workoutClass.segments.indices) {
        workoutClass.segments[selectedSegmentIndex]
    } else null

    var isMusicLibraryVisible by remember { mutableStateOf(false) }

    fun appendSegmentsFromLibrary(newSegments: List<WorkoutSegment>) {
        if (newSegments.isEmpty()) return
        workoutClass = workoutClass.copy(segments = workoutClass.segments + newSegments).withRecalculatedTotals()
        selectedSegmentIndex = workoutClass.segments.size - 1
    }

    var repairProgress by remember { mutableStateOf<Pair<Int, Int>?>(null) }

    LaunchedEffect(Unit) {
        val analyzer = WaveformAnalyzer.getInstance(context)
        val targets = initialClass.segments.filterNot(::isStreamingSegment)
        targets.forEachIndexed { position, original ->
            repairProgress = (position + 1) to targets.size
            val result = analyzer.analyzeWaveform(original.musicFileName)
            val index = workoutClass.segments.indexOfFirst { it.id == original.id }
            if (index >= 0) {
                val current = workoutClass.segments[index]
                val updated = segmentWithAnalyzedTrack(current, result.durationMs, result.bpm)
                if (updated != current) {
                    val updatedSegs = workoutClass.segments.toMutableList().also { it[index] = updated }
                    workoutClass = workoutClass.copy(segments = updatedSegs).withRecalculatedTotals()
                    repository.updateSegmentTrack(
                        current.id,
                        updated.durationMs,
                        updated.baseBpm.takeIf { it != current.baseBpm }
                    )
                }
            }
        }
        repairProgress = null
    }

    LaunchedEffect(activeSegment?.id, activeSegment?.musicFileName) {
        previewSfxPlayer.stopAll()
        previewTriggeredSfxIds.clear()
        previewLastSfxOffsetMs = -1
        if (activeSegment != null) {
            previewPlayheadMs = 0
            isPreviewPlaying = false
            previewPlayer.pause()
            if (isStreamingSegment(activeSegment)) {
                previewPlayer.clearMediaItems()
                waveformSamples = FloatArray(0)
                return@LaunchedEffect
            }
            if (MusicSource.exists(context, repository, activeSegment.musicFileName)
            ) {
                previewPlayer.setMediaItem(MediaItem.fromUri(MusicSource.resolveUri(repository, activeSegment.musicFileName)))
                previewPlayer.prepare()
            }
            val analyzer = WaveformAnalyzer.getInstance(context)
            val result = analyzer.analyzeWaveform(activeSegment.musicFileName)
            waveformSamples = result.samples
            val updatedSeg = segmentWithAnalyzedTrack(activeSegment, result.durationMs, result.bpm)
            if (updatedSeg != activeSegment) {
                val updatedSegs = workoutClass.segments.toMutableList().also { it[selectedSegmentIndex] = updatedSeg }
                workoutClass = workoutClass.copy(segments = updatedSegs).withRecalculatedTotals()
            }
        } else {
            waveformSamples = FloatArray(0)
            previewPlayer.stop()
        }
    }

    LaunchedEffect(isPreviewPlaying, activeSegment?.id, activeSegment?.playbackRate) {
        if (activeSegment != null) {
            if (isPreviewPlaying) {
                previewPlayer.playbackParameters = PlaybackParameters(activeSegment.playbackRate.toFloat())
                previewPlayer.seekTo(previewPlayheadMs.toLong())
                previewPlayer.play()
                previewTriggeredSfxIds.clear()
                previewLastSfxOffsetMs = if (previewPlayheadMs <= 0) -1 else previewPlayheadMs
                while (isActive && isPreviewPlaying) {
                    delay(50)
                    val currentSeg = workoutClass.segments.getOrNull(selectedSegmentIndex) ?: activeSegment
                    val pos = if (isStreamingSegment(currentSeg)) {
                        previewPlayheadMs + (50 * currentSeg.playbackRate).toInt()
                    } else {
                        previewPlayer.currentPosition.toInt()
                    }
                    if ((!isStreamingSegment(currentSeg) && previewPlayer.playbackState == Player.STATE_ENDED) || pos >= currentSeg.durationMs) {
                        previewPlayheadMs = 0
                        isPreviewPlaying = false
                        previewPlayer.pause()
                        previewPlayer.seekTo(0)
                        previewSfxPlayer.stopAll()
                        previewTriggeredSfxIds.clear()
                        previewLastSfxOffsetMs = -1
                    } else {
                        previewPlayheadMs = pos
                        val matches = triggeredSoundEffects(
                            effects = currentSeg.soundEffects,
                            previousOffsetMs = previewLastSfxOffsetMs,
                            currentOffsetMs = pos,
                            triggeredIds = previewTriggeredSfxIds.toSet()
                        )
                        previewLastSfxOffsetMs = pos
                        for (effect in matches) {
                            previewTriggeredSfxIds.add(effect.id)
                            previewSfxPlayer.play(effect)
                        }
                    }
                }
            } else {
                previewPlayer.pause()
                previewSfxPlayer.stopAll()
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(CanvasWhite)
    ) {
        TopNavBar(
            title = "",
            leading = {
                TextButton(onClick = {
                    previewPlayer.stop()
                    onCancel()
                }) {
                    Text(text = "取消", color = Color.White, fontSize = 16.sp)
                }
            },
            trailing = {
                TextButton(onClick = {
                    previewPlayer.stop()
                    onSave(workoutClass.withRecalculatedTotals())
                }) {
                    Text(text = "儲存", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                }
            },
            centerContent = {
                TextField(
                    value = workoutClass.title,
                    onValueChange = { workoutClass = workoutClass.copy(title = it) },
                    singleLine = true,
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = Color.Transparent,
                        unfocusedContainerColor = Color.Transparent,
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White,
                        cursorColor = Color.White
                    ),
                    textStyle = LocalTextStyle.current.copy(
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                    )
                )
            }
        )

        Text(
            text = repairProgress?.let { (done, total) -> "正在讀取曲目長度 $done/$total" } ?: " ",
            fontSize = 12.sp,
            color = TextSecondary,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable {
                    playlistInput = workoutClass.streamingPlaylistUrl
                    isPlaylistDialogVisible = true
                }
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Default.Link, contentDescription = null, tint = TopBarGreenDark, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text(text = "串流歌單連結", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
            Spacer(modifier = Modifier.width(12.dp))
            Text(
                text = workoutClass.streamingPlaylistUrl.ifEmpty { "未設定" },
                fontSize = 13.sp,
                color = TextSecondary,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(CardHeaderBackground)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(text = "⏱ 總時長: ${workoutClass.formattedDuration}", fontSize = 13.sp, color = TextSecondary)
            Spacer(modifier = Modifier.width(16.dp))
            Text(text = "🔥 預估消耗: ${workoutClass.estimatedCalories.toInt()} kcal", fontSize = 13.sp, color = TextSecondary)
            Spacer(modifier = Modifier.weight(1f))
            Button(
                onClick = { isMusicLibraryVisible = true },
                colors = ButtonDefaults.buttonColors(
                    containerColor = TopBarGreen.copy(alpha = 0.15f),
                    contentColor = TopBarGreenDark
                ),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                shape = RoundedCornerShape(6.dp)
            ) {
                Icon(Icons.Default.AudioFile, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text(text = "匯入音樂檔", fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
        }

        HorizontalDivider(color = CardBorder)

        LazyRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            itemsIndexed(workoutClass.segments) { index, segment ->
                val isSelected = index == selectedSegmentIndex
                Column(
                    modifier = Modifier
                        .width(170.dp)
                        .height(136.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (isSelected) TopBarGreen.copy(alpha = 0.1f) else CardBackground)
                        .border(
                            if (isSelected) 2.dp else 1.dp,
                            if (isSelected) TopBarGreen else CardBorder,
                            RoundedCornerShape(10.dp)
                        )
                        .clickable { selectedSegmentIndex = index }
                        .padding(12.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "#${index + 1}",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (isSelected) Color.White else TextSecondary,
                            modifier = Modifier
                                .background(if (isSelected) TopBarGreen else CardBorder, RoundedCornerShape(4.dp))
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                        Spacer(modifier = Modifier.weight(1f))
                        Text(text = segment.formattedDuration, fontSize = 12.sp, color = TextSecondary)
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = segment.title,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = TextPrimary,
                        maxLines = 1
                    )
                    Spacer(modifier = Modifier.weight(1f))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(text = "${segment.effectiveBpm.toInt()} BPM", fontSize = 11.sp, color = TextSecondary)
                        Spacer(modifier = Modifier.weight(1f))
                        if (segment.soundEffects.isNotEmpty()) {
                            Text(
                                text = "🔊${segment.soundEffects.size}",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = AccentOrange
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                        }
                        Text(text = "${segment.cues.size} Cues", fontSize = 11.sp, color = TextSecondary)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            enabled = index > 0,
                            onClick = {
                                val moved = segmentsAfterMove(workoutClass.segments, index, -1)
                                selectedSegmentIndex = selectedIndexAfterMove(selectedSegmentIndex, index, index - 1)
                                workoutClass = workoutClass.copy(segments = moved)
                            },
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(
                                Icons.Default.KeyboardArrowUp,
                                contentDescription = "上移段落",
                                tint = if (index > 0) TextSecondary else TextMuted,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        IconButton(
                            enabled = index < workoutClass.segments.lastIndex,
                            onClick = {
                                val moved = segmentsAfterMove(workoutClass.segments, index, 1)
                                selectedSegmentIndex = selectedIndexAfterMove(selectedSegmentIndex, index, index + 1)
                                workoutClass = workoutClass.copy(segments = moved)
                            },
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(
                                Icons.Default.KeyboardArrowDown,
                                contentDescription = "下移段落",
                                tint = if (index < workoutClass.segments.lastIndex) TextSecondary else TextMuted,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        IconButton(
                            onClick = {
                                renameInput = TextFieldValue(segment.title, TextRange(0, segment.title.length))
                                segmentPendingRenameIndex = index
                            },
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(
                                Icons.Default.Edit,
                                contentDescription = "重新命名段落",
                                tint = TextSecondary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        IconButton(
                            onClick = { segmentPendingDeleteIndex = index },
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(
                                Icons.Default.Delete,
                                contentDescription = "刪除段落",
                                tint = AccentRed,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }

            item {
                Box(
                    modifier = Modifier
                        .width(130.dp)
                        .height(136.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .border(1.dp, TopBarGreen, RoundedCornerShape(10.dp))
                        .clickable {
                            isMusicLibraryVisible = true
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.Default.Add, contentDescription = null, tint = TopBarGreen)
                        Text(text = "新增段落", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = TopBarGreen)
                    }
                }
            }
        }

        HorizontalDivider(color = CardBorder)

        if (activeSegment != null) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(16.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color.White)
                        .border(1.dp, CardBorder, RoundedCornerShape(10.dp))
                        .padding(14.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = activeSegment.title,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = TextPrimary,
                            maxLines = 1,
                            modifier = Modifier
                                .weight(1f)
                                .clickable {
                                    renameInput = TextFieldValue(activeSegment.title, TextRange(0, activeSegment.title.length))
                                    segmentPendingRenameIndex = selectedSegmentIndex
                                }
                        )
                        if (isStreamingSegment(activeSegment)) {
                            TextButton(onClick = { isStreamingDurationDialogVisible = true }) {
                                Text(text = "編輯長度", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = TopBarGreenDark)
                            }
                        }
                        val curSec = previewPlayheadMs / 1000
                        val totSec = activeSegment.durationMs / 1000
                        Text(
                            text = String.format("%02d:%02d / %02d:%02d", curSec / 60, curSec % 60, totSec / 60, totSec % 60),
                            fontSize = 13.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            color = TopBarGreenDark
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Box {
                        WaveformCanvas(
                            samples = waveformSamples,
                            cues = activeSegment.cues,
                            soundEffects = activeSegment.soundEffects,
                            durationMs = activeSegment.durationMs,
                            currentOffsetMs = previewPlayheadMs,
                            onSeek = {
                                previewPlayheadMs = it
                                previewPlayer.seekTo(it.toLong())
                                previewTriggeredSfxIds.clear()
                                previewLastSfxOffsetMs = if (it <= 0) -1 else it
                            }
                        )
                        if (isStreamingSegment(activeSegment)) {
                            Text(
                                text = "串流音樂・無波形",
                                fontSize = 12.sp,
                                color = TextSecondary,
                                modifier = Modifier.align(Alignment.Center)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = { isPreviewPlaying = !isPreviewPlaying },
                            enabled = !isStreamingSegment(activeSegment),
                            modifier = Modifier
                                .size(40.dp)
                                .background(if (isStreamingSegment(activeSegment)) CardBorder else TopBarGreen, CircleShape)
                        ) {
                            Icon(
                                if (isPreviewPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                contentDescription = if (isPreviewPlaying) "暫停" else "試聽",
                                tint = Color.White,
                                modifier = Modifier.size(22.dp)
                            )
                        }

                        Spacer(modifier = Modifier.width(12.dp))

                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedButton(
                                enabled = !isStreamingSegment(activeSegment),
                                onClick = {
                                    val newRate = ((activeSegment.playbackRate - 0.02) * 100).roundToInt() / 100.0
                                    val updatedSeg = activeSegment.copy(playbackRate = newRate.coerceIn(PLAYBACK_RATE_RANGE))
                                    val updatedSegs = workoutClass.segments.toMutableList().also { it[selectedSegmentIndex] = updatedSeg }
                                    workoutClass = workoutClass.copy(segments = updatedSegs)
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                shape = RoundedCornerShape(6.dp)
                            ) {
                                Text("-2%", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }

                            Button(
                                enabled = !isStreamingSegment(activeSegment),
                                onClick = {
                                    val updatedSeg = activeSegment.copy(playbackRate = 1.0)
                                    val updatedSegs = workoutClass.segments.toMutableList().also { it[selectedSegmentIndex] = updatedSeg }
                                    workoutClass = workoutClass.copy(segments = updatedSegs)
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = TopBarGreen),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                shape = RoundedCornerShape(6.dp)
                            ) {
                                Text("100%", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }

                            OutlinedButton(
                                enabled = !isStreamingSegment(activeSegment),
                                onClick = {
                                    val newRate = ((activeSegment.playbackRate + 0.02) * 100).roundToInt() / 100.0
                                    val updatedSeg = activeSegment.copy(playbackRate = newRate.coerceIn(PLAYBACK_RATE_RANGE))
                                    val updatedSegs = workoutClass.segments.toMutableList().also { it[selectedSegmentIndex] = updatedSeg }
                                    workoutClass = workoutClass.copy(segments = updatedSegs)
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                shape = RoundedCornerShape(6.dp)
                            ) {
                                Text("+2%", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }

                        Spacer(modifier = Modifier.width(10.dp))

                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = CardBackground,
                            border = androidx.compose.foundation.BorderStroke(1.dp, CardBorder),
                            modifier = Modifier.clickable { isBpmDialogVisible = true }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Default.Speed, contentDescription = null, tint = TopBarGreenDark, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = String.format("%.0f%% (%.1f BPM)", activeSegment.playbackRate * 100, activeSegment.effectiveBpm),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = TextPrimary
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = "校正",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = TopBarGreenDark
                                )
                            }
                        }

                        Spacer(modifier = Modifier.weight(1f))

                        Button(
                            onClick = {
                                currentEditingSoundEffect = WorkoutSoundEffect(
                                    id = UUID.randomUUID().toString(),
                                    segmentId = activeSegment.id,
                                    offsetMs = previewPlayheadMs,
                                    effectId = SoundEffectLibrary.DEFAULT_EFFECT_ID,
                                    title = SoundEffectLibrary.preset(SoundEffectLibrary.DEFAULT_EFFECT_ID)?.title ?: "全場歡呼"
                                )
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = AccentOrange),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Icon(Icons.Default.MusicNote, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(text = "加入音效", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        }

                        Spacer(modifier = Modifier.width(8.dp))

                        Button(
                            onClick = {
                                val newOffset = previewPlayheadMs
                                currentEditingCue = WorkoutCue(
                                    id = UUID.randomUUID().toString(),
                                    segmentId = activeSegment.id,
                                    offsetMs = newOffset,
                                    posture = PostureType.STANDING_CLIMB,
                                    handPosition = PostureType.STANDING_CLIMB.defaultHandPosition,
                                    targetRpm = 65,
                                    resistanceLevel = "LEVEL 6",
                                    message = "起立站姿爬坡",
                                    reminders = emptyList()
                                )
                                isEditingCueDialogVisible = true
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = TopBarGreenDark),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Icon(Icons.Default.AddLocation, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(text = "標記 Cue 點", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = if (timelineTabIndex == 0) TopBarGreenDark else CardHeaderBackground,
                        border = androidx.compose.foundation.BorderStroke(
                            1.dp,
                            if (timelineTabIndex == 0) TopBarGreenDark else CardBorder
                        ),
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { timelineTabIndex = 0 }
                    ) {
                        Text(
                            text = "動作設定提示 (${activeSegment.cues.size})",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (timelineTabIndex == 0) Color.White else TextPrimary,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = if (timelineTabIndex == 1) AccentOrange else CardHeaderBackground,
                        border = androidx.compose.foundation.BorderStroke(
                            1.dp,
                            if (timelineTabIndex == 1) AccentOrange else CardBorder
                        ),
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { timelineTabIndex = 1 }
                    ) {
                        Text(
                            text = "特殊音效 (${activeSegment.soundEffects.size})",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (timelineTabIndex == 1) Color.White else TextPrimary,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                if (timelineTabIndex == 0) {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        itemsIndexed(activeSegment.cues) { _, cue ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .border(1.dp, CardBorder, RoundedCornerShape(8.dp))
                                    .background(Color.White)
                                    .clickable {
                                        currentEditingCue = cue
                                        isEditingCueDialogVisible = true
                                    }
                                    .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                HandPositionBadge(
                                    position = cue.handPosition,
                                    isCompact = true,
                                    showTitle = false
                                )
                                Spacer(modifier = Modifier.width(10.dp))

                                Column(modifier = Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            text = cue.posture.localizedName,
                                            fontSize = 15.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = TextPrimary
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            text = "${cue.targetRpm} RPM",
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = Color.White,
                                            modifier = Modifier
                                                .background(TopBarGreen, RoundedCornerShape(4.dp))
                                                .padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(text = cue.resistanceLevel, fontSize = 12.sp, color = TextSecondary)
                                    }
                                    if (cue.reminders.isNotEmpty()) {
                                        Spacer(modifier = Modifier.height(3.dp))
                                        Text(
                                            text = "💬 " + cue.reminders.joinToString(" • "),
                                            fontSize = 11.sp,
                                            color = TopBarGreenDark,
                                            maxLines = 1,
                                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                                        )
                                    }
                                    if (cue.message.isNotBlank()) {
                                        Spacer(modifier = Modifier.height(2.dp))
                                        Text(text = cue.message, fontSize = 12.sp, color = TextSecondary, maxLines = 1)
                                    }
                                }

                                val sec = cue.offsetMs / 1000
                                Text(
                                    text = String.format("%02d:%02d", sec / 60, sec % 60),
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = FontFamily.Monospace,
                                    color = TextSecondary
                                )

                                IconButton(onClick = {
                                    val updatedCues = activeSegment.cues.filter { it.id != cue.id }
                                    val updatedSeg = activeSegment.copy(cues = updatedCues)
                                    val updatedSegs = workoutClass.segments.toMutableList().also { it[selectedSegmentIndex] = updatedSeg }
                                    workoutClass = workoutClass.copy(segments = updatedSegs)
                                }) {
                                    Icon(Icons.Default.Delete, contentDescription = "刪除", tint = AccentRed, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                } else {
                    val orderedEffects = sortedSoundEffects(activeSegment.soundEffects)
                    if (orderedEffects.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(16.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "尚未設定特殊音效，請拖曳上方波形時間軸後點擊「加入音效」。",
                                fontSize = 13.sp,
                                color = TextSecondary
                            )
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            itemsIndexed(orderedEffects) { _, effect ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .border(1.dp, CardBorder, RoundedCornerShape(8.dp))
                                        .background(Color.White)
                                        .clickable { currentEditingSoundEffect = effect }
                                        .padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(36.dp)
                                            .background(AccentOrange.copy(alpha = 0.14f), CircleShape),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(soundEffectEmoji(effect.effectId), fontSize = 18.sp)
                                    }
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = soundEffectDisplayTitle(effect),
                                            fontSize = 15.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = TextPrimary
                                        )
                                        if (effect.customFileName.isNotBlank()) {
                                            Text(
                                                text = effect.customFileName,
                                                fontSize = 11.sp,
                                                color = TextSecondary,
                                                maxLines = 1
                                            )
                                        }
                                    }
                                    val sec = effect.offsetMs / 1000
                                    Text(
                                        text = String.format("%02d:%02d", sec / 60, sec % 60),
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = FontFamily.Monospace,
                                        color = AccentOrange
                                    )
                                    IconButton(onClick = { previewSfxPlayer.play(effect) }) {
                                        Icon(Icons.Default.PlayArrow, contentDescription = "試聽", tint = TopBarGreenDark)
                                    }
                                    IconButton(onClick = {
                                        val updatedEffects = activeSegment.soundEffects.filter { it.id != effect.id }
                                        val updatedSeg = activeSegment.copy(soundEffects = updatedEffects)
                                        val updatedSegs = workoutClass.segments.toMutableList().also { it[selectedSegmentIndex] = updatedSeg }
                                        workoutClass = workoutClass.copy(segments = updatedSegs)
                                    }) {
                                        Icon(Icons.Default.Delete, contentDescription = "刪除", tint = AccentRed, modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier.align(Alignment.BottomCenter)
        )
    }

    if (isEditingCueDialogVisible && currentEditingCue != null) {
        CueEditorDialog(
            cue = currentEditingCue!!,
            onDismiss = {
                isEditingCueDialogVisible = false
                currentEditingCue = null
            },
            onSave = { savedCue ->
                if (activeSegment != null) {
                    val existingIndex = activeSegment.cues.indexOfFirst { it.id == savedCue.id }
                    val updatedCues = if (existingIndex >= 0) {
                        activeSegment.cues.toMutableList().also { it[existingIndex] = savedCue }
                    } else {
                        (activeSegment.cues + savedCue).sortedBy { it.offsetMs }
                    }
                    val updatedSeg = activeSegment.copy(cues = updatedCues)
                    val updatedSegs = workoutClass.segments.toMutableList().also { it[selectedSegmentIndex] = updatedSeg }
                    workoutClass = workoutClass.copy(segments = updatedSegs)
                }
                isEditingCueDialogVisible = false
                currentEditingCue = null
            }
        )
    }

    currentEditingSoundEffect?.let { effect ->
        if (activeSegment != null) {
            SoundEffectPickerDialog(
                initialEffect = effect,
                segmentDurationMs = activeSegment.durationMs,
                onDismiss = { currentEditingSoundEffect = null },
                onSave = { savedEffect ->
                    val existingIndex = activeSegment.soundEffects.indexOfFirst { it.id == savedEffect.id }
                    val updatedList = if (existingIndex >= 0) {
                        activeSegment.soundEffects.toMutableList().also { it[existingIndex] = savedEffect }
                    } else {
                        activeSegment.soundEffects + savedEffect
                    }
                    val updatedSeg = activeSegment.copy(soundEffects = sortedSoundEffects(updatedList))
                    val updatedSegs = workoutClass.segments.toMutableList().also { it[selectedSegmentIndex] = updatedSeg }
                    workoutClass = workoutClass.copy(segments = updatedSegs)
                    timelineTabIndex = 1
                    currentEditingSoundEffect = null
                }
            )
        }
    }

    if (isBpmDialogVisible && activeSegment != null) {
        BpmCalibrationDialog(
            initialBpm = activeSegment.baseBpm,
            isAutoDetectEnabled = !isStreamingSegment(activeSegment),
            onDetectBpm = {
                if (MusicSource.exists(context, repository, activeSegment.musicFileName)) {
                    WaveformAnalyzer.getInstance(context).analyzeWaveform(activeSegment.musicFileName).bpm
                } else null
            },
            onDismiss = { isBpmDialogVisible = false },
            onSave = { newBpm ->
                val updatedSeg = activeSegment.copy(baseBpm = newBpm)
                val updatedSegs = workoutClass.segments.toMutableList().also { it[selectedSegmentIndex] = updatedSeg }
                workoutClass = workoutClass.copy(segments = updatedSegs)
                isBpmDialogVisible = false
            }
        )
    }

    if (isStreamingDurationDialogVisible && activeSegment != null) {
        StreamingDurationDialog(
            durationMs = activeSegment.durationMs,
            onDismiss = { isStreamingDurationDialogVisible = false },
            onSave = { newDurationMs ->
                val updatedSegs = workoutClass.segments.toMutableList().also {
                    it[selectedSegmentIndex] = activeSegment.copy(durationMs = newDurationMs)
                }
                workoutClass = workoutClass.copy(segments = updatedSegs).withRecalculatedTotals()
                isStreamingDurationDialogVisible = false
            }
        )
    }

    if (isMusicLibraryVisible) {
        MusicLibraryScreen(
            classId = workoutClass.id,
            startOrderIndex = workoutClass.segments.size,
            onDismiss = { isMusicLibraryVisible = false },
            onSegmentsCreated = { newSegments -> appendSegmentsFromLibrary(newSegments) },
            onImportFailed = { failedLabels ->
                coroutineScope.launch {
                    snackbarHostState.showSnackbar("匯入失敗：${failedLabels.joinToString("、")}")
                }
            }
        )
    }

    if (isPlaylistDialogVisible) {
        val normalizedPlaylistUrl = normalizedStreamingPlaylistUrl(playlistInput)
        AlertDialog(
            onDismissRequest = { isPlaylistDialogVisible = false },
            title = { Text("串流歌單連結", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = TextPrimary) },
            text = {
                OutlinedTextField(
                    value = playlistInput,
                    onValueChange = { playlistInput = it },
                    singleLine = true,
                    label = { Text("Spotify、KKBOX 的分享連結") },
                    isError = normalizedPlaylistUrl == null,
                    supportingText = {
                        Text(if (normalizedPlaylistUrl == null) "只支援 https 開頭的網址" else "留空代表清除連結")
                    }
                )
            },
            confirmButton = {
                TextButton(
                    enabled = normalizedPlaylistUrl != null,
                    onClick = {
                        if (normalizedPlaylistUrl != null) {
                            workoutClass = workoutClass.copy(streamingPlaylistUrl = normalizedPlaylistUrl)
                        }
                        isPlaylistDialogVisible = false
                    }
                ) { Text("儲存", fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { isPlaylistDialogVisible = false }) { Text("取消") }
            }
        )
    }

    segmentPendingRenameIndex?.let { idx ->
        AlertDialog(
            onDismissRequest = { segmentPendingRenameIndex = null },
            title = { Text("重新命名", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = TextPrimary) },
            text = {
                val focusRequester = remember { FocusRequester() }
                OutlinedTextField(
                    value = renameInput,
                    onValueChange = { renameInput = it },
                    singleLine = true,
                    label = { Text("段落名稱") },
                    modifier = Modifier.focusRequester(focusRequester)
                )
                LaunchedEffect(Unit) { focusRequester.requestFocus() }
            },
            confirmButton = {
                TextButton(
                    enabled = renameInput.text.isNotBlank(),
                    onClick = {
                        val target = workoutClass.segments.getOrNull(idx)
                        if (target != null) {
                            val updated = workoutClass.segments.toMutableList()
                            updated[idx] = target.copy(title = renamedSegmentTitle(target.title, renameInput.text))
                            workoutClass = workoutClass.copy(segments = updated)
                        }
                        segmentPendingRenameIndex = null
                    }
                ) { Text("儲存", fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { segmentPendingRenameIndex = null }) { Text("取消") }
            }
        )
    }

    segmentPendingDeleteIndex?.let { idx ->
        val targetTitle = workoutClass.segments.getOrNull(idx)?.title.orEmpty()
        AlertDialog(
            onDismissRequest = { segmentPendingDeleteIndex = null },
            title = { Text("刪除段落", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = TextPrimary) },
            text = {
                Text(
                    "確定要刪除「$targetTitle」嗎？段落內的動作提示會一併刪除，此動作無法復原。",
                    fontSize = 14.sp,
                    color = TextSecondary
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val newSegments = segmentsAfterRemoval(workoutClass.segments, idx)
                    selectedSegmentIndex = selectedIndexAfterRemoval(selectedSegmentIndex, idx, newSegments.size)
                    workoutClass = workoutClass.copy(segments = newSegments).withRecalculatedTotals()
                    segmentPendingDeleteIndex = null
                }) { Text("刪除", color = AccentRed, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { segmentPendingDeleteIndex = null }) { Text("取消") }
            }
        )
    }
}

@Composable
private fun StreamingDurationDialog(durationMs: Int, onDismiss: () -> Unit, onSave: (Int) -> Unit) {
    var minutesText by remember { mutableStateOf((durationMs / 60_000).toString()) }
    var secondsText by remember { mutableStateOf(((durationMs / 1000) % 60).toString()) }
    val newDurationMs = streamingDurationMsFromInput(minutesText, secondsText)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("編輯長度", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = TextPrimary) },
        text = {
            StreamingDurationFields(
                minutesText = minutesText,
                secondsText = secondsText,
                onMinutesChange = { minutesText = it },
                onSecondsChange = { secondsText = it }
            )
        },
        confirmButton = {
            TextButton(
                enabled = newDurationMs != null,
                onClick = { if (newDurationMs != null) onSave(newDurationMs) }
            ) { Text("儲存", fontWeight = FontWeight.Bold) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CueEditorDialog(
    cue: WorkoutCue,
    onDismiss: () -> Unit,
    onSave: (WorkoutCue) -> Unit
) {
    var editingCue by remember { mutableStateOf(cue) }
    var isShowingRemindersPicker by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "編輯動作提示 (Cue)",
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = TextPrimary
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                val sec = editingCue.offsetMs / 1000
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("時間點", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Text(
                        text = String.format("%02d:%02d (%d 秒)", sec / 60, sec % 60, sec),
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        color = TopBarGreenDark,
                        fontSize = 14.sp
                    )
                }

                HorizontalDivider(color = CardBorder)

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("騎乘姿勢", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        PostureType.entries.forEach { posture ->
                            val isSelected = posture == editingCue.posture
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = if (isSelected) TopBarGreenDark else CardBackground,
                                border = androidx.compose.foundation.BorderStroke(
                                    1.dp,
                                    if (isSelected) TopBarGreenDark else CardBorder
                                ),
                                modifier = Modifier.clickable {
                                    editingCue = editingCue.copy(
                                        posture = posture,
                                        handPosition = posture.defaultHandPosition
                                    )
                                }
                            ) {
                                Text(
                                    text = posture.localizedName,
                                    color = if (isSelected) Color.White else TextPrimary,
                                    fontSize = 12.sp,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }
                    Text(
                        text = editingCue.posture.trainingGoalDescription,
                        fontSize = 12.sp,
                        color = TextSecondary,
                        lineHeight = 16.sp
                    )
                }

                HorizontalDivider(color = CardBorder)

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("握把把位指引", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        HandPosition.entries.forEach { pos ->
                            val isSelected = pos == editingCue.handPosition
                            Button(
                                onClick = { editingCue = editingCue.copy(handPosition = pos) },
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (isSelected) TopBarGreenDark else CardBackground,
                                    contentColor = if (isSelected) Color.White else TextPrimary
                                ),
                                border = androidx.compose.foundation.BorderStroke(
                                    1.dp,
                                    if (isSelected) TopBarGreenDark else CardBorder
                                ),
                                shape = RoundedCornerShape(8.dp),
                                contentPadding = PaddingValues(vertical = 8.dp)
                            ) {
                                Text(pos.shortTitle, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(CardBackground, RoundedCornerShape(8.dp))
                            .border(1.dp, CardBorder, RoundedCornerShape(8.dp))
                            .padding(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        HandPositionBadge(position = editingCue.handPosition, isCompact = true)
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = editingCue.handPosition.gripDescription,
                            fontSize = 12.sp,
                            color = TextSecondary,
                            lineHeight = 16.sp
                        )
                    }
                }

                HorizontalDivider(color = CardBorder)

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("目標踏頻 (RPM)", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(
                                onClick = { if (editingCue.targetRpm > 40) editingCue = editingCue.copy(targetRpm = editingCue.targetRpm - 5) }
                            ) {
                                Text("-5", fontWeight = FontWeight.Bold, color = TopBarGreenDark)
                            }
                            Text(
                                text = "${editingCue.targetRpm}",
                                fontWeight = FontWeight.Black,
                                fontSize = 16.sp,
                                modifier = Modifier.padding(horizontal = 8.dp)
                            )
                            IconButton(
                                onClick = { if (editingCue.targetRpm < 150) editingCue = editingCue.copy(targetRpm = editingCue.targetRpm + 5) }
                            ) {
                                Text("+5", fontWeight = FontWeight.Bold, color = TopBarGreenDark)
                            }
                        }
                    }

                    OutlinedTextField(
                        value = editingCue.resistanceLevel,
                        onValueChange = { editingCue = editingCue.copy(resistanceLevel = it) },
                        label = { Text("建議阻力") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                HorizontalDivider(color = CardBorder)

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("教練專業口訣提示 (${editingCue.reminders.size})", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        TextButton(onClick = { isShowingRemindersPicker = true }) {
                            Text("選取口訣庫...", color = TopBarGreenDark, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        }
                    }

                    if (editingCue.reminders.isEmpty()) {
                        Text(
                            "尚未選取口訣，課堂中將預設輪播姿勢訓練目標",
                            fontSize = 12.sp,
                            color = TextSecondary
                        )
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            editingCue.reminders.forEach { reminder ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(CardBackground, RoundedCornerShape(6.dp))
                                        .padding(horizontal = 8.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        Icons.Default.FormatQuote,
                                        contentDescription = null,
                                        tint = TopBarGreenDark,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = reminder,
                                        fontSize = 12.sp,
                                        color = TextPrimary,
                                        modifier = Modifier.weight(1f)
                                    )
                                    IconButton(
                                        onClick = {
                                            editingCue = editingCue.copy(reminders = editingCue.reminders - reminder)
                                        },
                                        modifier = Modifier.size(24.dp)
                                    ) {
                                        Icon(Icons.Default.Close, contentDescription = "移除", tint = AccentRed, modifier = Modifier.size(14.dp))
                                    }
                                }
                            }
                        }
                    }
                }

                HorizontalDivider(color = CardBorder)

                OutlinedTextField(
                    value = editingCue.message,
                    onValueChange = { editingCue = editingCue.copy(message = it) },
                    label = { Text("備註說明 (Message)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(editingCue) },
                colors = ButtonDefaults.buttonColors(containerColor = TopBarGreenDark)
            ) {
                Text("確定", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", color = TextSecondary)
            }
        }
    )

    if (isShowingRemindersPicker) {
        RemindersPickerDialog(
            posture = editingCue.posture,
            initialReminders = editingCue.reminders,
            onDismiss = { isShowingRemindersPicker = false },
            onSave = { updated ->
                editingCue = editingCue.copy(reminders = updated)
                isShowingRemindersPicker = false
            }
        )
    }
}

@Composable
fun RemindersPickerDialog(
    posture: PostureType,
    initialReminders: List<String>,
    onDismiss: () -> Unit,
    onSave: (List<String>) -> Unit
) {
    val selectedReminders = remember { mutableStateListOf<String>().apply { addAll(initialReminders) } }
    var customInput by remember { mutableStateOf("") }
    val categories = remember(posture) { CoachingReminderLibrary.categories(posture) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text("選擇指導口訣", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 480.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = customInput,
                        onValueChange = { customInput = it },
                        placeholder = { Text("輸入自訂口訣...", fontSize = 13.sp) },
                        modifier = Modifier.weight(1f),
                        singleLine = true
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Button(
                        onClick = {
                            val trimmed = customInput.trim()
                            if (trimmed.isNotEmpty() && !selectedReminders.contains(trimmed)) {
                                selectedReminders.add(trimmed)
                                customInput = ""
                            }
                        },
                        enabled = customInput.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(containerColor = TopBarGreenDark),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Text("加入", fontSize = 12.sp)
                    }
                }

                HorizontalDivider(color = CardBorder)

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    categories.forEach { category ->
                        item {
                            Text(
                                text = category.title,
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp,
                                color = TopBarGreenDark,
                                modifier = Modifier.padding(top = 8.dp, bottom = 4.dp)
                            )
                        }
                        items(category.reminders.size) { idx ->
                            val reminder = category.reminders[idx]
                            val isChecked = selectedReminders.contains(reminder)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        if (isChecked) {
                                            selectedReminders.remove(reminder)
                                        } else {
                                            selectedReminders.add(reminder)
                                        }
                                    }
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = isChecked,
                                    onCheckedChange = { checked ->
                                        if (checked) {
                                            if (!selectedReminders.contains(reminder)) selectedReminders.add(reminder)
                                        } else {
                                            selectedReminders.remove(reminder)
                                        }
                                    },
                                    colors = CheckboxDefaults.colors(checkedColor = TopBarGreenDark)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = reminder,
                                    fontSize = 13.sp,
                                    color = TextPrimary,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(selectedReminders.toList()) },
                colors = ButtonDefaults.buttonColors(containerColor = TopBarGreenDark)
            ) {
                Text("完成 (${selectedReminders.size})", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", color = TextSecondary)
            }
        }
    )
}

