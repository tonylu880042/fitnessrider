package com.fitnessrider.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.audiofx.LoudnessEnhancer
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import com.fitnessrider.R
import com.fitnessrider.data.ClassRepository
import com.fitnessrider.model.SoundEffectLibrary
import com.fitnessrider.model.WorkoutSoundEffect
import com.fitnessrider.model.customSoundEffectFileNames
import com.fitnessrider.ui.editor.resolveUniqueMusicFileName
import java.io.File
import java.io.FileOutputStream
import java.util.Collections
import java.util.IdentityHashMap

class SoundEffectPlayer(private val context: Context) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val activePlayers: MutableSet<MediaPlayer> = Collections.synchronizedSet(mutableSetOf())
    private val enhancers: MutableMap<MediaPlayer, LoudnessEnhancer> =
        Collections.synchronizedMap(IdentityHashMap())
    private val soundEffectsDir: File
        get() = ClassRepository(context).soundEffectsDirectory

    var onDuckingChanged: ((Boolean) -> Unit)? = null

    private fun rawResIdForPreset(effectId: String): Int? = when (effectId) {
        "cheer" -> R.raw.sfx_cheer
        "applause" -> R.raw.sfx_applause
        "stadium_cheer" -> R.raw.sfx_stadium_cheer
        "small_applause" -> R.raw.sfx_small_applause
        "fanfare" -> R.raw.sfx_fanfare
        "level_up" -> R.raw.sfx_level_up
        "victory" -> R.raw.sfx_victory
        "success_chime" -> R.raw.sfx_success_chime
        "countdown_beep" -> R.raw.sfx_countdown_beep
        "countdown5" -> R.raw.sfx_countdown5
        "whistle" -> R.raw.sfx_whistle
        "airhorn" -> R.raw.sfx_airhorn
        "bell" -> R.raw.sfx_bell
        "heartbeat" -> R.raw.sfx_heartbeat
        "drumroll" -> R.raw.sfx_drumroll
        "boing" -> R.raw.sfx_boing
        "fail_trombone" -> R.raw.sfx_fail_trombone
        "duck" -> R.raw.sfx_duck
        "laser" -> R.raw.sfx_laser
        else -> null
    }

    fun play(effect: WorkoutSoundEffect) {
        if (effect.customFileName.isNotBlank()) {
            playCustomFile(effect.customFileName)
        } else {
            playPreset(effect.effectId)
        }
    }

    fun playPreset(effectId: String) {
        val resId = rawResIdForPreset(effectId) ?: return
        try {
            val afd = context.resources.openRawResourceFd(resId) ?: return
            val player = MediaPlayer()
            player.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            player.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
            afd.close()
            startPlayer(player)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    fun playCustomFile(fileName: String) {
        val file = File(soundEffectsDir, fileName)
        if (!file.exists()) return
        try {
            val player = MediaPlayer()
            player.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            player.setDataSource(file.absolutePath)
            startPlayer(player)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun startPlayer(player: MediaPlayer) {
        player.setOnCompletionListener { finished ->
            releasePlayer(finished)
        }
        player.setOnErrorListener { failed, _, _ ->
            releasePlayer(failed)
            true
        }
        player.prepare()
        player.setVolume(1.0f, 1.0f)
        attachLoudnessBoost(player)
        activePlayers.add(player)
        notifyDucking()
        player.start()
    }

    private fun attachLoudnessBoost(player: MediaPlayer) {
        try {
            val enhancer = LoudnessEnhancer(player.audioSessionId)
            enhancer.setTargetGain(400)
            enhancer.enabled = true
            enhancers[player] = enhancer
        } catch (_: Throwable) {
        }
    }

    private fun releaseEnhancer(player: MediaPlayer) {
        val enhancer = enhancers.remove(player) ?: return
        try {
            enhancer.enabled = false
            enhancer.release()
        } catch (_: Throwable) {
        }
    }

    private fun releasePlayer(player: MediaPlayer) {
        activePlayers.remove(player)
        releaseEnhancer(player)
        try {
            if (player.isPlaying) {
                player.stop()
            }
        } catch (_: IllegalStateException) {
        }
        try {
            player.release()
        } catch (_: Exception) {
        }
        notifyDucking()
    }

    fun stopAll() {
        val snapshot = activePlayers.toList()
        activePlayers.clear()
        snapshot.forEach { player ->
            releaseEnhancer(player)
            try {
                if (player.isPlaying) player.stop()
            } catch (_: IllegalStateException) {
            }
            try {
                player.release()
            } catch (_: Exception) {
            }
        }
        notifyDucking()
    }

    private fun notifyDucking() {
        val isDucking = activePlayers.isNotEmpty()
        mainHandler.post {
            onDuckingChanged?.invoke(isDucking)
        }
    }

    fun listCustomFiles(): List<String> =
        customSoundEffectFileNames(soundEffectsDir.list()?.toList().orEmpty())

    fun deleteCustomFile(fileName: String): Boolean {
        val target = File(soundEffectsDir, fileName)
        return target.exists() && target.delete()
    }

    fun importCustomFile(uri: Uri): String? {
        return try {
            val rawName = resolveDisplayName(uri) ?: "custom_sfx_${System.currentTimeMillis()}.mp3"
            val sanitizedName = rawName.replace("/", "_")
            val finalBaseName = if (SoundEffectLibrary.isSupportedAudioFileName(sanitizedName)) {
                sanitizedName
            } else {
                "$sanitizedName.mp3"
            }
            val existing = soundEffectsDir.list()?.toSet() ?: emptySet()
            val uniqueName = resolveUniqueMusicFileName(finalBaseName, existing)
            val destFile = File(soundEffectsDir, uniqueName)
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(destFile).use { output ->
                    input.copyTo(output)
                }
            } ?: return null
            if (destFile.length() <= 0L) {
                destFile.delete()
                return null
            }
            uniqueName
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    private fun resolveDisplayName(uri: Uri): String? {
        if (uri.scheme == "file") {
            return uri.lastPathSegment
        }
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) return cursor.getString(idx)
            }
        }
        return uri.lastPathSegment
    }
}
