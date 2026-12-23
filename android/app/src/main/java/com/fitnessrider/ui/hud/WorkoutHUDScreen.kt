package com.fitnessrider.ui.hud

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.session.MediaController
import android.net.Uri
import android.os.SystemClock
import android.widget.Toast
import android.content.pm.ActivityInfo
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.Image
import androidx.compose.ui.res.painterResource
import com.fitnessrider.AppVariant
import com.fitnessrider.R
import com.fitnessrider.audio.AudioEngineManager
import com.fitnessrider.audio.HapticFeedbackManager
import com.fitnessrider.audio.NOW_PLAYING_AUTH_CHECK_MS
import com.fitnessrider.audio.RESYNC_COOLDOWN_MS
import com.fitnessrider.audio.SoundEffectPlayer
import com.fitnessrider.audio.StreamingPreviousAction
import com.fitnessrider.audio.StreamingSessionMonitor
import com.fitnessrider.audio.normalizedTrackTitle
import com.fitnessrider.audio.sanitizedStreamingDurationMs
import com.fitnessrider.audio.segmentIndexForNowPlaying
import com.fitnessrider.audio.shouldFollowTrackChange
import com.fitnessrider.audio.shouldResyncToPlayerPosition
import com.fitnessrider.audio.streamingPreviousAction
import com.fitnessrider.model.AppSettings
import com.fitnessrider.model.HandPosition
import com.fitnessrider.model.PostureType
import com.fitnessrider.model.Rider3DClient
import com.fitnessrider.model.Rider3DCommandSpec
import com.fitnessrider.model.Rider3DCueSnapshot
import com.fitnessrider.model.Rider3DRider
import com.fitnessrider.model.Rider3DSyncState
import com.fitnessrider.model.SoundEffectCategory
import com.fitnessrider.model.SoundEffectLibrary
import com.fitnessrider.model.WorkoutClass
import com.fitnessrider.model.WorkoutCue
import com.fitnessrider.model.soundEffectDisplayTitle
import com.fitnessrider.model.soundEffectEmoji
import com.fitnessrider.model.sortedSoundEffects
import com.fitnessrider.model.canSendRider3DViewCommand
import com.fitnessrider.model.isRider3DActive
import com.fitnessrider.model.isRider3DSceneReady
import com.fitnessrider.model.isStreamingSegment
import com.fitnessrider.model.normalizedStreamingPlaylistUrl
import com.fitnessrider.model.rider3DCommandOnHudExit
import com.fitnessrider.model.rider3DFocusErrorMessage
import com.fitnessrider.model.rider3DFocusRankOptions
import com.fitnessrider.model.rider3DRidersSortedByDeviceNo
import com.fitnessrider.model.clampedRider3DFocusRank
import com.fitnessrider.model.rider3DStepCommands
import com.fitnessrider.theme.*
import com.fitnessrider.ui.components.CircleProgressBar
import com.fitnessrider.ui.components.HandPositionBadge
import com.fitnessrider.ui.components.TopNavBar
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private val RATE_SWIPE_THRESHOLD_DP = 60.dp

private val SEGMENT_SWIPE_THRESHOLD_DP = 80.dp

fun hudRequestedOrientation(isInHud: Boolean): Int =
    if (isInHud) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED

fun rateStepForSwipe(dx: Float, dy: Float, threshold: Float): Int {
    val absDx = kotlin.math.abs(dx)
    val absDy = kotlin.math.abs(dy)
    if (absDy > absDx) return 0
    if (absDx <= threshold) return 0
    return if (dx > 0) 1 else -1
}

fun segmentStepForSwipe(dx: Float, dy: Float, threshold: Float): Int {
    val absDx = kotlin.math.abs(dx)
    val absDy = kotlin.math.abs(dy)
    if (absDy <= absDx * 1.5f) return 0
    if (absDy <= threshold) return 0
    return if (dy > 0) 1 else -1
}

const val STREAMING_FOLLOW_DEBOUNCE_MS = 800L

enum class StreamingFollowAction { NONE, PLAY, PAUSE }

data class StreamingFollowState(val signal: Boolean, val pendingSinceMs: Long?)

fun streamingFollowStep(
    state: StreamingFollowState?,
    signal: Boolean,
    nowMs: Long,
    debounceMs: Long = STREAMING_FOLLOW_DEBOUNCE_MS
): Pair<StreamingFollowState, StreamingFollowAction> {
    if (state == null) return Pair(StreamingFollowState(signal, null), StreamingFollowAction.NONE)
    if (signal == state.signal) return Pair(StreamingFollowState(signal, null), StreamingFollowAction.NONE)
    val since = state.pendingSinceMs ?: nowMs
    if (nowMs - since < debounceMs) {
        return Pair(StreamingFollowState(state.signal, since), StreamingFollowAction.NONE)
    }
    val action = if (signal) StreamingFollowAction.PLAY else StreamingFollowAction.PAUSE
    return Pair(StreamingFollowState(signal, null), action)
}

fun shouldAutoStartOnHudEntry(isStreamingSegment: Boolean, followEnabled: Boolean, isOtherAudioPlaying: Boolean): Boolean =
    if (isStreamingSegment && followEnabled) isOtherAudioPlaying else true

fun soleNonBrowserPackage(handlerPackages: List<String>, browserPackages: Set<String>): String? =
    handlerPackages.filter { it !in browserPackages }.distinct().singleOrNull()

private fun nonBrowserHandlerPackage(context: Context, url: String): String? = try {
    val packageManager = context.packageManager
    fun packagesHandling(target: String) = packageManager
        .queryIntentActivities(Intent(Intent.ACTION_VIEW, Uri.parse(target)), PackageManager.MATCH_DEFAULT_ONLY)
        .map { it.activityInfo.packageName }
    soleNonBrowserPackage(packagesHandling(url), packagesHandling("https://www.example.com").toSet())
} catch (e: RuntimeException) {
    null
}

fun hudScale(availableHeight: Float, availableWidth: Float): Float =
    minOf(availableHeight / 640f, availableWidth / 1220f).coerceIn(0.7f, 1.6f)

fun playlistSearchIndices(titles: List<String>, query: String): List<Int> {
    val needle = query.trim()
    return titles.indices.filter { needle.isEmpty() || titles[it].contains(needle, ignoreCase = true) }
}

fun playlistAutoScrollTarget(currentIndex: Int, isSearchOpen: Boolean): Int? =
    if (isSearchOpen) null else maxOf(0, currentIndex - 1)

@Composable
fun WorkoutHUDScreen(
    workoutClass: WorkoutClass,
    audioManager: AudioEngineManager,
    connectRider3D: Boolean = false,
    onExitClick: () -> Unit
) {
    val context = LocalContext.current
    val settings = remember { AppSettings.getInstance(context) }
    val coroutineScope = rememberCoroutineScope()
    val rider3dEnabledInHud = connectRider3D && isRider3DActive(AppVariant.isRider3D, settings.isRider3DEnabled, settings.rider3dHost)
    var rider3dSyncState by remember { mutableStateOf(Rider3DSyncState()) }
    var rider3dHostStatus by remember { mutableStateOf("waitUnity") }
    var rider3dStatusLabel by remember { mutableStateOf<String?>(if (rider3dEnabledInHud) "3D 準備中" else null) }
    var rider3dRpmViewOn by remember { mutableStateOf(false) }
    var isShowingRider3DViewPanel by remember { mutableStateOf(false) }
    var entryDecisionPending by remember { mutableStateOf(false) }
    var awaitingStreamingStart by remember { mutableStateOf(false) }
    var rider3dSceneReady by remember { mutableStateOf(false) }
    var hasStartedClass by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        val activity = context as? Activity
        if (settings.keepScreenAwakeInHUD) {
            activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        activity?.requestedOrientation = hudRequestedOrientation(true)
        audioManager.loadClass(workoutClass)
        val startsStreaming = audioManager.currentSegment?.let(::isStreamingSegment) == true
        if (!rider3dEnabledInHud) {
            if (shouldAutoStartOnHudEntry(startsStreaming, settings.followStreamingPlayback, false)) {
                audioManager.play()
            } else {
                entryDecisionPending = true
            }
        }

        onDispose {
            activity?.requestedOrientation = hudRequestedOrientation(false)
            activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            audioManager.pause()
            audioManager.stopAllSoundEffects()
        }
    }

    val monitor = remember { StreamingSessionMonitor(context) }
    var unmatchedNowPlaying by remember { mutableStateOf<String?>(null) }

    DisposableEffect(monitor) {
        onDispose { monitor.stop() }
    }

    LaunchedEffect(audioManager) {
        val systemAudio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        var followState: StreamingFollowState? = null
        var followedIndex = -1
        var followedBySession = false
        var lastTitle: String? = null
        var lastResyncAtMs = 0L
        var lastAuthCheckMs = -NOW_PLAYING_AUTH_CHECK_MS
        while (true) {
            val nowMs = SystemClock.elapsedRealtime()
            if (nowMs - lastAuthCheckMs >= NOW_PLAYING_AUTH_CHECK_MS) {
                lastAuthCheckMs = nowMs
                if (StreamingSessionMonitor.isAuthorized(context)) monitor.start() else monitor.stop()
            }
            val segments = audioManager.currentClass?.segments.orEmpty()
            val streamingNow = audioManager.currentSegment?.let(::isStreamingSegment) == true
            val session = if (streamingNow) monitor.current() else null
            val title = normalizedTrackTitle(session?.title)

            if (session == null) {
                lastTitle = null
            } else {
                if (shouldFollowTrackChange(lastTitle, title)) {
                    val target = segmentIndexForNowPlaying(title, segments, audioManager.currentSegmentIndex.value)
                    if (target != null && target != audioManager.currentSegmentIndex.value) {
                        audioManager.jumpToSegment(target)
                    }
                }
                lastTitle = title
            }

            val index = audioManager.currentSegmentIndex.value
            val streamingSegment = audioManager.currentSegment?.takeIf(::isStreamingSegment)

            if (entryDecisionPending) {
                entryDecisionPending = false
                val entrySignal = session?.isPlaying ?: systemAudio.isMusicActive
                if (shouldAutoStartOnHudEntry(streamingSegment != null, settings.followStreamingPlayback, entrySignal)) {
                    audioManager.play()
                } else {
                    awaitingStreamingStart = true
                }
            }
            if (awaitingStreamingStart && audioManager.isPlaying.value) awaitingStreamingStart = false

            unmatchedNowPlaying = if (session != null && session.isPlaying && title != null &&
                segmentIndexForNowPlaying(title, segments, index) == null
            ) title else null

            if (session != null && streamingSegment != null && title != null &&
                normalizedTrackTitle(streamingSegment.title).equals(title, ignoreCase = true)
            ) {
                sanitizedStreamingDurationMs(session.durationMs)?.let { audioManager.correctStreamingDuration(it) }
                if (session.isPlaying && nowMs - lastResyncAtMs >= RESYNC_COOLDOWN_MS) {
                    val positionSeconds = session.estimatedPositionMs(nowMs)?.let { it / 1000.0 }
                    if (shouldResyncToPlayerPosition(
                            audioManager.currentOffsetSeconds.value,
                            positionSeconds,
                            audioManager.currentDurationSeconds.value
                        )
                    ) {
                        lastResyncAtMs = nowMs
                        audioManager.seekTo(positionSeconds!!)
                    }
                }
            }

            if (streamingSegment == null || !settings.followStreamingPlayback) {
                followState = null
                followedIndex = -1
            } else {
                val bySession = session != null
                if (index != followedIndex || bySession != followedBySession) {
                    followState = null
                    followedIndex = index
                    followedBySession = bySession
                }
                val signal = session?.isPlaying ?: systemAudio.isMusicActive
                val debounceMs = if (bySession) 0L else STREAMING_FOLLOW_DEBOUNCE_MS
                val (next, action) = streamingFollowStep(followState, signal, nowMs, debounceMs)
                followState = next
                val playing = audioManager.isPlaying.value
                if (action == StreamingFollowAction.PLAY && !playing) audioManager.play()
                if (action == StreamingFollowAction.PAUSE && playing) audioManager.pause()
            }
            delay(100)
        }
    }

    fun sendToStreamingApp(command: (MediaController.TransportControls) -> Unit) = monitor.sendCommand(command)

    fun togglePlayback() {
        val fromStreaming = audioManager.currentSegment?.let(::isStreamingSegment) == true
        val willPlay = !audioManager.isPlaying.value
        audioManager.togglePlayPause()
        if (fromStreaming) sendToStreamingApp { if (willPlay) it.play() else it.pause() }
    }

    fun seekBySeconds(deltaSeconds: Double) {
        val fromStreaming = audioManager.currentSegment?.let(::isStreamingSegment) == true
        audioManager.seekBy(deltaSeconds)
        if (fromStreaming) {
            val positionMs = (audioManager.currentOffsetSeconds.value * 1000).toLong()
            sendToStreamingApp { it.seekTo(positionMs) }
        }
    }

    fun goToNextSegment() {
        val segments = audioManager.currentClass?.segments.orEmpty()
        val index = audioManager.currentSegmentIndex.value
        val fromStreaming = segments.getOrNull(index)?.let(::isStreamingSegment) == true
        val toStreaming = segments.getOrNull(index + 1)?.let(::isStreamingSegment) == true
        audioManager.nextSegment()
        if (fromStreaming && toStreaming) sendToStreamingApp { it.skipToNext() }
    }

    fun goToPreviousSegment() {
        val segments = audioManager.currentClass?.segments.orEmpty()
        val index = audioManager.currentSegmentIndex.value
        val fromStreaming = segments.getOrNull(index)?.let(::isStreamingSegment) == true
        val action = streamingPreviousAction(audioManager.currentOffsetSeconds.value, index)
        val toStreaming = action == StreamingPreviousAction.SEEK_TO_START ||
            segments.getOrNull(index - 1)?.let(::isStreamingSegment) == true
        audioManager.previousSegment()
        if (fromStreaming && toStreaming) {
            sendToStreamingApp {
                if (action == StreamingPreviousAction.SEEK_TO_START) it.seekTo(0) else it.skipToPrevious()
            }
        }
    }

    val isPlaying by audioManager.isPlaying.collectAsState()
    val currentRate by audioManager.currentRate.collectAsState()
    val currentOffsetSec by audioManager.currentOffsetSeconds.collectAsState()
    val currentDurationSec by audioManager.currentDurationSeconds.collectAsState()
    val currentSegmentIndex by audioManager.currentSegmentIndex.collectAsState()
    val activeSoundEffectBanner by audioManager.lastTriggeredSoundEffect.collectAsState()
    var isShowingSoundboardPanel by remember { mutableStateOf(false) }

    var isDrawerOpen by remember { mutableStateOf(true) }
    var isPlaylistSearchOpen by remember { mutableStateOf(false) }
    var playlistQuery by remember { mutableStateOf("") }
    val playlistSearchFocus = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    fun closePlaylistSearch() {
        isPlaylistSearchOpen = false
        playlistQuery = ""
        keyboardController?.hide()
    }
    var isShowingPostureInfo by remember { mutableStateOf(false) }
    var isShowingExitConfirmDialog by remember { mutableStateOf(false) }
    var reminderTick by remember { mutableStateOf(0) }
    var totalDragX by remember { mutableFloatStateOf(0f) }
    var totalDragY by remember { mutableFloatStateOf(0f) }
    val density = LocalDensity.current
    val rateSwipeThresholdPx = remember(density) { with(density) { RATE_SWIPE_THRESHOLD_DP.toPx() } }
    val segmentSwipeThresholdPx = remember(density) { with(density) { SEGMENT_SWIPE_THRESHOLD_DP.toPx() } }

    BackHandler(enabled = true) {
        isShowingExitConfirmDialog = true
    }

    val infiniteTransition = rememberInfiniteTransition(label = "nextCuePulse")
    val pulseAlpha by infiniteTransition.animateFloat(
        initialValue = 0.35f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 400, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "alpha"
    )

    val playlistUrl = normalizedStreamingPlaylistUrl(workoutClass.streamingPlaylistUrl)?.takeIf { it.isNotEmpty() }
    val activeSegment = audioManager.currentSegment
    val isStreamingSegmentActive = activeSegment?.let(::isStreamingSegment) == true
    val currentMs = (currentOffsetSec * 1000).toInt()
    val activeCue = activeSegment?.cues?.lastOrNull { it.offsetMs <= currentMs } ?: activeSegment?.cues?.firstOrNull()
    val nextCue = activeSegment?.cues?.firstOrNull { it.offsetMs > currentMs }

    LaunchedEffect(activeCue?.id) {
        while (true) {
            delay(4000L)
            reminderTick++
        }
    }

    LaunchedEffect(isPlaying) {
        if (isPlaying) hasStartedClass = true
    }

    LaunchedEffect(rider3dEnabledInHud) {
        if (!rider3dEnabledInHud) return@LaunchedEffect
        while (!rider3dSyncState.hasStartedOnHost && !rider3dSyncState.hasStoppedOnHost) {
            val stageRes = Rider3DClient.fetchStage(settings.rider3dHost, timeoutMs = 1500)
            if (stageRes.isSuccess && stageRes.data != null) {
                rider3dHostStatus = stageRes.data.status
                rider3dSceneReady = isRider3DSceneReady(stageRes.data.status)
                if (!rider3dSyncState.hasStartedOnHost) {
                    rider3dStatusLabel = if (stageRes.data.status == "prepare" || stageRes.data.status == "start") {
                        "3D 準備完成"
                    } else {
                        "3D 啟動中"
                    }
                }
            } else {
                rider3dSceneReady = false
                rider3dStatusLabel = "3D 連線異常"
            }
            delay(1000L)
        }
    }

    LaunchedEffect(
        rider3dEnabledInHud,
        rider3dHostStatus,
        isPlaying,
        currentSegmentIndex,
        currentOffsetSec,
        currentDurationSec,
        activeCue?.id,
        activeCue?.targetRpm,
        activeCue?.posture,
        activeSegment?.intensityZone
    ) {
        if (!rider3dEnabledInHud) return@LaunchedEffect
        val snapshot = if (activeSegment != null && activeCue != null) {
            Rider3DCueSnapshot(
                segmentIndex = currentSegmentIndex,
                cueId = activeCue.id,
                targetRpm = activeCue.targetRpm,
                intensityZone = activeSegment.intensityZone,
                posture = activeCue.posture
            )
        } else null
        val (nextState, commands) = rider3DStepCommands(
            state = rider3dSyncState,
            hostStatus = rider3dHostStatus,
            isPlaying = isPlaying,
            totalSegments = workoutClass.segments.size,
            currentSegmentIndex = currentSegmentIndex,
            currentOffsetSeconds = currentOffsetSec,
            currentDurationSeconds = currentDurationSec,
            snapshot = snapshot
        )
        rider3dSyncState = nextState
        if (commands.isNotEmpty()) {
            val host = settings.rider3dHost
            coroutineScope.launch {
                for (cmd in commands) {
                    val res = Rider3DClient.updateWorkoutInfo(host, cmd, timeoutMs = 1500)
                    rider3dStatusLabel = if (res.isSuccess) {
                        if (cmd.command == "stop") "3D 訓練完成" else "3D 已連動"
                    } else {
                        "3D 連線異常"
                    }
                }
            }
        }
    }

    val canSendRider3DView = canSendRider3DViewCommand(
        isActiveInHud = rider3dEnabledInHud,
        hasStartedOnHost = rider3dSyncState.hasStartedOnHost,
        hasStoppedOnHost = rider3dSyncState.hasStoppedOnHost
    )

    fun sendRider3DViewCommand(spec: Rider3DCommandSpec, onFailure: () -> Unit = {}) {
        val host = settings.rider3dHost
        coroutineScope.launch {
            val res = Rider3DClient.updateWorkoutInfo(host, spec, timeoutMs = 1500)
            if (!res.isSuccess) {
                onFailure()
                rider3dStatusLabel = "3D 連線異常"
            }
        }
    }

    val remainingCueSec = if (nextCue != null) {
        ((nextCue.offsetMs - currentMs) / 1000).coerceAtLeast(0)
    } else {
        (currentDurationSec - currentOffsetSec).toInt().coerceAtLeast(0)
    }

    val progressRatio = if (currentDurationSec > 0) {
        (currentOffsetSec / currentDurationSec).toFloat().coerceIn(0f, 1f)
    } else 0f

    val resistanceDelta = remember(activeCue, activeSegment) {
        if (activeCue != null && activeSegment != null) {
            val index = activeSegment.cues.indexOfFirst { it.id == activeCue.id }
            if (index > 0) {
                val prev = activeSegment.cues[index - 1]
                val currNum = activeCue.resistanceLevel.filter { it.isDigit() }.toIntOrNull() ?: 0
                val prevNum = prev.resistanceLevel.filter { it.isDigit() }.toIntOrNull() ?: 0
                when {
                    currNum > prevNum -> Pair("▲ 阻力加重 (+1)", true)
                    currNum < prevNum -> Pair("▼ 阻力減輕 (-1)", false)
                    else -> null
                }
            } else null
        } else null
    }

    val currentCoachingPrompt = remember(activeCue, reminderTick) {
        if (activeCue != null && activeCue.reminders.isNotEmpty()) {
            val idx = reminderTick % activeCue.reminders.size
            activeCue.reminders[idx]
        } else {
            activeCue?.posture?.trainingGoalDescription ?: "專注踩踏，維持穩定節拍"
        }
    }

    val totalClassMs = remember(workoutClass) {
        if (workoutClass.totalDurationMs > 0) workoutClass.totalDurationMs else workoutClass.segments.sumOf { it.durationMs }
    }
    val totalClassSec = (totalClassMs / 1000).coerceAtLeast(1)
    val priorSegmentsSec = remember(currentSegmentIndex, workoutClass) {
        workoutClass.segments.take(currentSegmentIndex).sumOf { it.durationMs } / 1000
    }
    val totalElapsedSec = (priorSegmentsSec + currentOffsetSec.toInt()).coerceIn(0, totalClassSec)
    val formattedTotalElapsed = String.format("%02d:%02d", totalElapsedSec / 60, totalElapsedSec % 60)
    val formattedTotalDuration = String.format("%02d:%02d", totalClassSec / 60, totalClassSec % 60)

    val realtimeCalories = remember(totalElapsedSec, totalClassSec, workoutClass.estimatedCalories) {
        if (totalClassSec > 0) {
            val ratio = (totalElapsedSec.toDouble() / totalClassSec.toDouble()).coerceIn(0.0, 1.0)
            (workoutClass.estimatedCalories * ratio).toInt()
        } else 0
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(CanvasWhite)
    ) {
        TopNavBar(
            title = "",
            leading = {
                IconButton(onClick = { isShowingExitConfirmDialog = true }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "退出課堂", tint = Color.White)
                }
                IconButton(onClick = { isDrawerOpen = !isDrawerOpen }) {
                    Icon(Icons.Default.Menu, contentDescription = "曲目清單", tint = Color.White)
                }
                Column {
                    Text(
                        text = workoutClass.title,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                    Text(
                        text = buildString {
                            append("即時消耗: $realtimeCalories / ${workoutClass.estimatedCalories.toInt()} kcal")
                            rider3dStatusLabel?.let { append(" • $it") }
                        },
                        fontSize = 12.sp,
                        color = Color.White.copy(alpha = 0.9f)
                    )
                }
            },
            trailing = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = if (isShowingSoundboardPanel) AccentOrange else Color.White.copy(alpha = 0.2f),
                        modifier = Modifier
                            .clip(RoundedCornerShape(16.dp))
                            .clickable { isShowingSoundboardPanel = !isShowingSoundboardPanel }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                Icons.Default.MusicNote,
                                contentDescription = "現場音效盤",
                                tint = Color.White,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "音效",
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp
                            )
                        }
                    }
                    if (rider3dEnabledInHud) {
                        TextButton(
                            onClick = { isShowingRider3DViewPanel = true },
                            enabled = canSendRider3DView
                        ) {
                            Text(
                                text = "3D 視角",
                                color = if (canSendRider3DView) Color.White else Color.White.copy(alpha = 0.4f),
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp
                            )
                        }
                    }
                    IconButton(onClick = { goToPreviousSegment() }) {
                        Icon(Icons.Default.SkipPrevious, contentDescription = "上一首", tint = Color.White)
                    }
                    IconButton(onClick = { seekBySeconds(-10.0) }) {
                        Icon(Icons.Default.FastRewind, contentDescription = "快退10秒", tint = Color.White)
                    }
                    IconButton(
                        onClick = { togglePlayback() },
                        modifier = Modifier
                            .size(42.dp)
                            .background(Color.White, CircleShape)
                    ) {
                        Icon(
                            if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                            contentDescription = "播放/暫停",
                            tint = TopBarGreenDark
                        )
                    }
                    IconButton(onClick = { seekBySeconds(10.0) }) {
                        Icon(Icons.Default.FastForward, contentDescription = "快進10秒", tint = Color.White)
                    }
                    IconButton(onClick = { goToNextSegment() }) {
                        Icon(Icons.Default.SkipNext, contentDescription = "下一首", tint = Color.White)
                    }
                }
            }
        )

        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val hudHeight = maxHeight.value
            val s = hudScale(hudHeight, maxWidth.value)
            Row(modifier = Modifier.fillMaxSize()) {
                if (isDrawerOpen) {
                    Column(
                        modifier = Modifier
                            .width((300 * s).dp)
                            .fillMaxHeight()
                            .background(CardBackground)
                            .border(1.dp, CardBorder)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(CardHeaderBackground)
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (isPlaylistSearchOpen) {
                                OutlinedTextField(
                                    value = playlistQuery,
                                    onValueChange = { playlistQuery = it },
                                    placeholder = { Text("搜尋歌曲", fontSize = (16 * s).sp) },
                                    textStyle = LocalTextStyle.current.copy(fontSize = (16 * s).sp, color = TextPrimary),
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                    keyboardActions = KeyboardActions(onSearch = { keyboardController?.hide() }),
                                    modifier = Modifier
                                        .weight(1f)
                                        .focusRequester(playlistSearchFocus)
                                )
                                LaunchedEffect(Unit) { playlistSearchFocus.requestFocus() }
                                IconButton(onClick = { closePlaylistSearch() }) {
                                    Icon(Icons.Default.Close, contentDescription = "關閉搜尋", tint = TextPrimary)
                                }
                            } else {
                                Text(
                                    text = "課堂播放清單",
                                    fontSize = (18 * s).sp,
                                    fontWeight = FontWeight.Bold,
                                    color = TextPrimary,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = "${workoutClass.segments.size} 首",
                                    fontSize = (14 * s).sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = TextSecondary
                                )
                                IconButton(onClick = { isPlaylistSearchOpen = true }) {
                                    Icon(Icons.Default.Search, contentDescription = "搜尋歌曲", tint = TextPrimary)
                                }
                            }
                        }
                        HorizontalDivider(color = CardBorder)

                        val visibleSegmentIndices = remember(workoutClass.segments, playlistQuery) {
                            playlistSearchIndices(workoutClass.segments.map { it.title }, playlistQuery)
                        }
                        val playlistListState = rememberLazyListState()
                        LaunchedEffect(currentSegmentIndex, isPlaylistSearchOpen) {
                            playlistAutoScrollTarget(currentSegmentIndex, isPlaylistSearchOpen)?.let {
                                playlistListState.animateScrollToItem(it)
                            }
                        }
                        LazyColumn(state = playlistListState, modifier = Modifier.fillMaxSize()) {
                            if (visibleSegmentIndices.isEmpty()) {
                                item {
                                    Text(
                                        text = "找不到符合的歌曲",
                                        fontSize = (16 * s).sp,
                                        color = TextSecondary,
                                        modifier = Modifier.padding(16.dp)
                                    )
                                }
                            }
                            items(visibleSegmentIndices) { index ->
                                val segment = workoutClass.segments[index]
                                val isCurrent = index == currentSegmentIndex
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            audioManager.jumpToSegment(index)
                                            audioManager.play()
                                            if (isPlaylistSearchOpen) closePlaylistSearch()
                                        }
                                        .background(if (isCurrent) TopBarGreenDark else Color.Transparent)
                                        .padding(horizontal = 14.dp, vertical = (10 * s).dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size((28 * s).dp)
                                            .background(if (isCurrent) Color.White else Color.Transparent, CircleShape),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = "${index + 1}",
                                            fontSize = (14 * s).sp,
                                            fontWeight = FontWeight.Bold,
                                            color = if (isCurrent) TopBarGreenDark else TextSecondary
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = segment.title,
                                            fontSize = (18 * s).sp,
                                            fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.SemiBold,
                                            color = if (isCurrent) Color.White else TextPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "${segment.formattedDuration} • ${segment.effectiveBpm.toInt()} BPM",
                                            fontSize = (14 * s).sp,
                                            color = if (isCurrent) Color.White else TextSecondary,
                                            maxLines = 1
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    val hudHint = unmatchedNowPlaying?.let { "串流正在播放：$it（不在課表中）" }
                        ?: if (awaitingStreamingStart && !isPlaying) "請在串流 App 開始播放，或按播放鍵開始" else null
                    if (playlistUrl != null || hudHint != null) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = hudHint ?: "",
                                fontSize = (18 * s).sp,
                                fontWeight = FontWeight.SemiBold,
                                color = TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            if (playlistUrl != null) Button(
                                onClick = {
                                    val viewIntent = Intent(Intent.ACTION_VIEW, Uri.parse(playlistUrl))
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    nonBrowserHandlerPackage(context, playlistUrl)?.let { viewIntent.setPackage(it) }
                                    try {
                                        context.startActivity(viewIntent)
                                    } catch (e: ActivityNotFoundException) {
                                        Toast.makeText(context, "無法開啟歌單連結", Toast.LENGTH_SHORT).show()
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = TopBarGreen.copy(alpha = 0.15f),
                                    contentColor = TopBarGreenDark
                                ),
                                shape = RoundedCornerShape(8.dp),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                modifier = Modifier.defaultMinSize(minHeight = (40 * s).dp)
                            ) {
                                Icon(Icons.Default.MusicNote, contentDescription = null, modifier = Modifier.size((20 * s).dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(text = "開啟歌單", fontSize = (18 * s).sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }

                    Spacer(modifier = Modifier.weight(1f))

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .pointerInput(Unit) {
                                detectDragGestures(
                                    onDragStart = {
                                        totalDragX = 0f
                                        totalDragY = 0f
                                    },
                                    onDrag = { change, dragAmount ->
                                        change.consume()
                                        totalDragX += dragAmount.x
                                        totalDragY += dragAmount.y
                                    },
                                    onDragEnd = {
                                        val rateStep = if (audioManager.currentSegment?.let(::isStreamingSegment) == true) {
                                            0
                                        } else {
                                            rateStepForSwipe(totalDragX, totalDragY, rateSwipeThresholdPx)
                                        }
                                        if (rateStep != 0) {
                                            audioManager.adjustRatePercent(rateStep * 2.0)
                                            HapticFeedbackManager.playCountdownTick(context)
                                        } else {
                                            val segmentStep = segmentStepForSwipe(totalDragX, totalDragY, segmentSwipeThresholdPx)
                                            if (segmentStep > 0) {
                                                goToNextSegment()
                                            } else if (segmentStep < 0) {
                                                goToPreviousSegment()
                                            }
                                        }
                                    }
                                )
                            },
                        verticalAlignment = Alignment.Bottom,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        HandPositionCockpitCard(cue = activeCue, scale = s)

                        Spacer(modifier = Modifier.width(28.dp))

                        val currentZoneColor = colorForZone(activeSegment?.intensityZone ?: 2)
                        CircleProgressBar(
                            progress = progressRatio,
                            strokeWidth = (20 * s).dp,
                            ringColor = currentZoneColor,
                            trackColor = CardBorder,
                            modifier = Modifier
                                .size((340 * s).dp)
                        ) {
                            if (remainingCueSec <= 5) {
                                val pulse = remember { Animatable(1f) }
                                LaunchedEffect(remainingCueSec) {
                                    pulse.snapTo(1.4f)
                                    pulse.animateTo(1f, tween(durationMillis = 800))
                                }
                                Text(
                                    text = "$remainingCueSec",
                                    fontSize = (hudHeight * 0.25f).sp,
                                    fontWeight = FontWeight.Black,
                                    fontFamily = FontFamily.Monospace,
                                    color = AccentRed,
                                    modifier = Modifier.graphicsLayer {
                                        scaleX = pulse.value
                                        scaleY = pulse.value
                                    }
                                )
                            } else {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Surface(
                                        color = currentZoneColor,
                                        shape = RoundedCornerShape(12.dp)
                                    ) {
                                        Text(
                                            text = "ZONE ${activeSegment?.intensityZone ?: 2}",
                                            fontSize = (14 * s).sp,
                                            fontWeight = FontWeight.Bold,
                                            color = Color.White,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 2.dp)
                                        )
                                    }

                                    Spacer(modifier = Modifier.height(4.dp))

                                    Text(
                                        text = "目標轉速",
                                        fontSize = (16 * s).sp,
                                        fontWeight = FontWeight.Bold,
                                        color = TextSecondary
                                    )

                                    Row(verticalAlignment = Alignment.Bottom) {
                                        Text(
                                            text = "${activeCue?.targetRpm ?: 85}",
                                            fontSize = (82 * s).sp,
                                            fontWeight = FontWeight.Black,
                                            color = TextPrimary
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(
                                            text = "RPM",
                                            fontSize = (24 * s).sp,
                                            fontWeight = FontWeight.Bold,
                                            color = TextSecondary,
                                            modifier = Modifier.padding(bottom = 14.dp)
                                        )
                                    }

                                    if (activeSegment != null) {
                                        Text(
                                            text = "♫ ${activeSegment.effectiveBpm.toInt()} BPM",
                                            fontSize = (18 * s).sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = TextSecondary
                                        )
                                    }

                                    Spacer(modifier = Modifier.height(4.dp))

                                    val min = remainingCueSec / 60
                                    val sec = remainingCueSec % 60
                                    Text(
                                        text = String.format("%02d:%02d", min, sec),
                                        fontSize = (64 * s).sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = FontFamily.Monospace,
                                        color = TopBarGreenDark
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.width(28.dp))

                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Surface(
                                modifier = Modifier
                                    .width((216 * s).dp)
                                    .border(1.dp, CardBorder, RoundedCornerShape(12.dp)),
                                shape = RoundedCornerShape(12.dp),
                                color = Color.White,
                                shadowElevation = 3.dp
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size((28 * s).dp)
                                            .background(TopBarGreen.copy(alpha = 0.15f), CircleShape),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Schedule,
                                            contentDescription = "課程進行時間",
                                            tint = TopBarGreenDark,
                                            modifier = Modifier.size((18 * s).dp)
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Column {
                                        Text(
                                            text = "課程時間",
                                            fontSize = (14 * s).sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = TextSecondary
                                        )
                                        Row(verticalAlignment = Alignment.Bottom) {
                                            Text(
                                                text = formattedTotalElapsed,
                                                fontSize = (18 * s).sp,
                                                fontWeight = FontWeight.Black,
                                                fontFamily = FontFamily.Monospace,
                                                color = TextPrimary,
                                                maxLines = 1,
                                                softWrap = false
                                            )
                                            Text(
                                                text = " / $formattedTotalDuration",
                                                fontSize = (12 * s).sp,
                                                fontWeight = FontWeight.Medium,
                                                fontFamily = FontFamily.Monospace,
                                                color = TextSecondary,
                                                maxLines = 1,
                                                softWrap = false,
                                                modifier = Modifier.padding(bottom = 1.dp)
                                            )
                                        }
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.height(8.dp))

                            PostureFigureCockpitCard(
                                cue = activeCue,
                                onInfoClick = { isShowingPostureInfo = true },
                                scale = s
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    Surface(
                        color = TopBarGreen.copy(alpha = 0.12f),
                        shape = RoundedCornerShape(20.dp),
                        modifier = Modifier.padding(horizontal = 16.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                Icons.Default.FormatQuote,
                                contentDescription = null,
                                tint = TopBarGreenDark,
                                modifier = Modifier.size((22 * s).dp)
                            )
                            Text(
                                text = currentCoachingPrompt,
                                fontSize = (20 * s).sp,
                                fontWeight = FontWeight.Bold,
                                color = TextPrimary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    Box(
                        modifier = Modifier.fillMaxWidth(),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Surface(
                                color = TopBarGreenDark,
                                shape = RoundedCornerShape(20.dp),
                                modifier = Modifier.padding(vertical = 4.dp)
                            ) {
                                Text(
                                    text = activeCue?.resistanceLevel ?: "LEVEL 5",
                                    fontSize = (18 * s).sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White,
                                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 6.dp)
                                )
                            }

                            if (resistanceDelta != null) {
                                Surface(
                                    color = if (resistanceDelta.second) AccentRed.copy(alpha = 0.15f) else TopBarGreen.copy(alpha = 0.15f),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Text(
                                        text = resistanceDelta.first,
                                        fontSize = (16 * s).sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (resistanceDelta.second) AccentRed else TopBarGreenDark,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                    )
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.align(Alignment.Center),
                            horizontalArrangement = Arrangement.spacedBy((24 * s).dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Button(
                                onClick = { audioManager.adjustRatePercent(-2.0) },
                                enabled = !isStreamingSegmentActive,
                                colors = ButtonDefaults.buttonColors(containerColor = CardBorder),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.defaultMinSize(minWidth = (88 * s).dp, minHeight = (64 * s).dp),
                                contentPadding = PaddingValues(horizontal = (16 * s).dp, vertical = (12 * s).dp)
                            ) {
                                Text(text = "-2%", fontSize = (20 * s).sp, fontWeight = FontWeight.Bold, color = TextPrimary)
                            }

                            Text(
                                text = "${(currentRate * 100).roundToInt()}%",
                                fontSize = (28 * s).sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace,
                                color = TextPrimary,
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                                modifier = Modifier.widthIn(min = (80 * s).dp)
                            )

                            Button(
                                onClick = { audioManager.adjustRatePercent(2.0) },
                                enabled = !isStreamingSegmentActive,
                                colors = ButtonDefaults.buttonColors(containerColor = CardBorder),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.defaultMinSize(minWidth = (88 * s).dp, minHeight = (64 * s).dp),
                                contentPadding = PaddingValues(horizontal = (16 * s).dp, vertical = (12 * s).dp)
                            ) {
                                Text(text = "+2%", fontSize = (20 * s).sp, fontWeight = FontWeight.Bold, color = TextPrimary)
                            }
                        }

                        Button(
                            onClick = { audioManager.resetRate() },
                            enabled = !isStreamingSegmentActive,
                            colors = ButtonDefaults.buttonColors(containerColor = TopBarGreen),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier
                                .align(Alignment.CenterEnd)
                                .defaultMinSize(minWidth = (88 * s).dp, minHeight = (64 * s).dp),
                            contentPadding = PaddingValues(horizontal = (16 * s).dp, vertical = (12 * s).dp)
                        ) {
                            Text(text = "重置", fontSize = (20 * s).sp, fontWeight = FontWeight.Bold, color = Color.White)
                        }
                    }

                    Spacer(modifier = Modifier.weight(1f))

                    val isNextCueWarning = remainingCueSec <= 5 && nextCue != null
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(
                                2.dp,
                                if (isNextCueWarning) AccentRed.copy(alpha = pulseAlpha) else TopBarGreen,
                                RoundedCornerShape(12.dp)
                            ),
                        shape = RoundedCornerShape(12.dp),
                        color = if (isNextCueWarning) AccentRed.copy(alpha = 0.10f * pulseAlpha) else Color.White,
                        shadowElevation = 2.dp
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowForward,
                                contentDescription = null,
                                tint = if (isNextCueWarning) AccentRed else TopBarGreenDark,
                                modifier = Modifier.size(24.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))

                            if (nextCue != null) {
                                Text(text = "下一動作: ", fontSize = (20 * s).sp, fontWeight = FontWeight.Bold, color = TextPrimary, maxLines = 1)
                                Text(text = nextCue.posture.localizedName, fontSize = (20 * s).sp, fontWeight = FontWeight.Black, color = TextPrimary, maxLines = 1)
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = "(${nextCue.targetRpm} RPM, ${nextCue.resistanceLevel}, ${nextCue.handPosition.shortTitle})",
                                    fontSize = (17 * s).sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (isNextCueWarning) AccentRed else TopBarGreenDark,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                Spacer(modifier = Modifier.weight(1f))
                                Text(
                                    text = "$remainingCueSec 秒後轉換",
                                    fontSize = (20 * s).sp,
                                    maxLines = 1,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = FontFamily.Monospace,
                                    color = if (isNextCueWarning) AccentRed else TopBarGreenDark
                                )
                            } else {
                                Text(text = "此段落最後動作，堅持踩到底！", fontSize = (20 * s).sp, fontWeight = FontWeight.Bold, color = TextPrimary, maxLines = 1)
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
            }

            if (rider3dEnabledInHud && !hasStartedClass) {
                Card(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .width((420 * s).dp)
                        .pointerInput(Unit) { detectTapGestures { } },
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = CardBackground),
                    border = BorderStroke(1.dp, CardBorder)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding((24 * s).dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy((12 * s).dp)
                    ) {
                        if (rider3dSceneReady) {
                            Text(
                                text = "3D 場景已就緒",
                                fontSize = (24 * s).sp,
                                fontWeight = FontWeight.Bold,
                                color = TextPrimary,
                                maxLines = 1
                            )
                            Button(
                                onClick = { audioManager.play() },
                                colors = ButtonDefaults.buttonColors(containerColor = TopBarGreenDark, contentColor = Color.White),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = (64 * s).dp)
                            ) {
                                Text("開始上課", fontSize = (24 * s).sp, fontWeight = FontWeight.Bold, maxLines = 1)
                            }
                        } else {
                            CircularProgressIndicator(
                                modifier = Modifier.size((40 * s).dp),
                                color = TopBarGreenDark
                            )
                            Text(
                                text = "3D 場景載入中…",
                                fontSize = (24 * s).sp,
                                fontWeight = FontWeight.Bold,
                                color = TextPrimary,
                                maxLines = 1
                            )
                            TextButton(onClick = { audioManager.play() }) {
                                Text("不等 3D，直接開始", fontSize = (16 * s).sp, color = TextSecondary, maxLines = 1)
                            }
                        }
                    }
                }
            }

            activeSoundEffectBanner?.let { bannerEffect ->
                Surface(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 10.dp),
                    shape = RoundedCornerShape(20.dp),
                    color = AccentOrange,
                    shadowElevation = 4.dp
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(soundEffectEmoji(bannerEffect.effectId), fontSize = (16 * s).sp)
                        Text(
                            text = "播放中：${soundEffectDisplayTitle(bannerEffect)}",
                            fontSize = (14 * s).sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            maxLines = 1
                        )
                    }
                }
            }

            if (isShowingSoundboardPanel) {
                LiveSoundboardOverlay(
                    scale = s,
                    scheduledEffects = activeSegment?.soundEffects.orEmpty(),
                    onTriggerEffect = { audioManager.playSoundEffect(it) },
                    onTriggerPreset = { audioManager.playPresetSoundEffect(it) },
                    onTriggerCustom = { audioManager.playCustomSoundEffect(it) },
                    onStopAll = { audioManager.stopAllSoundEffects() },
                    onDismiss = { isShowingSoundboardPanel = false }
                )
            }
        }

        if (isShowingPostureInfo && activeCue != null) {
            AlertDialog(
                onDismissRequest = { isShowingPostureInfo = false },
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .background(Color(0xFF505050), CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Image(
                                painter = painterResource(id = getPostureDrawableRes(activeCue.posture)),
                                contentDescription = null,
                                modifier = Modifier.size(38.dp)
                            )
                        }
                        Column {
                            Text(text = activeCue.posture.localizedName, fontWeight = FontWeight.Bold, fontSize = 20.sp, color = TopBarGreenDark)
                            Text(text = "建議目標轉速: ${activeCue.posture.defaultRpm} RPM", fontSize = 13.sp, color = TextSecondary)
                        }
                    }
                },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(text = "【訓練目標與效益】", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = TextPrimary)
                        Text(text = activeCue.posture.trainingGoalDescription, fontSize = 14.sp, color = TextSecondary)
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(text = "【握把把位指引】", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = TextPrimary)
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            HandPositionBadge(position = activeCue.handPosition, isCompact = true)
                            Text(text = activeCue.handPosition.gripDescription, fontSize = 12.sp, color = TextSecondary)
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { isShowingPostureInfo = false }) {
                        Text("我知道了", color = TopBarGreenDark, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    }
                }
            )
        }

        if (isShowingRider3DViewPanel && canSendRider3DView) {
            val configuration = LocalConfiguration.current
            val panelScale = hudScale((configuration.screenHeightDp - 56).toFloat(), configuration.screenWidthDp.toFloat())
            AlertDialog(
                onDismissRequest = { isShowingRider3DViewPanel = false },
                modifier = Modifier
                    .fillMaxWidth(0.85f)
                    .widthIn(max = 900.dp),
                properties = DialogProperties(usePlatformDefaultWidth = false),
                title = {
                    Text(
                        text = "3D 視角",
                        fontWeight = FontWeight.Bold,
                        fontSize = 18.sp,
                        color = TextPrimary
                    )
                },
                text = {
                    Rider3DViewPanelBody(
                        host = settings.rider3dHost,
                        rpmViewOn = rider3dRpmViewOn,
                        onRpmViewChange = { target ->
                            val previous = rider3dRpmViewOn
                            rider3dRpmViewOn = target
                            sendRider3DViewCommand(
                                Rider3DCommandSpec(command = "rpmview", rpmView = target),
                                onFailure = { rider3dRpmViewOn = previous }
                            )
                        },
                        onLineUp = { sendRider3DViewCommand(Rider3DCommandSpec(command = "lineup")) },
                        scale = panelScale
                    )
                },
                confirmButton = {
                    TextButton(onClick = { isShowingRider3DViewPanel = false }) {
                        Text(
                            text = "關閉",
                            color = TopBarGreenDark,
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp
                        )
                    }
                }
            )
        }

        if (isShowingExitConfirmDialog) {
            AlertDialog(
                onDismissRequest = { isShowingExitConfirmDialog = false },
                title = {
                    Text(
                        text = "退出課堂確認",
                        fontWeight = FontWeight.Bold,
                        fontSize = 18.sp,
                        color = TextPrimary
                    )
                },
                text = {
                    Text(
                        text = "確定要結束並退出課堂嗎？目前授課進度將不會儲存。",
                        fontSize = 14.sp,
                        color = TextSecondary
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            isShowingExitConfirmDialog = false
                            if (rider3dEnabledInHud) {
                                val exitCmd = rider3DCommandOnHudExit(rider3dSyncState.hasStoppedOnHost)
                                if (exitCmd != null) {
                                    val host = settings.rider3dHost
                                    CoroutineScope(Dispatchers.IO).launch {
                                        Rider3DClient.endClassOnHost(host)
                                    }
                                }
                            }
                            onExitClick()
                        }
                    ) {
                        Text(
                            text = "結束課堂",
                            color = AccentRed,
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp
                        )
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = { isShowingExitConfirmDialog = false }
                    ) {
                        Text(
                            text = "繼續騎乘",
                            color = TopBarGreenDark,
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp
                        )
                    }
                }
            )
        }
    }
}

@Composable
private fun HandPositionCockpitCard(
    cue: WorkoutCue?,
    scale: Float,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .width((216 * scale).dp)
            .border(1.dp, CardBorder, RoundedCornerShape(16.dp)),
        shape = RoundedCornerShape(16.dp),
        color = Color.White,
        shadowElevation = 3.dp
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                text = "握把把位",
                fontSize = (16 * scale).sp,
                fontWeight = FontWeight.Bold,
                color = TextSecondary
            )

            Spacer(modifier = Modifier.height(8.dp))

            if (cue != null) {
                Image(
                    painter = painterResource(id = getHandPositionDrawableRes(cue.handPosition)),
                    contentDescription = cue.handPosition.localizedName,
                    modifier = Modifier.size((120 * scale).dp)
                )
            } else {
                Box(
                    modifier = Modifier
                        .size((120 * scale).dp)
                        .background(CardBorder.copy(alpha = 0.3f), CircleShape)
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = cue?.handPosition?.shortTitle ?: "1 號位",
                fontSize = (30 * scale).sp,
                fontWeight = FontWeight.Black,
                color = TopBarGreenDark,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Text(
                text = when (cue?.handPosition) {
                    HandPosition.POSITION_1 -> "平把中段"
                    HandPosition.POSITION_2 -> "橫桿轉折"
                    HandPosition.POSITION_3 -> "前端牛角"
                    null -> "平把中段"
                },
                fontSize = (16 * scale).sp,
                fontWeight = FontWeight.Bold,
                color = TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Spacer(modifier = Modifier.height(2.dp))

            Text(
                text = when (cue?.handPosition) {
                    HandPosition.POSITION_1 -> "雙手放近身平把"
                    HandPosition.POSITION_2 -> "手握橫桿轉折處"
                    HandPosition.POSITION_3 -> "雙手扣住前端牛角"
                    null -> "雙手放近身平把"
                },
                fontSize = (14 * scale).sp,
                color = TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun PostureFigureCockpitCard(
    cue: WorkoutCue?,
    onInfoClick: () -> Unit,
    scale: Float,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .width((216 * scale).dp)
            .border(1.dp, CardBorder, RoundedCornerShape(16.dp)),
        shape = RoundedCornerShape(16.dp),
        color = Color.White,
        shadowElevation = 3.dp
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable { onInfoClick() }
                    .padding(horizontal = 4.dp, vertical = 2.dp)
            ) {
                Text(
                    text = "騎乘姿勢",
                    fontSize = (16 * scale).sp,
                    fontWeight = FontWeight.Bold,
                    color = TextSecondary
                )
                Spacer(modifier = Modifier.width(4.dp))
                Icon(
                    Icons.Default.Info,
                    contentDescription = "姿勢說明",
                    tint = TopBarGreenDark,
                    modifier = Modifier.size(16.dp)
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            if (cue != null) {
                Image(
                    painter = painterResource(id = getPostureDrawableRes(cue.posture)),
                    contentDescription = cue.posture.localizedName,
                    modifier = Modifier.size((120 * scale).dp)
                )
            } else {
                Box(
                    modifier = Modifier
                        .size((120 * scale).dp)
                        .background(CardBorder.copy(alpha = 0.3f), CircleShape)
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = cue?.posture?.localizedName ?: "坐姿平路",
                fontSize = (30 * scale).sp,
                fontWeight = FontWeight.Black,
                color = TopBarGreenDark,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Text(
                text = "建議 ${cue?.targetRpm ?: 85} RPM",
                fontSize = (16 * scale).sp,
                fontWeight = FontWeight.Bold,
                color = TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Spacer(modifier = Modifier.height(2.dp))

            Text(
                text = when (cue?.posture) {
                    PostureType.SEATED_FLAT -> "基礎體能建立"
                    PostureType.STANDING_FLAT -> "核心穩定鍛鍊"
                    PostureType.SEATED_CLIMB -> "臀腿阻力爬坡"
                    PostureType.STANDING_CLIMB -> "重阻力站立攀登"
                    PostureType.JUMPS -> "動態抽車跳躍"
                    PostureType.SPRINT -> "極限全力衝刺"
                    PostureType.RECOVERY -> "緩和放鬆心率"
                    null -> "基礎體能建立"
                },
                fontSize = (14 * scale).sp,
                color = TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

private const val RIDER3D_TWO_COLUMN_MIN_WIDTH_DP = 700
private const val RIDER3D_GRID_COLUMNS = 4
private const val RIDER3D_QUICK_RANKS = 3

@Composable
private fun Rider3DViewPanelBody(
    host: String,
    rpmViewOn: Boolean,
    onRpmViewChange: (Boolean) -> Unit,
    onLineUp: () -> Unit,
    scale: Float
) {
    val scope = rememberCoroutineScope()
    var riders by remember { mutableStateOf<List<Rider3DRider>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }
    var loadFailed by remember { mutableStateOf(false) }
    var focusMessage by remember { mutableStateOf<String?>(null) }
    var stepperRank by remember { mutableIntStateOf(RIDER3D_QUICK_RANKS + 1) }

    fun reload() {
        isLoading = true
        scope.launch {
            val loaded = Rider3DClient.fetchUserTrainingInfos(host).data
            loadFailed = loaded == null
            riders = loaded ?: emptyList()
            isLoading = false
        }
    }

    fun focus(spec: Rider3DCommandSpec) {
        focusMessage = null
        scope.launch {
            val res = Rider3DClient.updateWorkoutInfo(host, spec, timeoutMs = 1500)
            if (!res.isSuccess) {
                focusMessage = rider3DFocusErrorMessage(res.errorCode)
                reload()
            }
        }
    }

    LaunchedEffect(Unit) { reload() }

    val canFocus = !isLoading && riders.isNotEmpty()
    val sectionTitleColor = if (canFocus) TextPrimary else TextMuted
    val sortedRiders = remember(riders) { rider3DRidersSortedByDeviceNo(riders) }
    val shownRank = clampedRider3DFocusRank(stepperRank, riders.size)

    val leftColumn: @Composable ColumnScope.() -> Unit = {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(text = "RPM 視圖", fontSize = (16 * scale).sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
            Switch(
                checked = rpmViewOn,
                onCheckedChange = onRpmViewChange,
                colors = SwitchDefaults.colors(
                    checkedTrackColor = TopBarGreenDark,
                    checkedThumbColor = Color.White,
                    uncheckedTrackColor = TextMuted,
                    uncheckedThumbColor = Color.White,
                    uncheckedBorderColor = TextSecondary
                )
            )
        }
        OutlinedButton(onClick = onLineUp, modifier = Modifier.fillMaxWidth()) {
            Text(text = "學員列隊", color = TopBarGreenDark, fontWeight = FontWeight.Bold, fontSize = (15 * scale).sp)
        }
        Text(text = "跟隨鏡頭後按「學員列隊」可回到全景", fontSize = (13 * scale).sp, color = TextSecondary)
        HorizontalDivider(color = CardBorder)
        Text(text = "跟隨名次", fontSize = (16 * scale).sp, fontWeight = FontWeight.SemiBold, color = sectionTitleColor)
        if (canFocus) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val quickRanks = rider3DFocusRankOptions(riders.size).take(RIDER3D_QUICK_RANKS)
                quickRanks.forEach { rank ->
                    OutlinedButton(
                        onClick = { focus(Rider3DCommandSpec(command = "focusrank", focusRank = rank)) },
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 4.dp)
                    ) {
                        Text(text = "第${rank}名", color = TopBarGreenDark, fontWeight = FontWeight.Bold, fontSize = (14 * scale).sp, maxLines = 1)
                    }
                }
                repeat(RIDER3D_QUICK_RANKS - quickRanks.size) { Spacer(modifier = Modifier.weight(1f)) }
            }
            if (riders.size > RIDER3D_QUICK_RANKS) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = { stepperRank = clampedRider3DFocusRank(shownRank - 1, riders.size) },
                        contentPadding = PaddingValues(horizontal = 12.dp)
                    ) {
                        Text(text = "−", color = TopBarGreenDark, fontWeight = FontWeight.Bold, fontSize = (18 * scale).sp)
                    }
                    Text(text = "第 $shownRank 名", fontSize = (18 * scale).sp, fontWeight = FontWeight.Bold, color = TextPrimary)
                    OutlinedButton(
                        onClick = { stepperRank = clampedRider3DFocusRank(shownRank + 1, riders.size) },
                        contentPadding = PaddingValues(horizontal = 12.dp)
                    ) {
                        Text(text = "＋", color = TopBarGreenDark, fontWeight = FontWeight.Bold, fontSize = (18 * scale).sp)
                    }
                }
                OutlinedButton(
                    onClick = { focus(Rider3DCommandSpec(command = "focusrank", focusRank = shownRank)) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(text = "跟隨", color = TopBarGreenDark, fontWeight = FontWeight.Bold, fontSize = (15 * scale).sp)
                }
            }
        }
    }

    val riderHeader: @Composable ColumnScope.() -> Unit = {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (!isLoading && !loadFailed) "跟隨學員（${riders.size} 人）" else "跟隨學員",
                fontSize = (16 * scale).sp,
                fontWeight = FontWeight.SemiBold,
                color = TextPrimary
            )
            TextButton(onClick = { reload() }, enabled = !isLoading) {
                Text(
                    text = "重新整理",
                    color = if (isLoading) TextMuted else TopBarGreenDark,
                    fontWeight = FontWeight.Bold,
                    fontSize = (14 * scale).sp
                )
            }
        }
        if (isLoading) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = TopBarGreenDark)
                Text(text = "讀取學員中…", fontSize = (14 * scale).sp, color = TextSecondary)
            }
        } else if (loadFailed) {
            Text(text = "無法讀取學員名單，請按重新整理", fontSize = (14 * scale).sp, color = AccentRed)
        } else if (riders.isEmpty()) {
            Text(text = "目前沒有學員登入", fontSize = (14 * scale).sp, color = TextSecondary)
        }
        focusMessage?.let { Text(text = it, fontSize = (14 * scale).sp, color = AccentRed) }
    }

    val riderGrid: @Composable ColumnScope.() -> Unit = {
        if (canFocus) {
            sortedRiders.chunked(RIDER3D_GRID_COLUMNS).forEach { rowRiders ->
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    rowRiders.forEach { rider ->
                        val enabled = rider.phone.isNotEmpty()
                        OutlinedButton(
                            onClick = { focus(Rider3DCommandSpec(command = "focususer", focusUserId = rider.phone)) },
                            enabled = enabled,
                            modifier = Modifier
                                .weight(1f)
                                .height((64 * scale).dp),
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp)
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    text = rider.deviceNo.ifEmpty { "—" },
                                    color = if (enabled) TopBarGreenDark else TextMuted,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = (22 * scale).sp,
                                    maxLines = 1
                                )
                                Text(
                                    text = rider.name.ifBlank { "—" },
                                    color = if (enabled) TextSecondary else TextMuted,
                                    fontSize = (12 * scale).sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                    repeat(RIDER3D_GRID_COLUMNS - rowRiders.size) { Spacer(modifier = Modifier.weight(1f)) }
                }
            }
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        if (maxWidth.value >= RIDER3D_TWO_COLUMN_MIN_WIDTH_DP) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(maxHeight.coerceAtMost(520.dp)),
                horizontalArrangement = Arrangement.spacedBy(24.dp)
            ) {
                Column(
                    modifier = Modifier
                        .width((280 * scale).dp)
                        .fillMaxHeight()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    content = leftColumn
                )
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    riderHeader()
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        content = riderGrid
                    )
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                leftColumn()
                HorizontalDivider(color = CardBorder)
                riderHeader()
                riderGrid()
            }
        }
    }
}

@Composable
private fun LiveSoundboardOverlay(
    scale: Float,
    scheduledEffects: List<com.fitnessrider.model.WorkoutSoundEffect>,
    onTriggerEffect: (com.fitnessrider.model.WorkoutSoundEffect) -> Unit,
    onTriggerPreset: (String) -> Unit,
    onTriggerCustom: (String) -> Unit,
    onStopAll: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val customFiles = remember { SoundEffectPlayer(context).listCustomFiles() }
    val orderedScheduled = remember(scheduledEffects) { sortedSoundEffects(scheduledEffects) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.35f))
            .clickable(onClick = onDismiss),
        contentAlignment = Alignment.Center
    ) {
        Card(
            modifier = Modifier
                .fillMaxWidth(0.86f)
                .widthIn(max = 860.dp)
                .heightIn(max = 560.dp)
                .pointerInput(Unit) { detectTapGestures { } },
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = CanvasWhite),
            border = BorderStroke(1.dp, CardBorder)
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(CardHeaderBackground)
                        .padding(horizontal = 18.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("🎛️", fontSize = (20 * scale).sp)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "現場音效盤",
                        fontSize = (18 * scale).sp,
                        fontWeight = FontWeight.Bold,
                        color = TextPrimary
                    )
                    Spacer(modifier = Modifier.weight(1f))
                    TextButton(onClick = onStopAll) {
                        Text(
                            text = "停止音效",
                            color = AccentRed,
                            fontWeight = FontWeight.Bold,
                            fontSize = (14 * scale).sp
                        )
                    }
                    TextButton(onClick = onDismiss) {
                        Text(
                            text = "關閉",
                            color = TopBarGreenDark,
                            fontWeight = FontWeight.Bold,
                            fontSize = (14 * scale).sp
                        )
                    }
                }
                HorizontalDivider(color = CardBorder)

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (orderedScheduled.isNotEmpty()) {
                        Text(
                            text = "本段預設音效",
                            fontSize = (13 * scale).sp,
                            fontWeight = FontWeight.Bold,
                            color = TextSecondary
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            orderedScheduled.take(4).forEach { effect ->
                                val sec = effect.offsetMs / 1000
                                SoundboardPadCard(
                                    emoji = soundEffectEmoji(effect.effectId),
                                    title = soundEffectDisplayTitle(effect),
                                    subtitle = String.format("%02d:%02d", sec / 60, sec % 60),
                                    accentColor = TopBarGreenDark,
                                    scale = scale,
                                    onClick = { onTriggerEffect(effect) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }

                    listOf(
                        SoundEffectCategory.MOTIVATION,
                        SoundEffectCategory.COUNTDOWN,
                        SoundEffectCategory.FUN
                    ).forEach { category ->
                        Text(
                            text = category.localizedTitle,
                            fontSize = (13 * scale).sp,
                            fontWeight = FontWeight.Bold,
                            color = TextSecondary
                        )
                        SoundEffectLibrary.presets(category).chunked(4).forEach { rowPresets ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                rowPresets.forEach { preset ->
                                    SoundboardPadCard(
                                        emoji = preset.emoji,
                                        title = preset.title,
                                        subtitle = null,
                                        accentColor = AccentOrange,
                                        scale = scale,
                                        onClick = { onTriggerPreset(preset.id) },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                repeat(4 - rowPresets.size) { Spacer(modifier = Modifier.weight(1f)) }
                            }
                        }
                    }

                    if (customFiles.isNotEmpty()) {
                        Text(
                            text = SoundEffectCategory.CUSTOM.localizedTitle,
                            fontSize = (13 * scale).sp,
                            fontWeight = FontWeight.Bold,
                            color = TextSecondary
                        )
                        customFiles.chunked(4).forEach { rowFiles ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                rowFiles.forEach { fileName ->
                                    val dotIdx = fileName.lastIndexOf('.')
                                    val title = if (dotIdx > 0) fileName.substring(0, dotIdx) else fileName
                                    SoundboardPadCard(
                                        emoji = "🔊",
                                        title = title,
                                        subtitle = null,
                                        accentColor = AccentBlue,
                                        scale = scale,
                                        onClick = { onTriggerCustom(fileName) },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                repeat(4 - rowFiles.size) { Spacer(modifier = Modifier.weight(1f)) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SoundboardPadCard(
    emoji: String,
    title: String,
    subtitle: String?,
    accentColor: Color,
    scale: Float,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .heightIn(min = (68 * scale).dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = accentColor.copy(alpha = 0.10f),
        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.6f))
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text(emoji, fontSize = (22 * scale).sp)
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = title,
                fontSize = (13 * scale).sp,
                fontWeight = FontWeight.Bold,
                color = TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    fontSize = (11 * scale).sp,
                    fontFamily = FontFamily.Monospace,
                    color = accentColor
                )
            }
        }
    }
}

private fun getPostureDrawableRes(posture: PostureType): Int {
    return when (posture) {
        PostureType.SEATED_FLAT -> R.drawable.icon_sit
        PostureType.STANDING_FLAT -> R.drawable.icon_stand
        PostureType.SEATED_CLIMB -> R.drawable.icon_sit_climbing
        PostureType.STANDING_CLIMB -> R.drawable.icon_stand_climbing
        PostureType.JUMPS -> R.drawable.icon_stand
        PostureType.SPRINT -> R.drawable.icon_stand_climbing
        PostureType.RECOVERY -> R.drawable.icon_sit
    }
}

private fun getHandPositionDrawableRes(position: HandPosition): Int {
    return when (position) {
        HandPosition.POSITION_1 -> R.drawable.icon_hand_position_1
        HandPosition.POSITION_2 -> R.drawable.icon_hand_position_2
        HandPosition.POSITION_3 -> R.drawable.icon_hand_position_3
    }
}

