package com.fitnessrider.model

import java.util.UUID

enum class SoundEffectCategory(val localizedTitle: String) {
    MOTIVATION("激勵氣氛"),
    COUNTDOWN("倒數與指令"),
    FUN("趣味搞笑"),
    CUSTOM("自訂音效")
}

data class SoundEffectPreset(
    val id: String,
    val title: String,
    val emoji: String,
    val category: SoundEffectCategory,
    val resourceName: String,
    val durationHintMs: Int,
    val scenarioHint: String = ""
)

data class WorkoutSoundEffect(
    val id: String = UUID.randomUUID().toString(),
    val segmentId: String = "",
    val offsetMs: Int = 0,
    val effectId: String = SoundEffectLibrary.DEFAULT_EFFECT_ID,
    val title: String = "",
    val customFileName: String = ""
)

object SoundEffectLibrary {
    const val DEFAULT_EFFECT_ID = "cheer"
    const val CUSTOM_EFFECT_ID = "custom"
    private val supportedAudioExtensions = setOf("mp3", "m4a", "wav", "aac", "ogg", "caf", "flac")

    val presets: List<SoundEffectPreset> = listOf(
        SoundEffectPreset("cheer", "全場歡呼", "🎉", SoundEffectCategory.MOTIVATION, "sfx_cheer", 5068, "完成高強度組數"),
        SoundEffectPreset("applause", "體育場掌聲", "👏", SoundEffectCategory.MOTIVATION, "sfx_applause", 5040, "完成高強度組數"),
        SoundEffectPreset("stadium_cheer", "熱烈歡呼+掌聲", "🏟️", SoundEffectCategory.MOTIVATION, "sfx_stadium_cheer", 4440, "完成高強度組數"),
        SoundEffectPreset("small_applause", "溫和掌聲", "🙌", SoundEffectCategory.MOTIVATION, "sfx_small_applause", 4019, "課後緩和 / 結束"),
        SoundEffectPreset("fanfare", "勝利號角", "🎖️", SoundEffectCategory.MOTIVATION, "sfx_fanfare", 2043, "突破個人紀錄 (PR)"),
        SoundEffectPreset("level_up", "破關升級音", "⬆️", SoundEffectCategory.MOTIVATION, "sfx_level_up", 2691, "突破個人紀錄 (PR)"),
        SoundEffectPreset("victory", "過關慶祝", "🏆", SoundEffectCategory.MOTIVATION, "sfx_victory", 1850, "突破個人紀錄 (PR)"),
        SoundEffectPreset("success_chime", "叮咚完成音", "✨", SoundEffectCategory.MOTIVATION, "sfx_success_chime", 1385, "課後緩和 / 結束"),
        SoundEffectPreset("countdown_beep", "起跑倒數嗶聲", "🚦", SoundEffectCategory.COUNTDOWN, "sfx_countdown_beep", 4049, "衝刺/間歇開始前"),
        SoundEffectPreset("countdown5", "語音倒數五秒", "⏱️", SoundEffectCategory.COUNTDOWN, "sfx_countdown5", 5350, "衝刺/間歇開始前"),
        SoundEffectPreset("whistle", "裁判哨音", "🏁", SoundEffectCategory.COUNTDOWN, "sfx_whistle", 2915, "集合/換動作指令"),
        SoundEffectPreset("airhorn", "短促氣笛聲", "📣", SoundEffectCategory.COUNTDOWN, "sfx_airhorn", 1848, "集合/換動作指令"),
        SoundEffectPreset("bell", "衝刺響鈴", "🔔", SoundEffectCategory.COUNTDOWN, "sfx_bell", 1700, "間歇衝刺切換"),
        SoundEffectPreset("heartbeat", "加速心跳聲", "💓", SoundEffectCategory.COUNTDOWN, "sfx_heartbeat", 6896, "衝刺最後 10 秒"),
        SoundEffectPreset("drumroll", "鼓點激勵", "🥁", SoundEffectCategory.COUNTDOWN, "sfx_drumroll", 3060, "衝刺最後 10 秒"),
        SoundEffectPreset("boing", "彈簧搞笑", "🤪", SoundEffectCategory.FUN, "sfx_boing", 1050, "趣味互動調節"),
        SoundEffectPreset("fail_trombone", "搞笑失敗", "🎺", SoundEffectCategory.FUN, "sfx_fail_trombone", 2200, "趣味互動調節"),
        SoundEffectPreset("duck", "鴨子叫聲", "🦆", SoundEffectCategory.FUN, "sfx_duck", 1050, "趣味互動調節"),
        SoundEffectPreset("laser", "科幻雷射", "⚡", SoundEffectCategory.FUN, "sfx_laser", 850, "趣味互動調節")
    )

    fun preset(id: String): SoundEffectPreset? = presets.firstOrNull { it.id == id }

    fun presets(category: SoundEffectCategory): List<SoundEffectPreset> =
        presets.filter { it.category == category }

    fun isSupportedAudioFileName(fileName: String): Boolean {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        return ext in supportedAudioExtensions
    }
}

fun soundEffectDisplayTitle(effect: WorkoutSoundEffect): String {
    val trimmed = effect.title.trim()
    if (trimmed.isNotEmpty()) return trimmed
    SoundEffectLibrary.preset(effect.effectId)?.let { return it.title }
    if (effect.customFileName.isNotBlank()) {
        val dotIndex = effect.customFileName.lastIndexOf('.')
        return if (dotIndex > 0) effect.customFileName.substring(0, dotIndex) else effect.customFileName
    }
    return "特殊音效"
}

fun soundEffectEmoji(effectId: String): String =
    SoundEffectLibrary.preset(effectId)?.emoji ?: "🔊"

fun sortedSoundEffects(effects: List<WorkoutSoundEffect>): List<WorkoutSoundEffect> =
    effects.sortedBy { it.offsetMs }

fun customSoundEffectFileNames(directoryFiles: List<String>): List<String> =
    directoryFiles
        .filter { SoundEffectLibrary.isSupportedAudioFileName(it) }
        .sortedWith(String.CASE_INSENSITIVE_ORDER)

fun triggeredSoundEffects(
    effects: List<WorkoutSoundEffect>,
    previousOffsetMs: Int,
    currentOffsetMs: Int,
    triggeredIds: Set<String>
): List<WorkoutSoundEffect> {
    if (currentOffsetMs < 0) return emptyList()
    if (previousOffsetMs >= 0 && (currentOffsetMs < previousOffsetMs || currentOffsetMs - previousOffsetMs > 2500)) {
        return emptyList()
    }
    return effects.filter { effect ->
        effect.id !in triggeredIds &&
            effect.offsetMs > previousOffsetMs &&
            effect.offsetMs <= currentOffsetMs
    }
}

fun clampedSoundEffectOffsetMs(offsetMs: Int, durationMs: Int): Int {
    val upper = durationMs.coerceAtLeast(0)
    return offsetMs.coerceIn(0, upper)
}

fun buildCustomWorkoutSoundEffect(
    segmentId: String,
    offsetMs: Int,
    customFileName: String
): WorkoutSoundEffect {
    val dotIndex = customFileName.lastIndexOf('.')
    val displayTitle = if (dotIndex > 0) customFileName.substring(0, dotIndex) else customFileName
    return WorkoutSoundEffect(
        id = UUID.randomUUID().toString(),
        segmentId = segmentId,
        offsetMs = offsetMs,
        effectId = SoundEffectLibrary.CUSTOM_EFFECT_ID,
        title = displayTitle,
        customFileName = customFileName
    )
}
