package com.fitnessrider.audio

import android.content.Context
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.fitnessrider.data.ClassRepository
import com.fitnessrider.data.MusicSource
import com.fitnessrider.model.AppSettings
import com.fitnessrider.model.SoundEffectLibrary
import com.fitnessrider.model.WorkoutClass
import com.fitnessrider.model.WorkoutSegment
import com.fitnessrider.model.WorkoutSoundEffect
import com.fitnessrider.model.isStreamingSegment
import com.fitnessrider.model.shouldCorrectDuration
import com.fitnessrider.model.triggeredSoundEffects
import com.fitnessrider.model.withRecalculatedTotals
import com.google.firebase.crashlytics.FirebaseCrashlytics
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.roundToInt

object CrossfadeCalculator {
    fun calculateEqualPowerVolumes(progress: Double): Pair<Float, Float> {
        val t = progress.coerceIn(0.0, 1.0)
        val angle = t * (Math.PI / 2.0)
        val fadeOut = kotlin.math.cos(angle).toFloat()
        val fadeIn = kotlin.math.sin(angle).toFloat()
        return Pair(fadeOut, fadeIn)
    }

    fun effectiveDuration(
        requestedDuration: Double,
        segmentDuration: Double,
        isAutoPauseEnabled: Boolean,
        involvesStreaming: Boolean = false
    ): Double {
        if (involvesStreaming || isAutoPauseEnabled || requestedDuration <= 0.0 || segmentDuration <= 0.0) {
            return 0.0
        }
        return minOf(requestedDuration, segmentDuration * 0.5)
    }

    fun manualJumpFadeDuration(
        requestedDuration: Double,
        targetSegmentDuration: Double,
        isAutoPauseEnabled: Boolean,
        isPlaying: Boolean,
        involvesStreaming: Boolean = false
    ): Double {
        if (!isPlaying) return 0.0
        return effectiveDuration(requestedDuration, targetSegmentDuration, isAutoPauseEnabled, involvesStreaming)
    }

    fun manualTailVolume(startVolume: Float, progress: Double): Float {
        val (fadeOut, _) = calculateEqualPowerVolumes(progress)
        return startVolume * fadeOut
    }

    fun crossfadeHandoverElapsed(progress: Double, effectiveDuration: Double): Double {
        return progress.coerceIn(0.0, 1.0) * effectiveDuration
    }

    fun isIncomingTrackTheTail(activeVolume: Float, incomingVolume: Float): Boolean {
        return incomingVolume > activeVolume
    }
}

class CrossfadeFinishCoordinator(startSegmentIndex: Int = 0) {
    var activePlayerIndex: Int = 0
        private set
    var currentSegmentIndex: Int = startSegmentIndex
        private set
    var isCrossfading: Boolean = false
        private set
    private var isFinishingCrossfade = false

    fun beginNewClass(segmentIndex: Int) {
        currentSegmentIndex = segmentIndex
        isCrossfading = false
        isFinishingCrossfade = false
    }

    fun setSegmentIndex(index: Int) {
        currentSegmentIndex = index
    }

    fun swapActivePlayerForManualJump(segmentIndex: Int) {
        activePlayerIndex = 1 - activePlayerIndex
        currentSegmentIndex = segmentIndex
        isCrossfading = false
    }

    fun resolveManualJumpDuringCrossfade(segmentIndex: Int, flipActivePlayer: Boolean): Int {
        val tailPlayerIndex = if (flipActivePlayer) activePlayerIndex else 1 - activePlayerIndex
        if (flipActivePlayer) {
            activePlayerIndex = 1 - activePlayerIndex
        }
        currentSegmentIndex = segmentIndex
        isCrossfading = false
        return tailPlayerIndex
    }

    fun startCrossfade() {
        isCrossfading = true
    }

    fun cancelCrossfade() {
        isCrossfading = false
    }

    fun finishCrossfade(tearDownOldPlayer: () -> Unit): Boolean {
        if (!isCrossfading || isFinishingCrossfade) return false
        isFinishingCrossfade = true
        try {
            activePlayerIndex = 1 - activePlayerIndex
            isCrossfading = false
            currentSegmentIndex += 1
            tearDownOldPlayer()
        } finally {
            isFinishingCrossfade = false
        }
        return true
    }

    fun shouldHandleTrackEnded(endedPlayerIndex: Int): Boolean {
        return endedPlayerIndex == activePlayerIndex && !isFinishingCrossfade
    }
}

val PLAYBACK_RATE_RANGE = 0.80..1.20

const val STALL_REPORT_TICKS = 30

fun isPlaybackStalled(unchangedPositionTicks: Int): Boolean = unchangedPositionTicks >= STALL_REPORT_TICKS

class AudioEngineManager(private val context: Context) {
    private val playerA: ExoPlayer = ExoPlayer.Builder(context).build()
    private val playerB: ExoPlayer = ExoPlayer.Builder(context).build()
    private val crossfadeCoordinator = CrossfadeFinishCoordinator()

    private val activePlayerIndex: Int
        get() = crossfadeCoordinator.activePlayerIndex

    private val activePlayer: ExoPlayer
        get() = if (activePlayerIndex == 0) playerA else playerB

    private val incomingPlayer: ExoPlayer
        get() = if (activePlayerIndex == 0) playerB else playerA

    private val repository = ClassRepository(context)
    private val settings = AppSettings.getInstance(context)

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

    private val _isCrossfading = MutableStateFlow(false)
    val isCrossfading: StateFlow<Boolean> = _isCrossfading.asStateFlow()

    private val _currentRate = MutableStateFlow(1.0)
    val currentRate: StateFlow<Double> = _currentRate.asStateFlow()

    private val _currentOffsetSeconds = MutableStateFlow(0.0)
    val currentOffsetSeconds: StateFlow<Double> = _currentOffsetSeconds.asStateFlow()

    private val _currentDurationSeconds = MutableStateFlow(0.0)
    val currentDurationSeconds: StateFlow<Double> = _currentDurationSeconds.asStateFlow()

    private val _currentSegmentIndex = MutableStateFlow(0)
    val currentSegmentIndex: StateFlow<Int> = _currentSegmentIndex.asStateFlow()

    private val _lastTriggeredSoundEffect = MutableStateFlow<WorkoutSoundEffect?>(null)
    val lastTriggeredSoundEffect: StateFlow<WorkoutSoundEffect?> = _lastTriggeredSoundEffect.asStateFlow()

    var currentClass: WorkoutClass? = null
        private set

    val currentSegment: WorkoutSegment?
        get() {
            val c = currentClass ?: return null
            val idx = _currentSegmentIndex.value
            return if (idx in c.segments.indices) c.segments[idx] else null
        }

    private var progressJob: Job? = null
    private var sfxBannerJob: Job? = null
    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private val soundEffectPlayer = SoundEffectPlayer(context)
    private var playerVolumes = floatArrayOf(1.0f, 1.0f)
    private var sfxDuckMultiplier = 1.0f
    private var lastSfxCheckOffsetMs = -1
    private val triggeredSfxIds = mutableSetOf<String>()

    private var lastBeepSecond = -1
    private var lastObservedPositionMs = -1L
    private var unchangedPositionTicks = 0
    private var stallReportedForSegment = -1

    private var manualTailPlayerIndex: Int? = null
    private var manualTailDuration: Double = 0.0
    private var manualTailElapsed: Double = 0.0
    private var manualTailStartVolume: Float = 1.0f

    private fun manualTailPlayerOrNull(): ExoPlayer? =
        manualTailPlayerIndex?.let { if (it == 0) playerA else playerB }

    private fun breadcrumb(message: String) {
        FirebaseCrashlytics.getInstance().log(
            "$message | seg=${_currentSegmentIndex.value} active=$activePlayerIndex rate=${_currentRate.value} " +
                "pos=${"%.1f".format(_currentOffsetSeconds.value)}/${"%.1f".format(_currentDurationSeconds.value)} " +
                "playing=${_isPlaying.value} xfade=${_isCrossfading.value} tail=$manualTailPlayerIndex"
        )
    }

    init {
        setupPlayerListener(playerA, 0)
        setupPlayerListener(playerB, 1)
        soundEffectPlayer.onDuckingChanged = { isDucking ->
            applySoundEffectDucking(isDucking)
        }
    }

    private fun playerIndexFor(player: ExoPlayer): Int = if (player === playerA) 0 else 1

    private fun setLogicalVolume(playerIndex: Int, volume: Float) {
        val clamped = volume.coerceIn(0f, 1f)
        playerVolumes[playerIndex] = clamped
        val player = if (playerIndex == 0) playerA else playerB
        player.volume = clamped * sfxDuckMultiplier
    }

    private fun getLogicalVolume(playerIndex: Int): Float = playerVolumes[playerIndex]

    private fun applySoundEffectDucking(isDucking: Boolean) {
        sfxDuckMultiplier = if (isDucking) 0.22f else 1.0f
        playerA.volume = playerVolumes[0] * sfxDuckMultiplier
        playerB.volume = playerVolumes[1] * sfxDuckMultiplier
    }

    private fun resetSoundEffectTriggerState(initialOffsetMs: Int = -1) {
        lastSfxCheckOffsetMs = initialOffsetMs
        triggeredSfxIds.clear()
    }

    private fun setupPlayerListener(player: ExoPlayer, playerIndex: Int) {
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (playerIndex == activePlayerIndex) {
                    _isPlaying.value = isPlaying
                    if (isPlaying) {
                        startProgressTracking()
                    } else if (!playerA.isPlaying && !playerB.isPlaying) {
                        stopProgressTracking()
                    }
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                breadcrumb("playerError player=$playerIndex code=${error.errorCodeName}")
                FirebaseCrashlytics.getInstance().recordException(error)
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                breadcrumb("playbackState player=$playerIndex state=$playbackState")
                if (playbackState == Player.STATE_ENDED) {
                    handleTrackEnded(playerIndex)
                }
            }
        })
    }

    fun loadClass(workoutClass: WorkoutClass, startIndex: Int = 0) {
        breadcrumb("loadClass segments=${workoutClass.segments.size} start=$startIndex")
        currentClass = workoutClass
        val clampedIndex = startIndex.coerceIn(0, (workoutClass.segments.size - 1).coerceAtLeast(0))
        crossfadeCoordinator.beginNewClass(clampedIndex)
        _currentSegmentIndex.value = clampedIndex
        cancelCrossfade()
        clearManualTail()
        incomingPlayer.clearMediaItems()
        loadCurrentSegment()
    }

    private fun loadCurrentSegment() {
        val segment = currentSegment ?: return
        resetSoundEffectTriggerState()
        setRate(if (isStreamingSegment(segment)) 1.0 else segment.playbackRate)
        loadSegmentOnPlayer(activePlayer, segment)
        setLogicalVolume(activePlayerIndex, 1.0f)
        _currentDurationSeconds.value = (segment.durationMs / 1000.0)
        _currentOffsetSeconds.value = 0.0
    }

    private fun loadSegmentOnPlayer(player: ExoPlayer, segment: WorkoutSegment) {
        if (segment.musicFileName.isNotBlank() && MusicSource.exists(context, repository, segment.musicFileName)) {
            val mediaItem = MediaItem.fromUri(MusicSource.resolveUri(repository, segment.musicFileName))
            player.setMediaItem(mediaItem)
            player.prepare()
        } else {
            player.clearMediaItems()
        }
    }

    fun play() {
        breadcrumb("play")
        if (currentSegment != null) {
            val hasAudio = currentSegment?.musicFileName?.isNotBlank() == true &&
                MusicSource.exists(context, repository, currentSegment!!.musicFileName)
            if (hasAudio) {
                activePlayer.play()
            }
            if (_isCrossfading.value && incomingPlayer.mediaItemCount > 0) {
                incomingPlayer.play()
            }
            manualTailPlayerOrNull()?.let { tailPlayer ->
                if (tailPlayer.mediaItemCount > 0) tailPlayer.play()
            }
            _isPlaying.value = true
            startProgressTracking()
        }
    }

    fun pause() {
        breadcrumb("pause")
        activePlayer.pause()
        if (_isCrossfading.value) {
            incomingPlayer.pause()
        }
        manualTailPlayerOrNull()?.pause()
        _isPlaying.value = false
        stopProgressTracking()
    }

    fun togglePlayPause() {
        if (_isPlaying.value) pause() else play()
    }

    fun seekTo(seconds: Double) {
        breadcrumb("seekTo $seconds")
        cancelCrossfade()
        clearManualTail()
        val clamped = seconds.coerceIn(0.0, _currentDurationSeconds.value)
        _currentOffsetSeconds.value = clamped
        val initialOffsetMs = if (clamped <= 0.0) -1 else (clamped * 1000).toInt()
        resetSoundEffectTriggerState(initialOffsetMs)
        if (activePlayer.mediaItemCount > 0) {
            activePlayer.seekTo((clamped * 1000).toLong())
        }
    }

    fun seekBy(deltaSeconds: Double) {
        seekTo(_currentOffsetSeconds.value + deltaSeconds)
    }

    fun adjustRatePercent(deltaPercent: Double) {
        val newRate = _currentRate.value + (deltaPercent / 100.0)
        setRate(newRate)
    }

    fun setRate(rate: Double) {
        val clamped = (rate.coerceIn(PLAYBACK_RATE_RANGE) * 100).roundToInt() / 100.0
        _currentRate.value = clamped
        breadcrumb("setRate requested=$rate")
        activePlayer.playbackParameters = PlaybackParameters(clamped.toFloat(), 1.0f)
    }

    fun resetRate() {
        setRate(1.0)
    }

    fun nextSegment() {
        val c = currentClass ?: return
        if (crossfadeCoordinator.currentSegmentIndex < c.segments.size - 1) {
            jumpToSegment(crossfadeCoordinator.currentSegmentIndex + 1)
        }
    }

    fun previousSegment() {
        if (_currentOffsetSeconds.value > 3.0) {
            seekTo(0.0)
        } else if (crossfadeCoordinator.currentSegmentIndex > 0) {
            jumpToSegment(crossfadeCoordinator.currentSegmentIndex - 1)
        } else {
            seekTo(0.0)
        }
    }

    fun jumpToSegment(index: Int) {
        val c = currentClass ?: return
        if (index !in c.segments.indices) return

        breadcrumb("jumpToSegment target=$index")
        val targetSegment = c.segments[index]
        val fadeDuration = CrossfadeCalculator.manualJumpFadeDuration(
            requestedDuration = settings.crossfadeDurationSeconds,
            targetSegmentDuration = targetSegment.durationMs / 1000.0,
            isAutoPauseEnabled = settings.isAutoPauseBetweenSegmentsEnabled,
            isPlaying = _isPlaying.value,
            involvesStreaming = isStreamingSegment(targetSegment) || currentSegment?.let(::isStreamingSegment) == true
        )

        if (fadeDuration <= 0.0) {
            cancelCrossfade()
            clearManualTail()
            crossfadeCoordinator.setSegmentIndex(index)
            _currentSegmentIndex.value = index
            loadCurrentSegment()
            if (_isPlaying.value) play()
            return
        }

        if (crossfadeCoordinator.isCrossfading && index == crossfadeCoordinator.currentSegmentIndex + 1) {
            handoverAutoCrossfadeToManualTail(index)
            return
        }

        if (crossfadeCoordinator.isCrossfading) {
            jumpDuringCrossfadeToOtherSegment(index, targetSegment, fadeDuration)
            return
        }

        val tailStartVolume = getLogicalVolume(activePlayerIndex)
        clearManualTail()
        val tailPlayerIndex = crossfadeCoordinator.activePlayerIndex
        crossfadeCoordinator.swapActivePlayerForManualJump(index)
        _currentSegmentIndex.value = index
        resetSoundEffectTriggerState()

        setRate(targetSegment.playbackRate)
        loadSegmentOnPlayer(activePlayer, targetSegment)
        setLogicalVolume(activePlayerIndex, 0.0f)
        _currentDurationSeconds.value = targetSegment.durationMs / 1000.0
        _currentOffsetSeconds.value = 0.0

        manualTailPlayerIndex = tailPlayerIndex
        manualTailDuration = fadeDuration
        manualTailElapsed = 0.0
        manualTailStartVolume = tailStartVolume
        setLogicalVolume(tailPlayerIndex, tailStartVolume)

        val hasAudio = targetSegment.musicFileName.isNotBlank() &&
            MusicSource.exists(context, repository, targetSegment.musicFileName)
        if (hasAudio) {
            activePlayer.play()
        }
        startProgressTracking()
    }

    private fun handoverAutoCrossfadeToManualTail(targetIndex: Int) {
        val effectiveCrossfade = CrossfadeCalculator.effectiveDuration(
            requestedDuration = settings.crossfadeDurationSeconds,
            segmentDuration = _currentDurationSeconds.value,
            isAutoPauseEnabled = settings.isAutoPauseBetweenSegmentsEnabled
        )
        val remaining = (_currentDurationSeconds.value - _currentOffsetSeconds.value).coerceAtLeast(0.0)
        val progress = if (effectiveCrossfade > 0.0) {
            (1.0 - (remaining / effectiveCrossfade)).coerceIn(0.0, 1.0)
        } else {
            1.0
        }
        val elapsed = CrossfadeCalculator.crossfadeHandoverElapsed(progress, effectiveCrossfade)

        val oldActivePlayer = activePlayer
        val newActivePlayer = incomingPlayer
        val tailPlayerIndex = crossfadeCoordinator.resolveManualJumpDuringCrossfade(targetIndex, flipActivePlayer = true)

        _isCrossfading.value = false
        _currentSegmentIndex.value = targetIndex
        resetSoundEffectTriggerState((elapsed * 1000).toInt())

        val newSegment = currentSegment
        if (newSegment != null) {
            _currentRate.value = newSegment.playbackRate
        }
        _currentDurationSeconds.value = if (newActivePlayer.mediaItemCount > 0 && newActivePlayer.duration > 0) {
            newActivePlayer.duration / 1000.0
        } else {
            (newSegment?.durationMs ?: 0) / 1000.0
        }
        _currentOffsetSeconds.value = elapsed

        manualTailPlayerIndex = tailPlayerIndex
        manualTailDuration = effectiveCrossfade
        manualTailElapsed = elapsed
        manualTailStartVolume = 1.0f

        val (_, fadeIn) = CrossfadeCalculator.calculateEqualPowerVolumes(progress)
        setLogicalVolume(playerIndexFor(oldActivePlayer), CrossfadeCalculator.manualTailVolume(1.0f, progress))
        setLogicalVolume(playerIndexFor(newActivePlayer), fadeIn)
    }

    private fun jumpDuringCrossfadeToOtherSegment(index: Int, targetSegment: WorkoutSegment, fadeDuration: Double) {
        val activeVolume = getLogicalVolume(activePlayerIndex)
        val incomingVolume = getLogicalVolume(playerIndexFor(incomingPlayer))
        val incomingIsTail = CrossfadeCalculator.isIncomingTrackTheTail(activeVolume, incomingVolume)
        val tailStartVolume = if (incomingIsTail) incomingVolume else activeVolume

        val tailPlayerIndex = crossfadeCoordinator.resolveManualJumpDuringCrossfade(index, flipActivePlayer = !incomingIsTail)

        _isCrossfading.value = false
        _currentSegmentIndex.value = index
        resetSoundEffectTriggerState()

        setRate(targetSegment.playbackRate)
        loadSegmentOnPlayer(activePlayer, targetSegment)
        setLogicalVolume(activePlayerIndex, 0.0f)
        _currentDurationSeconds.value = targetSegment.durationMs / 1000.0
        _currentOffsetSeconds.value = 0.0

        manualTailPlayerIndex = tailPlayerIndex
        manualTailDuration = fadeDuration
        manualTailElapsed = 0.0
        manualTailStartVolume = tailStartVolume
        setLogicalVolume(tailPlayerIndex, tailStartVolume)

        val hasAudio = targetSegment.musicFileName.isNotBlank() &&
            MusicSource.exists(context, repository, targetSegment.musicFileName)
        if (hasAudio) {
            activePlayer.play()
        }
    }

    private fun clearManualTail() {
        manualTailPlayerOrNull()?.let { tailPlayer ->
            tailPlayer.pause()
            tailPlayer.clearMediaItems()
            setLogicalVolume(playerIndexFor(tailPlayer), 1.0f)
        }
        manualTailPlayerIndex = null
        manualTailDuration = 0.0
        manualTailElapsed = 0.0
        manualTailStartVolume = 1.0f
        setLogicalVolume(activePlayerIndex, 1.0f)
    }

    private fun updateManualTail() {
        val tailPlayer = manualTailPlayerOrNull() ?: return
        manualTailElapsed += 0.1
        val progress = if (manualTailDuration > 0.0) manualTailElapsed / manualTailDuration else 1.0
        if (progress >= 1.0) {
            clearManualTail()
            return
        }
        val (_, fadeIn) = CrossfadeCalculator.calculateEqualPowerVolumes(progress)
        setLogicalVolume(playerIndexFor(tailPlayer), CrossfadeCalculator.manualTailVolume(manualTailStartVolume, progress))
        setLogicalVolume(activePlayerIndex, fadeIn)
    }

    private fun startCrossfade(effectiveDuration: Double) {
        val c = currentClass ?: return
        val nextIndex = crossfadeCoordinator.currentSegmentIndex + 1
        if (nextIndex >= c.segments.size) return

        breadcrumb("startCrossfade duration=$effectiveDuration")
        crossfadeCoordinator.startCrossfade()
        _isCrossfading.value = true
        val nextSegment = c.segments[nextIndex]

        loadSegmentOnPlayer(incomingPlayer, nextSegment)
        incomingPlayer.playbackParameters = PlaybackParameters(nextSegment.playbackRate.toFloat(), 1.0f)
        setLogicalVolume(playerIndexFor(incomingPlayer), 0.0f)

        val hasIncomingAudio = nextSegment.musicFileName.isNotBlank() &&
            MusicSource.exists(context, repository, nextSegment.musicFileName)
        if (hasIncomingAudio) {
            incomingPlayer.play()
        }

        val remaining = (_currentDurationSeconds.value - _currentOffsetSeconds.value).coerceAtLeast(0.0)
        val progress = 1.0 - (remaining / effectiveDuration)
        val (fadeOut, fadeIn) = CrossfadeCalculator.calculateEqualPowerVolumes(progress)
        setLogicalVolume(activePlayerIndex, fadeOut)
        setLogicalVolume(playerIndexFor(incomingPlayer), fadeIn)
    }

    private fun updateCrossfade(effectiveDuration: Double, remaining: Double) {
        if (remaining <= 0.0) {
            finishCrossfade(effectiveDuration)
            return
        }

        val progress = 1.0 - (remaining / effectiveDuration)
        val (fadeOut, fadeIn) = CrossfadeCalculator.calculateEqualPowerVolumes(progress)
        setLogicalVolume(activePlayerIndex, fadeOut)
        setLogicalVolume(playerIndexFor(incomingPlayer), fadeIn)
    }

    private fun finishCrossfade(effectiveDuration: Double) {
        val oldPlayer = activePlayer
        val newPlayer = incomingPlayer

        val didFinish = crossfadeCoordinator.finishCrossfade {
            oldPlayer.pause()
            oldPlayer.clearMediaItems()
            setLogicalVolume(playerIndexFor(oldPlayer), 1.0f)
            setLogicalVolume(playerIndexFor(newPlayer), 1.0f)
        }
        if (!didFinish) return
        breadcrumb("finishCrossfade")

        _isCrossfading.value = false
        _currentSegmentIndex.value = crossfadeCoordinator.currentSegmentIndex
        resetSoundEffectTriggerState((effectiveDuration * 1000).toInt())

        val newSegment = currentSegment
        if (newSegment != null) {
            _currentRate.value = newSegment.playbackRate
            if (newPlayer.mediaItemCount > 0 && newPlayer.duration > 0) {
                _currentDurationSeconds.value = newPlayer.duration / 1000.0
                _currentOffsetSeconds.value = newPlayer.currentPosition / 1000.0
            } else {
                _currentDurationSeconds.value = newSegment.durationMs / 1000.0
                _currentOffsetSeconds.value = effectiveDuration
            }
        }
    }

    fun cancelCrossfade() {
        if (!crossfadeCoordinator.isCrossfading) return
        crossfadeCoordinator.cancelCrossfade()
        _isCrossfading.value = false
        incomingPlayer.pause()
        incomingPlayer.clearMediaItems()
        setLogicalVolume(playerIndexFor(incomingPlayer), 1.0f)
        setLogicalVolume(activePlayerIndex, 1.0f)
    }

    private fun handleTrackEnded(endedPlayerIndex: Int) {
        if (!crossfadeCoordinator.shouldHandleTrackEnded(endedPlayerIndex)) return
        breadcrumb("trackEnded player=$endedPlayerIndex")

        if (crossfadeCoordinator.isCrossfading) {
            val effectiveCrossfade = CrossfadeCalculator.effectiveDuration(
                requestedDuration = settings.crossfadeDurationSeconds,
                segmentDuration = _currentDurationSeconds.value,
                isAutoPauseEnabled = settings.isAutoPauseBetweenSegmentsEnabled
            )
            finishCrossfade(effectiveCrossfade)
            return
        }

        val c = currentClass ?: return
        if (settings.isAutoPauseBetweenSegmentsEnabled) {
            pause()
            if (crossfadeCoordinator.currentSegmentIndex < c.segments.size - 1) {
                crossfadeCoordinator.setSegmentIndex(crossfadeCoordinator.currentSegmentIndex + 1)
                _currentSegmentIndex.value = crossfadeCoordinator.currentSegmentIndex
                loadCurrentSegment()
            }
        } else {
            if (crossfadeCoordinator.currentSegmentIndex < c.segments.size - 1) {
                crossfadeCoordinator.setSegmentIndex(crossfadeCoordinator.currentSegmentIndex + 1)
                _currentSegmentIndex.value = crossfadeCoordinator.currentSegmentIndex
                loadCurrentSegment()
                play()
            } else {
                pause()
                seekTo(0.0)
            }
        }
    }

    private fun startProgressTracking() {
        progressJob?.cancel()
        progressJob = scope.launch {
            while (isActive && _isPlaying.value) {
                val currentSec = if (activePlayer.mediaItemCount > 0 && activePlayer.duration > 0) {
                    activePlayer.currentPosition / 1000.0
                } else {
                    _currentOffsetSeconds.value + (0.1 * _currentRate.value)
                }

                val totalSec = if (activePlayer.mediaItemCount > 0 && activePlayer.duration > 0) {
                    activePlayer.duration / 1000.0
                } else {
                    _currentDurationSeconds.value
                }

                _currentOffsetSeconds.value = currentSec
                _currentDurationSeconds.value = totalSec
                reportStallIfNeeded()
                if (activePlayer.mediaItemCount > 0) {
                    correctSegmentDurationIfNeeded(activePlayer.duration)
                }

                if (manualTailPlayerIndex != null) {
                    updateManualTail()
                }

                val c = currentClass
                val hasNext = c != null && _currentSegmentIndex.value < c.segments.size - 1
                val nextSegment = c?.segments?.getOrNull(_currentSegmentIndex.value + 1)
                val effectiveCrossfade = CrossfadeCalculator.effectiveDuration(
                    requestedDuration = settings.crossfadeDurationSeconds,
                    segmentDuration = totalSec,
                    isAutoPauseEnabled = settings.isAutoPauseBetweenSegmentsEnabled,
                    involvesStreaming = currentSegment?.let(::isStreamingSegment) == true ||
                        (nextSegment != null && isStreamingSegment(nextSegment))
                )

                val remaining = totalSec - currentSec

                if (!_isCrossfading.value) {
                    if (effectiveCrossfade > 0.0 && hasNext && remaining <= effectiveCrossfade) {
                        if (manualTailPlayerIndex != null) {
                            clearManualTail()
                        }
                        startCrossfade(effectiveCrossfade)
                    } else if (remaining <= 0.0) {
                        handleTrackEnded(activePlayerIndex)
                        break
                    }
                } else {
                    updateCrossfade(effectiveCrossfade, remaining)
                }

                checkCueCountdown()
                checkScheduledSoundEffects()
                delay(100)
            }
        }
    }

    fun correctStreamingDuration(durationMs: Int) {
        val segment = currentSegment ?: return
        if (!isStreamingSegment(segment) || !shouldCorrectDuration(segment.durationMs, durationMs)) return
        correctSegmentDurationIfNeeded(durationMs.toLong())
        _currentDurationSeconds.value = durationMs / 1000.0
    }

    private fun correctSegmentDurationIfNeeded(playerDurationMs: Long) {
        val workoutClass = currentClass ?: return
        val index = _currentSegmentIndex.value
        val segment = workoutClass.segments.getOrNull(index) ?: return
        if (playerDurationMs > Int.MAX_VALUE || !shouldCorrectDuration(segment.durationMs, playerDurationMs.toInt())) return
        val correctedDuration = playerDurationMs.toInt()
        currentClass = workoutClass.copy(
            segments = workoutClass.segments.toMutableList().also { it[index] = segment.copy(durationMs = correctedDuration) }
        ).withRecalculatedTotals()
        scope.launch(Dispatchers.IO) { repository.updateSegmentTrack(segment.id, correctedDuration, null) }
    }

    private fun reportStallIfNeeded() {
        if (activePlayer.mediaItemCount == 0) {
            unchangedPositionTicks = 0
            return
        }
        val positionMs = activePlayer.currentPosition
        unchangedPositionTicks = if (positionMs == lastObservedPositionMs) unchangedPositionTicks + 1 else 0
        lastObservedPositionMs = positionMs
        val segmentIndex = _currentSegmentIndex.value
        if (isPlaybackStalled(unchangedPositionTicks) && stallReportedForSegment != segmentIndex) {
            stallReportedForSegment = segmentIndex
            breadcrumb("stall state=${activePlayer.playbackState} isPlaying=${activePlayer.isPlaying} error=${activePlayer.playerError?.errorCodeName}")
            FirebaseCrashlytics.getInstance().recordException(IllegalStateException("Audio position stalled while HUD is playing"))
        }
    }

    private fun stopProgressTracking() {
        progressJob?.cancel()
        progressJob = null
    }

    private fun checkCueCountdown() {
        val seg = currentSegment ?: return
        val isBeepEnabled = settings.isCountdownBeepEnabled
        val isHapticEnabled = settings.isHapticFeedbackEnabled
        if (!isBeepEnabled && !isHapticEnabled) return

        val currentMs = (_currentOffsetSeconds.value * 1000).toInt()

        for (cue in seg.cues) {
            val diff = cue.offsetMs - currentMs
            if (diff in 1..3100) {
                val secLeft = (diff + 500) / 1000
                if (secLeft != lastBeepSecond && secLeft in 1..3) {
                    lastBeepSecond = secLeft
                    if (isBeepEnabled) {
                        CueCountdownBeepPlayer.playCountdownBeep(secLeft)
                    }
                    if (isHapticEnabled) {
                        HapticFeedbackManager.playCountdownTick(context)
                    }
                }
                break
            } else if (diff in -500..0) {
                if (lastBeepSecond != 0) {
                    lastBeepSecond = 0
                    if (isBeepEnabled) {
                        CueCountdownBeepPlayer.playActionStartBeep()
                    }
                    if (isHapticEnabled) {
                        HapticFeedbackManager.playActionStartImpact(context)
                    }
                }
            }
        }
    }

    private fun checkScheduledSoundEffects() {
        val seg = currentSegment ?: return
        val currentMs = (_currentOffsetSeconds.value * 1000).toInt()
        val matches = triggeredSoundEffects(
            effects = seg.soundEffects,
            previousOffsetMs = lastSfxCheckOffsetMs,
            currentOffsetMs = currentMs,
            triggeredIds = triggeredSfxIds
        )
        lastSfxCheckOffsetMs = currentMs
        for (effect in matches) {
            triggeredSfxIds.add(effect.id)
            playSoundEffect(effect)
        }
    }

    fun playSoundEffect(effect: WorkoutSoundEffect) {
        soundEffectPlayer.play(effect)
        showTriggeredSoundEffectBanner(effect)
    }

    fun playPresetSoundEffect(effectId: String) {
        val preset = SoundEffectLibrary.preset(effectId) ?: return
        playSoundEffect(
            WorkoutSoundEffect(
                segmentId = currentSegment?.id ?: "",
                offsetMs = (_currentOffsetSeconds.value * 1000).toInt(),
                effectId = preset.id,
                title = preset.title
            )
        )
    }

    fun playCustomSoundEffect(fileName: String) {
        val dotIndex = fileName.lastIndexOf('.')
        val cleanTitle = if (dotIndex > 0) fileName.substring(0, dotIndex) else fileName
        playSoundEffect(
            WorkoutSoundEffect(
                segmentId = currentSegment?.id ?: "",
                offsetMs = (_currentOffsetSeconds.value * 1000).toInt(),
                effectId = SoundEffectLibrary.CUSTOM_EFFECT_ID,
                title = cleanTitle,
                customFileName = fileName
            )
        )
    }

    fun stopAllSoundEffects() {
        soundEffectPlayer.stopAll()
        sfxBannerJob?.cancel()
        _lastTriggeredSoundEffect.value = null
    }

    private fun showTriggeredSoundEffectBanner(effect: WorkoutSoundEffect) {
        _lastTriggeredSoundEffect.value = effect
        sfxBannerJob?.cancel()
        sfxBannerJob = scope.launch {
            delay(2600)
            if (_lastTriggeredSoundEffect.value?.id == effect.id) {
                _lastTriggeredSoundEffect.value = null
            }
        }
    }

    fun release() {
        stopProgressTracking()
        stopAllSoundEffects()
        playerA.release()
        playerB.release()
    }
}
