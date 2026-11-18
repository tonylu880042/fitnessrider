import Foundation

public enum SoundEffectCategory: String, CaseIterable, Identifiable, Sendable {
    case motivation
    case countdown
    case fun
    case custom

    public var id: String { rawValue }

    public var localizedTitle: String {
        switch self {
        case .motivation: return "激勵氣氛"
        case .countdown: return "倒數與指令"
        case .fun: return "趣味搞笑"
        case .custom: return "自訂音效"
        }
    }
}

public struct SoundEffectPreset: Identifiable, Equatable, Sendable {
    public let id: String
    public let title: String
    public let emoji: String
    public let category: SoundEffectCategory
    public let resourceName: String
    public let durationHintMs: Int
    public let scenarioHint: String
}

public struct WorkoutSoundEffect: Identifiable, Codable, Equatable, Sendable {
    public let id: UUID
    public var segmentId: UUID
    public var offsetMs: Int
    public var effectId: String
    public var title: String
    public var customFileName: String

    public init(
        id: UUID = UUID(),
        segmentId: UUID = UUID(),
        offsetMs: Int = 0,
        effectId: String = SoundEffectLibrary.defaultEffectId,
        title: String = "",
        customFileName: String = ""
    ) {
        self.id = id
        self.segmentId = segmentId
        self.offsetMs = offsetMs
        self.effectId = effectId
        self.title = title
        self.customFileName = customFileName
    }

    public init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        self.id = try container.decodeIfPresent(UUID.self, forKey: .id) ?? UUID()
        self.segmentId = try container.decodeIfPresent(UUID.self, forKey: .segmentId) ?? UUID()
        self.offsetMs = try container.decodeIfPresent(Int.self, forKey: .offsetMs) ?? 0
        self.effectId = try container.decodeIfPresent(String.self, forKey: .effectId) ?? SoundEffectLibrary.defaultEffectId
        self.title = try container.decodeIfPresent(String.self, forKey: .title) ?? ""
        self.customFileName = try container.decodeIfPresent(String.self, forKey: .customFileName) ?? ""
    }
}

public enum SoundEffectLibrary {
    public static let defaultEffectId = "cheer"
    public static let customEffectId = "custom"
    private static let supportedAudioExtensions: Set<String> = ["mp3", "m4a", "wav", "aac", "ogg", "caf", "flac"]

    public static let presets: [SoundEffectPreset] = [
        SoundEffectPreset(id: "cheer", title: "全場歡呼", emoji: "🎉", category: .motivation, resourceName: "sfx_cheer", durationHintMs: 5068, scenarioHint: "完成高強度組數"),
        SoundEffectPreset(id: "applause", title: "體育場掌聲", emoji: "👏", category: .motivation, resourceName: "sfx_applause", durationHintMs: 5040, scenarioHint: "完成高強度組數"),
        SoundEffectPreset(id: "stadium_cheer", title: "熱烈歡呼+掌聲", emoji: "🏟️", category: .motivation, resourceName: "sfx_stadium_cheer", durationHintMs: 4440, scenarioHint: "完成高強度組數"),
        SoundEffectPreset(id: "small_applause", title: "溫和掌聲", emoji: "🙌", category: .motivation, resourceName: "sfx_small_applause", durationHintMs: 4019, scenarioHint: "課後緩和 / 結束"),
        SoundEffectPreset(id: "fanfare", title: "勝利號角", emoji: "🎖️", category: .motivation, resourceName: "sfx_fanfare", durationHintMs: 2043, scenarioHint: "突破個人紀錄 (PR)"),
        SoundEffectPreset(id: "level_up", title: "破關升級音", emoji: "⬆️", category: .motivation, resourceName: "sfx_level_up", durationHintMs: 2691, scenarioHint: "突破個人紀錄 (PR)"),
        SoundEffectPreset(id: "victory", title: "過關慶祝", emoji: "🏆", category: .motivation, resourceName: "sfx_victory", durationHintMs: 1850, scenarioHint: "突破個人紀錄 (PR)"),
        SoundEffectPreset(id: "success_chime", title: "叮咚完成音", emoji: "✨", category: .motivation, resourceName: "sfx_success_chime", durationHintMs: 1385, scenarioHint: "課後緩和 / 結束"),
        SoundEffectPreset(id: "countdown_beep", title: "起跑倒數嗶聲", emoji: "🚦", category: .countdown, resourceName: "sfx_countdown_beep", durationHintMs: 4049, scenarioHint: "衝刺/間歇開始前"),
        SoundEffectPreset(id: "countdown5", title: "語音倒數五秒", emoji: "⏱️", category: .countdown, resourceName: "sfx_countdown5", durationHintMs: 5350, scenarioHint: "衝刺/間歇開始前"),
        SoundEffectPreset(id: "whistle", title: "裁判哨音", emoji: "🏁", category: .countdown, resourceName: "sfx_whistle", durationHintMs: 2915, scenarioHint: "集合/換動作指令"),
        SoundEffectPreset(id: "airhorn", title: "短促氣笛聲", emoji: "📣", category: .countdown, resourceName: "sfx_airhorn", durationHintMs: 1848, scenarioHint: "集合/換動作指令"),
        SoundEffectPreset(id: "bell", title: "衝刺響鈴", emoji: "🔔", category: .countdown, resourceName: "sfx_bell", durationHintMs: 1700, scenarioHint: "間歇衝刺切換"),
        SoundEffectPreset(id: "heartbeat", title: "加速心跳聲", emoji: "💓", category: .countdown, resourceName: "sfx_heartbeat", durationHintMs: 6896, scenarioHint: "衝刺最後 10 秒"),
        SoundEffectPreset(id: "drumroll", title: "鼓點激勵", emoji: "🥁", category: .countdown, resourceName: "sfx_drumroll", durationHintMs: 3060, scenarioHint: "衝刺最後 10 秒"),
        SoundEffectPreset(id: "boing", title: "彈簧搞笑", emoji: "🤪", category: .fun, resourceName: "sfx_boing", durationHintMs: 1050, scenarioHint: "趣味互動調節"),
        SoundEffectPreset(id: "fail_trombone", title: "搞笑失敗", emoji: "🎺", category: .fun, resourceName: "sfx_fail_trombone", durationHintMs: 2200, scenarioHint: "趣味互動調節"),
        SoundEffectPreset(id: "duck", title: "鴨子叫聲", emoji: "🦆", category: .fun, resourceName: "sfx_duck", durationHintMs: 1050, scenarioHint: "趣味互動調節"),
        SoundEffectPreset(id: "laser", title: "科幻雷射", emoji: "⚡", category: .fun, resourceName: "sfx_laser", durationHintMs: 850, scenarioHint: "趣味互動調節")
    ]

    public static func preset(id: String) -> SoundEffectPreset? {
        presets.first { $0.id == id }
    }

    public static func presets(category: SoundEffectCategory) -> [SoundEffectPreset] {
        presets.filter { $0.category == category }
    }

    public static func isSupportedAudioFileName(_ fileName: String) -> Bool {
        let ext = (fileName as NSString).pathExtension.lowercased()
        return supportedAudioExtensions.contains(ext)
    }
}

public func soundEffectDisplayTitle(_ effect: WorkoutSoundEffect) -> String {
    let trimmed = effect.title.trimmingCharacters(in: .whitespacesAndNewlines)
    if !trimmed.isEmpty { return trimmed }
    if let preset = SoundEffectLibrary.preset(id: effect.effectId) {
        return preset.title
    }
    if !effect.customFileName.isEmpty {
        return (effect.customFileName as NSString).deletingPathExtension
    }
    return "特殊音效"
}

public func soundEffectEmoji(_ effectId: String) -> String {
    SoundEffectLibrary.preset(id: effectId)?.emoji ?? "🔊"
}

public func sortedSoundEffects(_ effects: [WorkoutSoundEffect]) -> [WorkoutSoundEffect] {
    effects.sorted { $0.offsetMs < $1.offsetMs }
}

public func customSoundEffectFileNames(_ directoryFiles: [String]) -> [String] {
    directoryFiles
        .filter { SoundEffectLibrary.isSupportedAudioFileName($0) }
        .sorted { $0.localizedCaseInsensitiveCompare($1) == .orderedAscending }
}

public func triggeredSoundEffects(
    effects: [WorkoutSoundEffect],
    previousOffsetMs: Int,
    currentOffsetMs: Int,
    triggeredIds: Set<UUID>
) -> [WorkoutSoundEffect] {
    guard currentOffsetMs >= 0 else { return [] }
    if previousOffsetMs >= 0 && (currentOffsetMs < previousOffsetMs || currentOffsetMs - previousOffsetMs > 2500) {
        return []
    }
    return effects.filter { effect in
        !triggeredIds.contains(effect.id) &&
            effect.offsetMs > previousOffsetMs &&
            effect.offsetMs <= currentOffsetMs
    }
}

public func clampedSoundEffectOffsetMs(_ offsetMs: Int, durationMs: Int) -> Int {
    let upper = max(0, durationMs)
    return min(max(0, offsetMs), upper)
}

public func buildCustomWorkoutSoundEffect(
    segmentId: UUID,
    offsetMs: Int,
    customFileName: String
) -> WorkoutSoundEffect {
    let displayTitle = (customFileName as NSString).deletingPathExtension
    return WorkoutSoundEffect(
        id: UUID(),
        segmentId: segmentId,
        offsetMs: offsetMs,
        effectId: SoundEffectLibrary.customEffectId,
        title: displayTitle,
        customFileName: customFileName
    )
}
