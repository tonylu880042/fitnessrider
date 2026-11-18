import Foundation

public struct WorkoutSegment: Identifiable, Codable, Equatable, Sendable {
    public let id: UUID
    public var classId: UUID
    public var orderIndex: Int
    public var title: String
    public var musicFileName: String
    public var durationMs: Int
    public var baseBpm: Double
    public var playbackRate: Double
    public var intensityZone: Int
    public var cues: [WorkoutCue]
    public var soundEffects: [WorkoutSoundEffect]

    private enum CodingKeys: String, CodingKey {
        case id, classId, orderIndex, title, musicFileName, durationMs, baseBpm, playbackRate, intensityZone, cues, soundEffects
    }

    public var effectiveBpm: Double {
        return baseBpm * playbackRate
    }

    public var formattedDuration: String {
        let totalSeconds = durationMs / 1000
        let minutes = totalSeconds / 60
        let seconds = totalSeconds % 60
        return String(format: "%02d:%02d", minutes, seconds)
    }

    public init(
        id: UUID = UUID(),
        classId: UUID = UUID(),
        orderIndex: Int = 0,
        title: String = "未命名段落",
        musicFileName: String = "",
        durationMs: Int = 300_000,
        baseBpm: Double = 128.0,
        playbackRate: Double = 1.0,
        intensityZone: Int = 2,
        cues: [WorkoutCue] = [],
        soundEffects: [WorkoutSoundEffect] = []
    ) {
        self.id = id
        self.classId = classId
        self.orderIndex = orderIndex
        self.title = title
        self.musicFileName = musicFileName
        self.durationMs = durationMs
        self.baseBpm = baseBpm
        self.playbackRate = playbackRate
        self.intensityZone = intensityZone
        self.cues = cues
        self.soundEffects = soundEffects
    }

    public init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        self.id = try container.decode(UUID.self, forKey: .id)
        self.classId = try container.decode(UUID.self, forKey: .classId)
        self.orderIndex = try container.decodeIfPresent(Int.self, forKey: .orderIndex) ?? 0
        self.title = try container.decodeIfPresent(String.self, forKey: .title) ?? "未命名段落"
        self.musicFileName = try container.decodeIfPresent(String.self, forKey: .musicFileName) ?? ""
        self.durationMs = try container.decodeIfPresent(Int.self, forKey: .durationMs) ?? 300_000
        self.baseBpm = try container.decodeIfPresent(Double.self, forKey: .baseBpm) ?? 128.0
        self.playbackRate = try container.decodeIfPresent(Double.self, forKey: .playbackRate) ?? 1.0
        self.intensityZone = try container.decodeIfPresent(Int.self, forKey: .intensityZone) ?? 2
        self.cues = try container.decodeIfPresent([WorkoutCue].self, forKey: .cues) ?? []
        self.soundEffects = try container.decodeIfPresent([WorkoutSoundEffect].self, forKey: .soundEffects) ?? []
    }
}

func isStreamingSegment(_ segment: WorkoutSegment) -> Bool {
    segment.musicFileName.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
}

func streamingDurationMs(minutes: Int, seconds: Int) -> Int? {
    guard (0...60).contains(minutes), (0...59).contains(seconds) else { return nil }
    let totalSeconds = minutes * 60 + seconds
    guard (1...3600).contains(totalSeconds) else { return nil }
    return totalSeconds * 1000
}

func segmentsNeedingDurationRepair(_ segments: [WorkoutSegment]) -> [WorkoutSegment] {
    segments.filter { !isStreamingSegment($0) && $0.durationMs == 300_000 }
}

func shouldCorrectDuration(segmentDurationMs: Int, playerDurationMs: Int) -> Bool {
    playerDurationMs > 0 && abs(playerDurationMs - segmentDurationMs) > 1000
}
