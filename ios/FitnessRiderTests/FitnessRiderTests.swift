import XCTest
import CryptoKit
import AVFoundation
import SQLite3
@testable import FitnessRider

final class FitnessRiderTests: XCTestCase {

    private func signVipSerial(privateKey: P256.Signing.PrivateKey, serialIdHex: String, planDays: Int) throws -> String {
        var payload = Data()
        payload.append(1)
        var serialIdBytes = [UInt8]()
        var hex = serialIdHex
        while !hex.isEmpty {
            let byteStr = String(hex.prefix(2))
            serialIdBytes.append(UInt8(byteStr, radix: 16)!)
            hex.removeFirst(min(2, hex.count))
        }
        payload.append(contentsOf: serialIdBytes)
        payload.append(UInt8((planDays >> 8) & 0xFF))
        payload.append(UInt8(planDays & 0xFF))

        let signature = try privateKey.signature(for: payload)
        let payloadHex = payload.map { String(format: "%02X", $0) }.joined()
        let sigHex = signature.derRepresentation.map { String(format: "%02X", $0) }.joined()
        return "FRVIP-\(payloadHex)-\(sigHex)"
    }

    func testClassCRUDAndPersistence() throws {
        let repo = ClassRepository.shared

        let testClass = WorkoutClass(
            id: UUID(),
            title: "單元測試爬坡課",
            author: "Tester",
            createdAt: Date(),
            totalDurationMs: 1800000,
            estimatedCalories: 300.0,
            segments: [
                WorkoutSegment(
                    id: UUID(),
                    classId: UUID(),
                    orderIndex: 0,
                    title: "測試衝刺段",
                    musicFileName: "test.mp3",
                    durationMs: 180000,
                    baseBpm: 130.0,
                    playbackRate: 1.04,
                    intensityZone: 5,
                    cues: [
                        WorkoutCue(
                            id: UUID(),
                            offsetMs: 10000,
                            posture: .sprint,
                            targetRpm: 110,
                            resistanceLevel: "LEVEL 5",
                            message: "衝刺！",
                            handPosition: .position3,
                            reminders: ["全力衝刺，跟上最快節奏！", "核心收緊，骨盆保持穩定"]
                        )
                    ]
                )
            ]
        )

        repo.saveClass(testClass)

        let fetched = repo.fetchClass(byId: testClass.id)
        XCTAssertNotNil(fetched)
        XCTAssertEqual(fetched?.title, "單元測試爬坡課")
        XCTAssertEqual(fetched?.segments.count, 1)
        XCTAssertEqual(fetched?.segments.first?.cues.count, 1)
        let cue = fetched?.segments.first?.cues.first
        XCTAssertEqual(cue?.posture, .sprint)
        XCTAssertEqual(cue?.targetRpm, 110)
        XCTAssertEqual(cue?.handPosition, .position3)
        XCTAssertEqual(cue?.reminders.count, 2)
        XCTAssertEqual(cue?.reminders.first, "全力衝刺，跟上最快節奏！")

        repo.deleteClass(byId: testClass.id)
        XCTAssertNil(repo.fetchClass(byId: testClass.id))
    }

    func testSQLiteHotBackupAndRestore() throws {
        let backupService = SQLiteBackupService.shared
        guard let backupURL = backupService.exportBackupFile() else {
            XCTFail("Backup export returned nil")
            return
        }

        XCTAssertTrue(FileManager.default.fileExists(atPath: backupURL.path))
        XCTAssertTrue(backupURL.lastPathComponent.hasPrefix("FitnessRider_Backup_"))
        XCTAssertTrue(backupURL.pathExtension == "sqlite")

        XCTAssertNoThrow(try backupService.restoreFromFile(at: backupURL))

        try? FileManager.default.removeItem(at: backupURL)
    }

    func testRiderClassPackagingAndExtraction() throws {
        let testClass = WorkoutClass(
            id: UUID(),
            title: "教練分享課表",
            author: "Master Coach",
            createdAt: Date(),
            totalDurationMs: 600000,
            estimatedCalories: 100.0,
            segments: [
                WorkoutSegment(
                    id: UUID(),
                    title: "分享段落",
                    musicFileName: "track1.mp3",
                    durationMs: 300000,
                    baseBpm: 125.0,
                    playbackRate: 1.0,
                    intensityZone: 3,
                    cues: [
                        WorkoutCue(
                            id: UUID(),
                            offsetMs: 5000,
                            posture: .standingClimb,
                            targetRpm: 60,
                            resistanceLevel: "LEVEL 7",
                            message: "站姿爬坡！",
                            handPosition: .position3,
                            reminders: ["站立姿勢來爬坡，鍛鍊股四頭肌力量", "開始爬斜坡"]
                        )
                    ]
                )
            ]
        )

        let archiveService = RiderClassArchiveService.shared
        let archiveURL = try archiveService.exportRiderClass(for: testClass)

        XCTAssertTrue(FileManager.default.fileExists(atPath: archiveURL.path))
        XCTAssertEqual(archiveURL.pathExtension, "riderclass")

        let unpacked = try archiveService.importRiderClass(from: archiveURL)
        XCTAssertEqual(unpacked.title, testClass.title)
        XCTAssertEqual(unpacked.segments.count, testClass.segments.count)
        let unpackedCue = unpacked.segments.first?.cues.first
        XCTAssertEqual(unpackedCue?.handPosition, .position3)
        XCTAssertEqual(unpackedCue?.reminders.count, 2)
        XCTAssertEqual(unpackedCue?.reminders.first, "站立姿勢來爬坡，鍛鍊股四頭肌力量")

        try? FileManager.default.removeItem(at: archiveURL)
        ClassRepository.shared.deleteClass(byId: unpacked.id)
    }

    private func buildStoredZipLocalHeader(name: String, data: Data) -> Data {
        let fileNameBytes = [UInt8](name.utf8)
        let fileNameLength = UInt16(fileNameBytes.count)
        let size = UInt32(data.count)
        var crc: UInt32 = 0xFFFFFFFF
        for byte in data {
            crc ^= UInt32(byte)
            for _ in 0..<8 {
                let mask = (crc & 1) != 0 ? UInt32(0xEDB88320) : 0
                crc = (crc >> 1) ^ mask
            }
        }
        crc = ~crc

        var header = Data()
        header.append(contentsOf: [0x50, 0x4b, 0x03, 0x04])
        header.append(contentsOf: [0x14, 0x00])
        header.append(contentsOf: [0x00, 0x00])
        header.append(contentsOf: [0x00, 0x00])
        header.append(contentsOf: [0x00, 0x00, 0x00, 0x00])
        header.append(contentsOf: withUnsafeBytes(of: crc.littleEndian) { Array($0) })
        header.append(contentsOf: withUnsafeBytes(of: size.littleEndian) { Array($0) })
        header.append(contentsOf: withUnsafeBytes(of: size.littleEndian) { Array($0) })
        header.append(contentsOf: withUnsafeBytes(of: fileNameLength.littleEndian) { Array($0) })
        header.append(contentsOf: [0x00, 0x00])
        header.append(contentsOf: fileNameBytes)
        header.append(data)
        return header
    }

    private func writeSilentAudioFile(to url: URL, seconds: Double) throws {
        let sampleRate = 44100.0
        let format = try XCTUnwrap(AVAudioFormat(standardFormatWithSampleRate: sampleRate, channels: 1))
        let file = try AVAudioFile(forWriting: url, settings: format.settings)
        let frameCount = AVAudioFrameCount(sampleRate * seconds)
        let buffer = try XCTUnwrap(AVAudioPCMBuffer(pcmFormat: format, frameCapacity: frameCount))
        buffer.frameLength = frameCount
        try file.write(from: buffer)
    }

    func testImportDecodesAndroidStyleStoredZipFixture() throws {
        let testClass = WorkoutClass(
            id: UUID(),
            title: "Android 產出的課表",
            author: "Coach Android",
            createdAt: Date(),
            totalDurationMs: 300000,
            estimatedCalories: 80.0,
            segments: [
                WorkoutSegment(
                    id: UUID(),
                    title: "跨平台相容段落",
                    musicFileName: "fixture_track.mp3",
                    durationMs: 300000,
                    baseBpm: 120.0,
                    playbackRate: 1.0,
                    intensityZone: 2,
                    cues: []
                )
            ]
        )

        let encoder = JSONEncoder()
        encoder.outputFormatting = [.sortedKeys]
        encoder.dateEncodingStrategy = .iso8601
        let jsonData = try encoder.encode(testClass)
        let audioData = Data([0x49, 0x44, 0x33, 0x03, 0x00, 0x01, 0x02, 0x03])

        var fixtureZip = Data()
        fixtureZip.append(buildStoredZipLocalHeader(name: "workout_class.json", data: jsonData))
        fixtureZip.append(buildStoredZipLocalHeader(name: "fixture_track.mp3", data: audioData))

        let fixtureURL = FileManager.default.temporaryDirectory.appendingPathComponent("\(UUID().uuidString).riderclass")
        try fixtureZip.write(to: fixtureURL)
        defer { try? FileManager.default.removeItem(at: fixtureURL) }

        let archiveService = RiderClassArchiveService.shared
        let decoded = try archiveService.importRiderClass(from: fixtureURL)

        XCTAssertEqual(decoded.title, "Android 產出的課表")
        XCTAssertEqual(decoded.segments.count, 1)
        XCTAssertEqual(decoded.segments.first?.musicFileName, "fixture_track.mp3")

        let musicDir = SQLiteDatabase.shared.musicDirectoryURL
        let importedAudioURL = musicDir.appendingPathComponent("fixture_track.mp3")
        XCTAssertTrue(FileManager.default.fileExists(atPath: importedAudioURL.path))
        XCTAssertEqual(try Data(contentsOf: importedAudioURL), audioData)

        try? FileManager.default.removeItem(at: importedAudioURL)
        ClassRepository.shared.deleteClass(byId: decoded.id)
    }

    func testImportSameArchiveTwiceProducesTwoClassesWithDifferentIds() throws {
        let musicDir = SQLiteDatabase.shared.musicDirectoryURL
        let fileName = "s2_dup_\(UUID().uuidString).mp3"
        let audioURL = musicDir.appendingPathComponent(fileName)
        let audioBytes = Data([0x01, 0x02, 0x03, 0x04])
        try audioBytes.write(to: audioURL)
        defer { try? FileManager.default.removeItem(at: audioURL) }

        let sourceClass = WorkoutClass(
            id: UUID(),
            title: "重複匯入測試",
            author: "Coach",
            createdAt: Date(),
            totalDurationMs: 60000,
            estimatedCalories: 10,
            segments: [
                WorkoutSegment(
                    id: UUID(),
                    title: "段落",
                    musicFileName: fileName,
                    durationMs: 60000,
                    baseBpm: 120.0,
                    playbackRate: 1.0,
                    intensityZone: 2,
                    cues: []
                )
            ]
        )

        let archiveService = RiderClassArchiveService.shared
        let archiveURL = try archiveService.exportRiderClass(for: sourceClass)
        defer { try? FileManager.default.removeItem(at: archiveURL) }

        let firstImport = try archiveService.importRiderClass(from: archiveURL)
        let secondImport = try archiveService.importRiderClass(from: archiveURL)

        XCTAssertNotEqual(firstImport.id, sourceClass.id)
        XCTAssertNotEqual(secondImport.id, sourceClass.id)
        XCTAssertNotEqual(firstImport.id, secondImport.id)
        XCTAssertEqual(firstImport.segments.first?.classId, firstImport.id)
        XCTAssertEqual(secondImport.segments.first?.classId, secondImport.id)
        XCTAssertNotEqual(firstImport.segments.first?.id, secondImport.segments.first?.id)

        ClassRepository.shared.deleteClass(byId: firstImport.id)
        ClassRepository.shared.deleteClass(byId: secondImport.id)
    }

    func testImportRenamesFileWhenLocalCopyHasDifferentContentAndKeepsOriginal() throws {
        let musicDir = SQLiteDatabase.shared.musicDirectoryURL
        let sharedName = "s2_collide_\(UUID().uuidString).mp3"
        let localURL = musicDir.appendingPathComponent(sharedName)
        let localBytes = Data([0xAA, 0xBB, 0xCC])
        try localBytes.write(to: localURL)
        defer { try? FileManager.default.removeItem(at: localURL) }

        let incomingBytes = Data([0x11, 0x22, 0x33, 0x44])
        let sourceClass = WorkoutClass(
            id: UUID(),
            title: "同名不同內容測試",
            author: "Coach",
            createdAt: Date(),
            totalDurationMs: 30000,
            estimatedCalories: 5,
            segments: [
                WorkoutSegment(
                    id: UUID(),
                    title: "段落",
                    musicFileName: sharedName,
                    durationMs: 30000,
                    baseBpm: 120.0,
                    playbackRate: 1.0,
                    intensityZone: 2,
                    cues: []
                )
            ]
        )

        let encoder = JSONEncoder()
        encoder.outputFormatting = [.sortedKeys]
        encoder.dateEncodingStrategy = .iso8601
        let jsonData = try encoder.encode(sourceClass)

        var fixtureZip = Data()
        fixtureZip.append(buildStoredZipLocalHeader(name: "workout_class.json", data: jsonData))
        fixtureZip.append(buildStoredZipLocalHeader(name: sharedName, data: incomingBytes))

        let fixtureURL = FileManager.default.temporaryDirectory.appendingPathComponent("\(UUID().uuidString).riderclass")
        try fixtureZip.write(to: fixtureURL)
        defer { try? FileManager.default.removeItem(at: fixtureURL) }

        let archiveService = RiderClassArchiveService.shared
        let imported = try archiveService.importRiderClass(from: fixtureURL)

        let newFileName = try XCTUnwrap(imported.segments.first?.musicFileName)
        XCTAssertNotEqual(newFileName, sharedName)

        XCTAssertEqual(try Data(contentsOf: localURL), localBytes)
        let renamedURL = musicDir.appendingPathComponent(newFileName)
        XCTAssertEqual(try Data(contentsOf: renamedURL), incomingBytes)

        try? FileManager.default.removeItem(at: renamedURL)
        ClassRepository.shared.deleteClass(byId: imported.id)
    }

    @MainActor
    func testTempoClampingAndPercentageStepping() {
        let audio = AudioEngineManager.shared

        audio.resetRate()
        XCTAssertEqual(audio.currentRate, 1.0)

        audio.adjustRatePercent(by: 2.0)
        XCTAssertEqual(audio.currentRate, 1.02)

        audio.adjustRatePercent(by: -4.0)
        XCTAssertEqual(audio.currentRate, 0.98)

        audio.setRate(1.50)
        XCTAssertEqual(audio.currentRate, 1.20)

        audio.setRate(0.50)
        XCTAssertEqual(audio.currentRate, 0.80)

        audio.resetRate()
        XCTAssertEqual(audio.currentRate, 1.0)
    }

    func testTapTempoDetectorAccuracy() {
        let detector = TapTempoDetector()

        XCTAssertNil(detector.calculateCurrentBpm())
        XCTAssertEqual(detector.tapCount, 0)

        let startTime: TimeInterval = 1000.0
        detector.recordTap(at: startTime)
        XCTAssertNil(detector.calculateCurrentBpm())

        detector.recordTap(at: startTime + 0.5)
        XCTAssertEqual(detector.calculateCurrentBpm()!, 120.0, accuracy: 0.5)

        detector.recordTap(at: startTime + 1.0)
        XCTAssertEqual(detector.calculateCurrentBpm()!, 120.0, accuracy: 0.5)

        detector.recordTap(at: startTime + 1.5)
        XCTAssertEqual(detector.calculateCurrentBpm()!, 120.0, accuracy: 0.5)
        XCTAssertEqual(detector.tapCount, 4)

        detector.reset()
        XCTAssertEqual(detector.tapCount, 0)
        var t = startTime
        detector.recordTap(at: t)
        for _ in 1...4 {
            t += 0.4286
            detector.recordTap(at: t)
        }
        let calculated140 = detector.calculateCurrentBpm()
        XCTAssertNotNil(calculated140)
        XCTAssertEqual(calculated140!, 140.0, accuracy: 1.0)

        detector.recordTap(at: t + 3.0)
        XCTAssertEqual(detector.tapCount, 1)
        XCTAssertNil(detector.calculateCurrentBpm())

        let bpm120 = TapTempoDetector.calculateBpm(from: [0.5, 0.5, 0.5])
        XCTAssertEqual(bpm120!, 120.0, accuracy: 0.1)
    }

    func testRecalculateTotalsMatchesSegmentsAndAndroidFormula() {
        var workoutClass = WorkoutClass(
            title: "測試課表",
            totalDurationMs: 999,
            estimatedCalories: 999.0,
            segments: [
                WorkoutSegment(title: "暖身", durationMs: 118_000, intensityZone: 1),
                WorkoutSegment(title: "提速", durationMs: 93_000, intensityZone: 3),
                WorkoutSegment(title: "全力衝刺", durationMs: 206_000, intensityZone: 5)
            ]
        )

        workoutClass.recalculateTotals()

        XCTAssertEqual(workoutClass.totalDurationMs, 417_000)
        XCTAssertEqual(workoutClass.estimatedCalories, 85.8, accuracy: 0.001)

        var empty = WorkoutClass(totalDurationMs: 999, estimatedCalories: 999.0, segments: [])
        empty.recalculateTotals()
        XCTAssertEqual(empty.totalDurationMs, 0)
        XCTAssertEqual(empty.estimatedCalories, 0.0, accuracy: 0.001)

        var unknownZone = WorkoutClass(segments: [WorkoutSegment(durationMs: 60_000, intensityZone: 0)])
        unknownZone.recalculateTotals()
        XCTAssertEqual(unknownZone.totalDurationMs, 60_000)
        XCTAssertEqual(unknownZone.estimatedCalories, 10.0, accuracy: 0.001)
    }

    func testSyntheticWaveformAndDatabaseCache() {
        let analyzer = WaveformAnalyzer.shared
        let samples = analyzer.generateSyntheticWaveform(sampleCount: 800)
        XCTAssertEqual(samples.count, 800)

        for sample in samples {
            XCTAssertTrue(sample >= 0.0 && sample <= 1.0, "Sample \(sample) should be in [0.0, 1.0]")
        }

        let testFileName = "test_unit_track_\(UUID().uuidString).mp3"
        let repo = ClassRepository.shared
        repo.saveWaveform(for: testFileName, samples: samples, durationMs: 180000, bpm: 132.5)

        let cached = repo.fetchWaveform(for: testFileName)
        XCTAssertNotNil(cached)
        XCTAssertEqual(cached?.samples.count, 800)
        guard let cachedSamples = cached?.samples, let firstCached = cachedSamples.first, let firstSample = samples.first else {
            XCTFail("Samples should not be empty")
            return
        }
        XCTAssertEqual(firstCached, firstSample, accuracy: 0.0001)
    }

    private func pulseEnvelope(bpm: Double, hopMs: Double = 10.0, seconds: Int = 60, hatLevel: Double = 0.0) -> [Float] {
        var envelope = (0..<Int(Double(seconds) * 1000 / hopMs)).map { Float(0.01) + Float((($0 * 7919) % 100)) / 100 * 0.05 }
        let periodMs = 60_000.0 / bpm
        var beat = 0
        while Double(beat) * periodMs < Double(seconds) * 1000 {
            for (offset, level) in [(0.0, 1.0), (0.5, hatLevel)] {
                let position = (Double(beat) + offset) * periodMs / hopMs
                let base = Int(position)
                let fraction = position - Double(base)
                for k in 0..<8 {
                    let decay = exp(-Double(k) / 2.0)
                    if base + k < envelope.count { envelope[base + k] += Float(level * (1 - fraction) * decay) }
                    if base + k + 1 < envelope.count { envelope[base + k + 1] += Float(level * fraction * decay) }
                }
            }
            beat += 1
        }
        return envelope
    }

    func testEstimateBpmFromEnvelopeKnownTempos() {
        let analyzer = WaveformAnalyzer.shared
        for bpm in [90.0, 100.0, 120.0, 128.0, 140.0, 150.0] {
            XCTAssertEqual(analyzer.estimateBpmFromEnvelope(pulseEnvelope(bpm: bpm), hopMs: 10), bpm, accuracy: 1.0)
            XCTAssertEqual(analyzer.estimateBpmFromEnvelope(pulseEnvelope(bpm: bpm, hatLevel: 0.5), hopMs: 10), bpm, accuracy: 1.0)
        }
    }

    func testEstimateBpmFromEnvelopeHalfAndDoubleTime() {
        let analyzer = WaveformAnalyzer.shared
        XCTAssertEqual(analyzer.estimateBpmFromEnvelope(pulseEnvelope(bpm: 70), hopMs: 10), 70.0, accuracy: 1.0)
        let ambiguous = analyzer.estimateBpmFromEnvelope(pulseEnvelope(bpm: 70, hatLevel: 0.5), hopMs: 10)
        XCTAssertTrue(abs(ambiguous - 70.0) <= 1.0 || abs(ambiguous - 140.0) <= 1.0)
        let tooFast = analyzer.estimateBpmFromEnvelope(pulseEnvelope(bpm: 200), hopMs: 10)
        XCTAssertTrue(tooFast >= 65.0 && tooFast <= 175.0)
        XCTAssertTrue(abs(tooFast - 100.0) <= 1.0 || abs(tooFast - 133.3) <= 1.5)
        XCTAssertEqual(analyzer.estimateBpmFromEnvelope([Float](repeating: 0.5, count: 100), hopMs: 10), 128.0)
        XCTAssertEqual(analyzer.estimateBpmFromEnvelope([Float](repeating: 0, count: 6000), hopMs: 10), 128.0)
    }

    func testClickTrackFileBpmDetectionAndStaleCacheRecompute() async throws {
        let bpm = 126.0
        let sampleRate = 44_100.0
        let frames = Int(sampleRate * 60)
        let fileName = "click_track_\(UUID().uuidString).wav"
        let url = SQLiteDatabase.shared.musicDirectoryURL.appendingPathComponent(fileName)
        defer { try? FileManager.default.removeItem(at: url) }

        let format = try XCTUnwrap(AVAudioFormat(commonFormat: .pcmFormatFloat32, sampleRate: sampleRate, channels: 2, interleaved: false))
        let buffer = try XCTUnwrap(AVAudioPCMBuffer(pcmFormat: format, frameCapacity: AVAudioFrameCount(frames)))
        buffer.frameLength = AVAudioFrameCount(frames)
        let beatFrames = sampleRate * 60.0 / bpm
        var beat = 0
        while Double(beat) * beatFrames < Double(frames) {
            let start = Int(Double(beat) * beatFrames)
            for k in 0..<1200 where start + k < frames {
                let value = Float(sin(Double(k) * 0.15) * exp(-Double(k) / 300.0) * 0.6)
                buffer.floatChannelData![0][start + k] = value
                buffer.floatChannelData![1][start + k] = value
            }
            beat += 1
        }
        do {
            let file = try AVAudioFile(forWriting: url, settings: [
                AVFormatIDKey: kAudioFormatLinearPCM,
                AVSampleRateKey: sampleRate,
                AVNumberOfChannelsKey: 2,
                AVLinearPCMBitDepthKey: 16,
                AVLinearPCMIsFloatKey: false
            ])
            try file.write(from: buffer)
        }

        let staleSamples = [Float](repeating: 0.5, count: 800)
        ClassRepository.shared.saveWaveform(for: fileName, samples: staleSamples, durationMs: 60_000, bpm: 99.0)
        XCTAssertEqual(ClassRepository.shared.fetchWaveform(for: fileName)?.analysisVersion, 0)

        let (_, durationMs, detected) = await WaveformAnalyzer.shared.analyzeWaveform(for: fileName)
        XCTAssertEqual(detected, bpm, accuracy: 1.0)
        XCTAssertEqual(Double(durationMs), 60_000, accuracy: 100)
        XCTAssertEqual(ClassRepository.shared.fetchWaveform(for: fileName)?.analysisVersion, WaveformAnalyzer.analysisVersion)
    }

    func testM4RealtimeCalorieAccumulationAndBounds() {
        let totalClassSec = 3000
        let totalCalories = 500.0

        var elapsedSec = 0
        var ratio = min(1.0, max(0.0, Double(elapsedSec) / Double(totalClassSec)))
        XCTAssertEqual(Int(totalCalories * ratio), 0)

        elapsedSec = 1500
        ratio = min(1.0, max(0.0, Double(elapsedSec) / Double(totalClassSec)))
        XCTAssertEqual(Int(totalCalories * ratio), 250)

        elapsedSec = 3000
        ratio = min(1.0, max(0.0, Double(elapsedSec) / Double(totalClassSec)))
        XCTAssertEqual(Int(totalCalories * ratio), 500)

        elapsedSec = 3200
        ratio = min(1.0, max(0.0, Double(elapsedSec) / Double(totalClassSec)))
        XCTAssertEqual(Int(totalCalories * ratio), 500)
    }

    func testM4IntensityZoneColorMapping() {
        let z1 = FitnessRiderTheme.colorForZone(1)
        let z2 = FitnessRiderTheme.colorForZone(2)
        let z3 = FitnessRiderTheme.colorForZone(3)
        let z4 = FitnessRiderTheme.colorForZone(4)
        let z5 = FitnessRiderTheme.colorForZone(5)

        XCTAssertEqual(z1, FitnessRiderTheme.zone1)
        XCTAssertEqual(z2, FitnessRiderTheme.zone2)
        XCTAssertEqual(z3, FitnessRiderTheme.zone3)
        XCTAssertEqual(z4, FitnessRiderTheme.zone4)
        XCTAssertEqual(z5, FitnessRiderTheme.zone5)
    }

    func testM4AudioSeekingBounds() {
        let duration = 180.0

        var currentOffset = 5.0
        var targetOffset = min(duration, max(0.0, currentOffset - 10.0))
        XCTAssertEqual(targetOffset, 0.0, accuracy: 0.001)

        currentOffset = 30.0
        targetOffset = min(duration, max(0.0, currentOffset + 10.0))
        XCTAssertEqual(targetOffset, 40.0, accuracy: 0.001)

        currentOffset = 175.0
        targetOffset = min(duration, max(0.0, currentOffset + 10.0))
        XCTAssertEqual(targetOffset, 180.0, accuracy: 0.001)
    }

    func testResolveUniqueMusicFileNameAppendsSuffixOnCollision() {
        XCTAssertEqual(resolveUniqueMusicFileName("track.mp3", existingNames: []), "track.mp3")

        XCTAssertEqual(
            resolveUniqueMusicFileName("track.mp3", existingNames: ["track.mp3"]),
            "track_1.mp3"
        )

        XCTAssertEqual(
            resolveUniqueMusicFileName("track.mp3", existingNames: ["track.mp3", "track_1.mp3"]),
            "track_2.mp3"
        )

        XCTAssertEqual(resolveUniqueMusicFileName("track", existingNames: ["track"]), "track_1")
    }

    func testMusicTitleFromFileNameStripsExtension() {
        XCTAssertEqual(musicTitleFromFileName("我的歌曲.mp3"), "我的歌曲")
        XCTAssertEqual(musicTitleFromFileName("no_extension"), "no_extension")
    }

    func testBuildSegmentsForImportedTracksMapsEachUriToOneSegment() {
        let classId = UUID()
        let tracks = [
            ImportedTrackInfo(fileName: "track_1.mp3", durationMs: 0, bpm: 0.0),
            ImportedTrackInfo(fileName: "曲目二.mp3", durationMs: 245_000, bpm: 132.5),
            ImportedTrackInfo(fileName: "track_1_1.mp3", durationMs: 180_000, bpm: 0.0)
        ]

        let segments = buildSegmentsForImportedTracks(tracks: tracks, classId: classId, startOrderIndex: 2)

        XCTAssertEqual(segments.count, 3)

        XCTAssertEqual(segments[0].orderIndex, 2)
        XCTAssertEqual(segments[1].orderIndex, 3)
        XCTAssertEqual(segments[2].orderIndex, 4)
        segments.forEach { XCTAssertEqual($0.classId, classId) }

        XCTAssertEqual(segments[0].title, "track_1")
        XCTAssertEqual(segments[1].title, "曲目二")
        XCTAssertEqual(segments[1].durationMs, 245_000)

        XCTAssertEqual(segments[0].durationMs, 300_000)
        XCTAssertEqual(segments[0].baseBpm, 128.0, accuracy: 0.001)
        XCTAssertEqual(segments[1].baseBpm, 132.5, accuracy: 0.001)
        XCTAssertEqual(segments[2].durationMs, 180_000)
        XCTAssertEqual(segments[2].baseBpm, 128.0, accuracy: 0.001)

        segments.forEach { XCTAssertFalse($0.cues.isEmpty) }
    }

    func testBuildMusicLibraryTracksReadsCacheAndSortsByTitle() {
        let cache: [String: (Int, Double)] = [
            "b_track.mp3": (210_000, 118.0),
            "a_track.mp3": (190_000, 126.0)
        ]
        let tracks = buildMusicLibraryTracks(fileNames: ["b_track.mp3", "c_no_cache.mp3", "a_track.mp3"]) { cache[$0] }

        XCTAssertEqual(tracks.map { $0.title }, ["a_track", "b_track", "c_no_cache"])

        let aTrack = tracks.first { $0.fileName == "a_track.mp3" }!
        XCTAssertEqual(aTrack.durationMs, 190_000)
        XCTAssertEqual(aTrack.bpm, 126.0, accuracy: 0.001)

        let noCacheTrack = tracks.first { $0.fileName == "c_no_cache.mp3" }!
        XCTAssertEqual(noCacheTrack.durationMs, 300_000)
        XCTAssertEqual(noCacheTrack.bpm, 128.0, accuracy: 0.001)
    }

    func testFilterMusicLibraryTracksMatchesTitleCaseInsensitive() {
        let tracks = [
            MusicLibraryTrack(fileName: "Sprint Fire.mp3", title: "Sprint Fire", durationMs: 240_000, bpm: 140.0),
            MusicLibraryTrack(fileName: "warmup_groove.mp3", title: "warmup_groove", durationMs: 300_000, bpm: 120.0),
            MusicLibraryTrack(fileName: "climb_anthem.mp3", title: "climb_anthem", durationMs: 420_000, bpm: 130.0)
        ]

        XCTAssertEqual(filterMusicLibraryTracks(tracks, query: "").count, 3)
        XCTAssertEqual(filterMusicLibraryTracks(tracks, query: "sprint").count, 1)
        XCTAssertEqual(filterMusicLibraryTracks(tracks, query: "SPRINT").first?.title, "Sprint Fire")
        XCTAssertEqual(filterMusicLibraryTracks(tracks, query: "不存在的曲名").count, 0)
    }

    func testBuildSegmentsFromLibrarySelectionReusesExistingFilesWithoutCopying() {
        let classId = UUID()
        let selected = [
            MusicLibraryTrack(fileName: "climb_anthem.mp3", title: "climb_anthem", durationMs: 420_000, bpm: 130.0),
            MusicLibraryTrack(fileName: "sprint_fire.mp3", title: "sprint_fire", durationMs: 240_000, bpm: 140.0)
        ]

        let segments = buildSegmentsFromLibrarySelection(tracks: selected, classId: classId, startOrderIndex: 3)

        XCTAssertEqual(segments.count, 2)
        XCTAssertEqual(segments[0].orderIndex, 3)
        XCTAssertEqual(segments[1].orderIndex, 4)
        XCTAssertEqual(segments[0].musicFileName, "climb_anthem.mp3")
        XCTAssertEqual(segments[1].musicFileName, "sprint_fire.mp3")
        XCTAssertEqual(segments[0].title, "climb_anthem")
        XCTAssertEqual(segments[0].durationMs, 420_000)
        XCTAssertEqual(segments[0].baseBpm, 130.0, accuracy: 0.001)
        XCTAssertEqual(segments[1].durationMs, 240_000)
        XCTAssertEqual(segments[1].baseBpm, 140.0, accuracy: 0.001)
    }

    func testMusicSourceIsExternalDetectsPrefix() {
        XCTAssertTrue(MusicSource.isExternal("extfolder://Coach/warmup.mp3"))
        XCTAssertFalse(MusicSource.isExternal("track.mp3"))
        XCTAssertFalse(MusicSource.isExternal(""))
    }

    func testIsAudioFileNameMatchesKnownExtensions() {
        XCTAssertTrue(isAudioFileName("track.mp3"))
        XCTAssertTrue(isAudioFileName("TRACK.MP3"))
        XCTAssertTrue(isAudioFileName("track.m4a"))
        XCTAssertFalse(isAudioFileName("cover.jpg"))
        XCTAssertFalse(isAudioFileName("readme.txt"))
    }

    func testListExternalMusicEntriesRespectsIncludeSubdirectoriesAndFiltersNonAudio() throws {
        let tempDir = FileManager.default.temporaryDirectory.appendingPathComponent("ext_music_test_\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: tempDir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: tempDir) }

        let subDir = tempDir.appendingPathComponent("Warmups")
        try FileManager.default.createDirectory(at: subDir, withIntermediateDirectories: true)

        try Data().write(to: tempDir.appendingPathComponent("top_level.mp3"))
        try Data().write(to: tempDir.appendingPathComponent("cover.jpg"))
        try Data().write(to: subDir.appendingPathComponent("nested.m4a"))

        let shallow = listExternalMusicEntries(baseURL: tempDir, includeSubdirectories: false)
        XCTAssertEqual(shallow.map { $0.displayName }, ["top_level.mp3"])

        let deep = listExternalMusicEntries(baseURL: tempDir, includeSubdirectories: true)
        let names = Set(deep.map { $0.displayName })
        XCTAssertEqual(names, ["top_level.mp3", "nested.m4a"])
        let nested = deep.first { $0.displayName == "nested.m4a" }
        XCTAssertEqual(nested?.relativePath, "Warmups/nested.m4a")
    }

    func testICloudPlaceholderNameRecognisesPlaceholdersOnly() {
        XCTAssertEqual(iCloudPlaceholderName(for: ".Sprint Fire.mp3.icloud"), "Sprint Fire.mp3")
        XCTAssertNil(iCloudPlaceholderName(for: "Sprint Fire.mp3"))
        XCTAssertNil(iCloudPlaceholderName(for: ".DS_Store"))
        XCTAssertNil(iCloudPlaceholderName(for: ".icloud"))
    }

    func testListExternalMusicEntriesSurfacesICloudPlaceholders() throws {
        let tempDir = FileManager.default.temporaryDirectory.appendingPathComponent("ext_icloud_test_\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: tempDir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: tempDir) }

        let subDir = tempDir.appendingPathComponent("Warmups")
        try FileManager.default.createDirectory(at: subDir, withIntermediateDirectories: true)

        try Data().write(to: tempDir.appendingPathComponent("downloaded.mp3"))
        try Data().write(to: tempDir.appendingPathComponent(".not_downloaded.mp3.icloud"))
        try Data().write(to: tempDir.appendingPathComponent(".DS_Store"))
        try Data().write(to: tempDir.appendingPathComponent(".cover.jpg.icloud"))
        try Data().write(to: subDir.appendingPathComponent(".nested.m4a.icloud"))

        let deep = listExternalMusicEntries(baseURL: tempDir, includeSubdirectories: true)
        XCTAssertEqual(Set(deep.map { $0.displayName }), ["downloaded.mp3", "not_downloaded.mp3", "nested.m4a"])

        let nested = deep.first { $0.displayName == "nested.m4a" }
        XCTAssertEqual(nested?.relativePath, "Warmups/nested.m4a")
        XCTAssertEqual(nested?.isCloudPlaceholder, true)
        XCTAssertEqual(deep.first { $0.displayName == "downloaded.mp3" }?.isCloudPlaceholder, false)

        try Data().write(to: tempDir.appendingPathComponent(".downloaded.mp3.icloud"))
        let racing = listExternalMusicEntries(baseURL: tempDir, includeSubdirectories: false)
        XCTAssertEqual(racing.filter { $0.displayName == "downloaded.mp3" }.count, 1)
        XCTAssertEqual(racing.first { $0.displayName == "downloaded.mp3" }?.isCloudPlaceholder, false)
    }

    func testBuildSegmentsFromExternalSelectionUsesExtFolderPrefixAndDisplayTitle() {
        let classId = UUID()
        let entries = [
            ExternalMusicEntry(relativePath: "Coach/warmup.mp3", displayName: "warmup.mp3"),
            ExternalMusicEntry(relativePath: "sprint.mp3", displayName: "sprint.mp3")
        ]

        let segments = buildSegmentsFromExternalSelection(
            entries: entries,
            analyzed: [
                "extfolder://Coach/warmup.mp3": (durationMs: 212_000, bpm: 118.5),
                "extfolder://sprint.mp3": (durationMs: 187_500, bpm: 140.0)
            ],
            classId: classId,
            startOrderIndex: 2
        )

        XCTAssertEqual(segments.count, 2)
        XCTAssertEqual(segments[0].orderIndex, 2)
        XCTAssertEqual(segments[1].orderIndex, 3)
        XCTAssertEqual(segments[0].musicFileName, "extfolder://Coach/warmup.mp3")
        XCTAssertEqual(segments[1].musicFileName, "extfolder://sprint.mp3")
        XCTAssertEqual(segments[0].title, "warmup")
        XCTAssertEqual(segments[1].title, "sprint")
        XCTAssertEqual(segments[0].durationMs, 212_000)
        XCTAssertEqual(segments[0].baseBpm, 118.5, accuracy: 0.001)
        XCTAssertEqual(segments[1].durationMs, 187_500)
        XCTAssertEqual(segments[1].baseBpm, 140.0, accuracy: 0.001)
        XCTAssertTrue(MusicSource.isExternal(segments[0].musicFileName))
    }

    func testBuildSegmentsFromExternalSelectionFallsBackWhenNotAnalyzed() {
        let segments = buildSegmentsFromExternalSelection(
            entries: [ExternalMusicEntry(relativePath: "a.mp3", displayName: "a.mp3")],
            analyzed: [:],
            classId: UUID(),
            startOrderIndex: 0
        )
        XCTAssertEqual(segments[0].durationMs, 300_000)
        XCTAssertEqual(segments[0].baseBpm, 128.0, accuracy: 0.001)
    }

    func testSegmentWithAnalyzedTrackWriteBackRules() {
        var base = WorkoutSegment(title: "t", musicFileName: "t.mp3", durationMs: 300_000, baseBpm: 128.0)
        let updated = segmentWithAnalyzedTrack(base, durationMs: 201_000, bpm: 120.0)
        XCTAssertEqual(updated.durationMs, 201_000)
        XCTAssertEqual(updated.baseBpm, 120.0, accuracy: 0.001)

        base.baseBpm = 100.0
        let keptBpm = segmentWithAnalyzedTrack(base, durationMs: 201_000, bpm: 120.0)
        XCTAssertEqual(keptBpm.durationMs, 201_000)
        XCTAssertEqual(keptBpm.baseBpm, 100.0, accuracy: 0.001)

        var real = WorkoutSegment(title: "t", musicFileName: "t.mp3", durationMs: 201_000, baseBpm: 120.0)
        XCTAssertEqual(segmentWithAnalyzedTrack(real, durationMs: 201_000, bpm: 120.0), real)

        real.baseBpm = 128.0
        XCTAssertEqual(segmentWithAnalyzedTrack(real, durationMs: 300_000, bpm: 128.0), real)
    }

    func testSegmentsNeedingDurationRepairPicksOnlyPlaceholderDurationWithMusic() {
        let needs = WorkoutSegment(title: "a", musicFileName: "a.mp3", durationMs: 300_000)
        let fixed = WorkoutSegment(title: "b", musicFileName: "b.mp3", durationMs: 201_000)
        let noMusic = WorkoutSegment(title: "c", musicFileName: "", durationMs: 300_000)
        let blankMusic = WorkoutSegment(title: "d", musicFileName: "  ", durationMs: 300_000)
        XCTAssertEqual(segmentsNeedingDurationRepair([needs, fixed, noMusic, blankMusic]), [needs])
    }

    func testIsStreamingSegment() {
        XCTAssertTrue(isStreamingSegment(WorkoutSegment(musicFileName: "")))
        XCTAssertTrue(isStreamingSegment(WorkoutSegment(musicFileName: "   ")))
        XCTAssertFalse(isStreamingSegment(WorkoutSegment(musicFileName: "missing.mp3")))
    }

    func testNormalizedStreamingPlaylistUrl() {
        let spotify = "https://open.spotify.com/playlist/37i9dQZF1DX?si=abc"
        XCTAssertEqual(normalizedStreamingPlaylistUrl(spotify), spotify)
        XCTAssertEqual(normalizedStreamingPlaylistUrl("  \(spotify) \n"), spotify)
        XCTAssertEqual(normalizedStreamingPlaylistUrl("https://www.kkbox.com/tw/zh/playlist/abc"), "https://www.kkbox.com/tw/zh/playlist/abc")
        XCTAssertEqual(normalizedStreamingPlaylistUrl(""), "")
        XCTAssertEqual(normalizedStreamingPlaylistUrl("   "), "")
        XCTAssertNil(normalizedStreamingPlaylistUrl("http://open.spotify.com/playlist/abc"))
        XCTAssertNil(normalizedStreamingPlaylistUrl("intent://scan/#Intent;scheme=zxing;end"))
        XCTAssertNil(normalizedStreamingPlaylistUrl("spotify:playlist:37i9dQZF1DX"))
        XCTAssertNil(normalizedStreamingPlaylistUrl("file:///sdcard/list.m3u"))
        XCTAssertNil(normalizedStreamingPlaylistUrl("javascript:alert(1)"))
        XCTAssertNil(normalizedStreamingPlaylistUrl("https://"))
        XCTAssertNil(normalizedStreamingPlaylistUrl("https:///playlist"))
        XCTAssertNil(normalizedStreamingPlaylistUrl("open.spotify.com/playlist/abc"))
        XCTAssertNil(normalizedStreamingPlaylistUrl("https://open.spotify.com/play list"))
    }

    func testRiderClassArchiveStreamingPlaylistUrl() throws {
        let url = "https://open.spotify.com/playlist/37i9dQZF1DX"
        let archiveService = RiderClassArchiveService.shared
        let archiveURL = try archiveService.exportRiderClass(for: WorkoutClass(title: "歌單課表", streamingPlaylistUrl: url))
        let imported = try archiveService.importRiderClass(from: archiveURL)
        XCTAssertEqual(imported.streamingPlaylistUrl, url)
        try? FileManager.default.removeItem(at: archiveURL)
        ClassRepository.shared.deleteClass(byId: imported.id)

        let decoder = JSONDecoder()
        decoder.dateDecodingStrategy = .iso8601
        let legacyJson = """
        {"id":"\(UUID().uuidString)","title":"舊課表","author":"A","createdAt":"2026-01-01T00:00:00Z","totalDurationMs":0,"estimatedCalories":0,"segments":[]}
        """
        XCTAssertEqual(try decoder.decode(WorkoutClass.self, from: Data(legacyJson.utf8)).streamingPlaylistUrl, "")

        for bad in ["http://open.spotify.com/x", "intent://x#Intent;end", "spotify:playlist:abc", "file:///x", "not a url", "12"] {
            let badJson = """
            {"id":"\(UUID().uuidString)","title":"壞連結","author":"A","createdAt":"2026-01-01T00:00:00Z","totalDurationMs":0,"estimatedCalories":0,"segments":[],"streamingPlaylistUrl":"\(bad)"}
            """
            XCTAssertEqual(try decoder.decode(WorkoutClass.self, from: Data(badJson.utf8)).streamingPlaylistUrl, "")
        }

        let nullJson = """
        {"id":"\(UUID().uuidString)","title":"null","author":"A","createdAt":"2026-01-01T00:00:00Z","totalDurationMs":0,"estimatedCalories":0,"segments":[],"streamingPlaylistUrl":null}
        """
        XCTAssertEqual(try decoder.decode(WorkoutClass.self, from: Data(nullJson.utf8)).streamingPlaylistUrl, "")
    }

    func testRegenerateIdsKeepsStreamingPlaylistUrl() {
        let url = "https://open.spotify.com/playlist/abc"
        let regenerated = RiderClassArchiveService.regenerateIds(for: WorkoutClass(streamingPlaylistUrl: url))
        XCTAssertEqual(regenerated.streamingPlaylistUrl, url)
    }

    func testStreamingPlaylistUrlPersistsThroughRepository() {
        let url = "https://open.spotify.com/playlist/37i9dQZF1DX"
        let workoutClass = WorkoutClass(title: "歌單存檔", streamingPlaylistUrl: url)
        ClassRepository.shared.saveClass(workoutClass)
        XCTAssertEqual(ClassRepository.shared.fetchClass(byId: workoutClass.id)?.streamingPlaylistUrl, url)
        XCTAssertEqual(ClassRepository.shared.fetchAllClasses().first(where: { $0.id == workoutClass.id })?.streamingPlaylistUrl, url)

        var cleared = workoutClass
        cleared.streamingPlaylistUrl = ""
        ClassRepository.shared.saveClass(cleared)
        XCTAssertEqual(ClassRepository.shared.fetchClass(byId: workoutClass.id)?.streamingPlaylistUrl, "")

        ClassRepository.shared.deleteClass(byId: workoutClass.id)
    }

    func testRestoringLegacyBackupWithoutPlaylistColumnKeepsClasses() throws {
        let backupService = SQLiteBackupService.shared
        guard let originalBackup = backupService.exportBackupFile() else {
            XCTFail("Backup export returned nil")
            return
        }
        defer {
            try? backupService.restoreFromFile(at: originalBackup)
            try? FileManager.default.removeItem(at: originalBackup)
        }

        let legacyURL = FileManager.default.temporaryDirectory.appendingPathComponent("legacy_\(UUID().uuidString).sqlite")
        defer { try? FileManager.default.removeItem(at: legacyURL) }
        let legacyId = UUID()
        var legacyDb: OpaquePointer?
        XCTAssertEqual(sqlite3_open(legacyURL.path, &legacyDb), SQLITE_OK)
        let legacySql = """
        CREATE TABLE classes (id TEXT PRIMARY KEY, title TEXT NOT NULL, author TEXT NOT NULL, created_at TEXT NOT NULL, total_duration_ms INTEGER NOT NULL DEFAULT 0, estimated_calories REAL NOT NULL DEFAULT 0.0);
        INSERT INTO classes VALUES ('\(legacyId.uuidString)', '舊版課表', 'Coach', '2026-01-01T00:00:00Z', 0, 0.0);
        """
        XCTAssertEqual(sqlite3_exec(legacyDb, legacySql, nil, nil, nil), SQLITE_OK)
        sqlite3_close(legacyDb)

        try backupService.restoreFromFile(at: legacyURL)

        let restored = ClassRepository.shared.fetchClass(byId: legacyId)
        XCTAssertEqual(restored?.title, "舊版課表")
        XCTAssertEqual(restored?.streamingPlaylistUrl, "")
    }

    func testStreamingDurationMs() {
        XCTAssertEqual(streamingDurationMs(minutes: 3, seconds: 35), 215_000)
        XCTAssertEqual(streamingDurationMs(minutes: 0, seconds: 1), 1_000)
        XCTAssertEqual(streamingDurationMs(minutes: 60, seconds: 0), 3_600_000)
        XCTAssertNil(streamingDurationMs(minutes: 3, seconds: 60))
        XCTAssertNil(streamingDurationMs(minutes: 0, seconds: 0))
        XCTAssertNil(streamingDurationMs(minutes: 60, seconds: 1))
        XCTAssertNil(streamingDurationMs(minutes: 61, seconds: 0))
        XCTAssertNil(streamingDurationMs(minutes: -1, seconds: 30))
        XCTAssertNil(streamingDurationMs(minutes: 3, seconds: -1))
    }

    func testStreamingDurationMsFromInput() {
        XCTAssertEqual(streamingDurationMsFromInput(minutesText: "3", secondsText: "35"), 215_000)
        XCTAssertEqual(streamingDurationMsFromInput(minutesText: "", secondsText: "45"), 45_000)
        XCTAssertEqual(streamingDurationMsFromInput(minutesText: "3", secondsText: ""), 180_000)
        XCTAssertNil(streamingDurationMsFromInput(minutesText: "", secondsText: ""))
        XCTAssertNil(streamingDurationMsFromInput(minutesText: "3", secondsText: "75"))
        XCTAssertNil(streamingDurationMsFromInput(minutesText: "x", secondsText: "10"))
    }

    func testBuildStreamingSegmentHasNoMusicFileAndKeepsEnteredValues() {
        let classId = UUID()
        let segment = buildStreamingSegment(title: "Blinding Lights", durationMs: 200_000, classId: classId, startOrderIndex: 4)
        XCTAssertTrue(isStreamingSegment(segment))
        XCTAssertEqual(segment.title, "Blinding Lights")
        XCTAssertEqual(segment.durationMs, 200_000)
        XCTAssertEqual(segment.baseBpm, 128.0, accuracy: 0.0001)
        XCTAssertEqual(segment.playbackRate, 1.0, accuracy: 0.0001)
        XCTAssertEqual(segment.classId, classId)
        XCTAssertEqual(segment.orderIndex, 4)
    }

    func testSegmentWithAnalyzedTrackLeavesStreamingSegmentUntouched() {
        let streaming = WorkoutSegment(title: "s", musicFileName: "", durationMs: 215_000, baseBpm: 128.0)
        XCTAssertEqual(segmentWithAnalyzedTrack(streaming, durationMs: 180_000, bpm: 120.0), streaming)
    }

    func testCrossfadeDurationIsZeroWhenStreamingSegmentInvolved() {
        XCTAssertEqual(
            CrossfadeCalculator.effectiveDuration(
                requestedDuration: 3.0,
                segmentDuration: 60.0,
                isAutoPauseEnabled: false,
                involvesStreaming: true
            ),
            0.0,
            accuracy: 0.0001
        )
        XCTAssertEqual(
            CrossfadeCalculator.effectiveDuration(
                requestedDuration: 3.0,
                segmentDuration: 60.0,
                isAutoPauseEnabled: false,
                involvesStreaming: false
            ),
            3.0,
            accuracy: 0.0001
        )
        XCTAssertEqual(
            CrossfadeCalculator.manualJumpFadeDuration(
                requestedDuration: 3.0,
                targetSegmentDuration: 60.0,
                isAutoPauseEnabled: false,
                isPlaying: true,
                involvesStreaming: true
            ),
            0.0,
            accuracy: 0.0001
        )
    }

    func testShouldCorrectDurationRequiresMoreThanOneSecondDifference() {
        XCTAssertTrue(shouldCorrectDuration(segmentDurationMs: 300_000, playerDurationMs: 201_000))
        XCTAssertFalse(shouldCorrectDuration(segmentDurationMs: 201_500, playerDurationMs: 201_000))
        XCTAssertFalse(shouldCorrectDuration(segmentDurationMs: 201_000, playerDurationMs: 202_000))
        XCTAssertTrue(shouldCorrectDuration(segmentDurationMs: 201_000, playerDurationMs: 202_001))
        XCTAssertFalse(shouldCorrectDuration(segmentDurationMs: 300_000, playerDurationMs: 0))
        XCTAssertFalse(shouldCorrectDuration(segmentDurationMs: 300_000, playerDurationMs: -1))
    }

    func testFilterExternalMusicEntriesMatchesDisplayNameCaseInsensitive() {
        let entries = [
            ExternalMusicEntry(relativePath: "a", displayName: "Sprint Fire.mp3"),
            ExternalMusicEntry(relativePath: "b", displayName: "warmup_groove.mp3")
        ]

        XCTAssertEqual(filterExternalMusicEntries(entries, query: "").count, 2)
        XCTAssertEqual(filterExternalMusicEntries(entries, query: "sprint").count, 1)
        XCTAssertEqual(filterExternalMusicEntries(entries, query: "SPRINT").first?.displayName, "Sprint Fire.mp3")
        XCTAssertEqual(filterExternalMusicEntries(entries, query: "不存在").count, 0)
    }

    func testCopyMusicFileOrCleanupRemovesLeftoverOnFailure() throws {
        let tempDir = FileManager.default.temporaryDirectory.appendingPathComponent("music_import_test_\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: tempDir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: tempDir) }

        let destURL = tempDir.appendingPathComponent("track.mp3")
        try Data([0x01, 0x02, 0x03]).write(to: destURL)

        let missingSourceURL = tempDir.appendingPathComponent("does_not_exist.mp3")
        let copied = copyMusicFileOrCleanup(from: missingSourceURL, to: destURL)

        XCTAssertFalse(copied, "來源不存在，複製要回報失敗")
        XCTAssertFalse(
            FileManager.default.fileExists(atPath: destURL.path),
            "失敗後不能在目的檔名留下任何殘留檔案（半成品或舊檔）佔用檔名"
        )
    }

    func testCopyMusicFileOrCleanupSucceedsAndWritesFullContent() throws {
        let tempDir = FileManager.default.temporaryDirectory.appendingPathComponent("music_import_test_\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: tempDir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: tempDir) }

        let sourceURL = tempDir.appendingPathComponent("source.mp3")
        let sourceBytes = Data([1, 2, 3, 4, 5])
        try sourceBytes.write(to: sourceURL)
        let destURL = tempDir.appendingPathComponent("track.mp3")

        let copied = copyMusicFileOrCleanup(from: sourceURL, to: destURL)

        XCTAssertTrue(copied)
        XCTAssertEqual(try Data(contentsOf: destURL), sourceBytes)
    }

    func testExternalMusicFolderStorePersistsIncludeSubdirectoriesPreference() throws {
        let store = ExternalMusicFolderStore.shared
        let defaults = UserDefaults(suiteName: "FitnessRiderExternalFolderTest_\(UUID().uuidString)")!

        XCTAssertTrue(store.includeSubdirectories(defaults: defaults))
        XCTAssertFalse(store.isFolderConfigured(defaults: defaults))

        store.setIncludeSubdirectories(false, defaults: defaults)
        XCTAssertFalse(store.includeSubdirectories(defaults: defaults))

        let tempDir = FileManager.default.temporaryDirectory.appendingPathComponent("ext_folder_store_test_\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: tempDir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: tempDir) }
        try Data([9, 9]).write(to: tempDir.appendingPathComponent("song.mp3"))

        try store.persist(folderURL: tempDir, defaults: defaults)
        XCTAssertTrue(store.isFolderConfigured(defaults: defaults))

        let sawFile = store.withFileAccess(relativePath: "song.mp3", defaults: defaults) { url in
            FileManager.default.fileExists(atPath: url.path)
        }
        XCTAssertEqual(sawFile, true)

        store.clearFolder(defaults: defaults)
        XCTAssertFalse(store.isFolderConfigured(defaults: defaults))
        let afterClear = store.withFileAccess(relativePath: "song.mp3", defaults: defaults) { _ in true }
        XCTAssertNil(afterClear)
    }

    func testVersionLifecycleExpiration() {
        let baseDate = Date(timeIntervalSince1970: 1774000000)
        let manager = VersionLifecycleManager(buildDate: baseDate)
        let testDefaults = UserDefaults(suiteName: "FitnessRiderTestDefaults_\(UUID().uuidString)")!

        let oneDay: TimeInterval = 86400.0

        let day0 = baseDate
        XCTAssertFalse(manager.isExpired(currentTime: day0, defaults: testDefaults))
        XCTAssertEqual(manager.remainingDays(currentTime: day0, defaults: testDefaults), 7)

        let day3 = baseDate.addingTimeInterval(3 * oneDay)
        XCTAssertFalse(manager.isExpired(currentTime: day3, defaults: testDefaults))
        XCTAssertEqual(manager.remainingDays(currentTime: day3, defaults: testDefaults), 4)

        let day5 = baseDate.addingTimeInterval(5 * oneDay)
        let rem5 = manager.remainingDays(currentTime: day5, defaults: testDefaults)
        XCTAssertEqual(rem5, 2)
        XCTAssertTrue((1...7).contains(rem5))

        let day6 = baseDate.addingTimeInterval(6 * oneDay)
        XCTAssertFalse(manager.isExpired(currentTime: day6, defaults: testDefaults))
        XCTAssertEqual(manager.remainingDays(currentTime: day6, defaults: testDefaults), 1)

        let day7 = baseDate.addingTimeInterval(7 * oneDay)
        XCTAssertTrue(manager.isExpired(currentTime: day7, defaults: testDefaults))
        XCTAssertEqual(manager.remainingDays(currentTime: day7, defaults: testDefaults), 0)

        let day10 = baseDate.addingTimeInterval(10 * oneDay)
        XCTAssertTrue(manager.isExpired(currentTime: day10, defaults: testDefaults))
        XCTAssertEqual(manager.remainingDays(currentTime: day10, defaults: testDefaults), 0)

        let rollbackDefaults = UserDefaults(suiteName: "FitnessRiderRollback_\(UUID().uuidString)")!
        let day4 = baseDate.addingTimeInterval(4 * oneDay)
        XCTAssertFalse(manager.isExpired(currentTime: day4, defaults: rollbackDefaults))
        let day2 = baseDate.addingTimeInterval(2 * oneDay)
        XCTAssertTrue(manager.isExpired(currentTime: day2, defaults: rollbackDefaults))
        XCTAssertEqual(manager.remainingDays(currentTime: day2, defaults: rollbackDefaults), 0)

        let persistenceDefaults = UserDefaults(suiteName: "FitnessRiderPersistence_\(UUID().uuidString)")!
        XCTAssertTrue(manager.isExpired(currentTime: day10, defaults: persistenceDefaults))
        XCTAssertTrue(manager.isExpired(currentTime: day2, defaults: persistenceDefaults))
        XCTAssertEqual(manager.remainingDays(currentTime: day2, defaults: persistenceDefaults), 0)

        XCTAssertEqual(manager.expirationDate.timeIntervalSince(baseDate), 7.0 * 86400.0, accuracy: 0.001)

        XCTAssertFalse(manager.buildDateFormatted.isEmpty)
        XCTAssertFalse(manager.expirationDateFormatted.isEmpty)
        XCTAssertTrue(VersionLifecycleManager.updateURL.absoluteString.hasPrefix("https://"))
    }

    func testSevenDayTrialCalculationFromFirstLaunch() {
        let launchDate = Date(timeIntervalSince1970: 1775000000)
        let manager = VersionLifecycleManager(explicitFirstLaunchDate: launchDate)
        let testDefaults = UserDefaults(suiteName: "TrialTestDefaults_\(UUID().uuidString)")!
        let oneDay: TimeInterval = 86400.0

        XCTAssertFalse(manager.isExpired(currentTime: launchDate, defaults: testDefaults))
        XCTAssertEqual(manager.remainingDays(currentTime: launchDate, defaults: testDefaults), 7)

        let day3 = launchDate.addingTimeInterval(3 * oneDay)
        XCTAssertFalse(manager.isExpired(currentTime: day3, defaults: testDefaults))
        XCTAssertEqual(manager.remainingDays(currentTime: day3, defaults: testDefaults), 4)

        let day7 = launchDate.addingTimeInterval(7 * oneDay)
        XCTAssertTrue(manager.isExpired(currentTime: day7, defaults: testDefaults))
        XCTAssertEqual(manager.remainingDays(currentTime: day7, defaults: testDefaults), 0)

        XCTAssertFalse(manager.trialStartDateFormatted.isEmpty)
        XCTAssertEqual(manager.expirationDate.timeIntervalSince(launchDate), 7.0 * 86400.0, accuracy: 0.001)
    }

    func testPromoCodeActivationAndAntiAbuse() {
        let launchDate = Date(timeIntervalSince1970: 1775000000)
        let manager = VersionLifecycleManager(explicitFirstLaunchDate: launchDate)
        let testDefaults = UserDefaults(suiteName: "PromoTestDefaults_\(UUID().uuidString)")!
        let oneDay: TimeInterval = 86400.0

        let day10 = launchDate.addingTimeInterval(10 * oneDay)
        XCTAssertTrue(manager.isExpired(currentTime: day10, defaults: testDefaults))

        let promoRes = manager.activateLicenseCode("26FR-NR", defaults: testDefaults, overrideCurrentDate: day10)
        XCTAssertTrue(promoRes.success)
        XCTAssertTrue(promoRes.message.contains("30 天"))
        XCTAssertTrue(manager.isVIP)
        XCTAssertEqual(manager.vipPlanName, "推廣課程專屬版 (30天免費)")
        XCTAssertFalse(manager.isExpired(currentTime: day10, defaults: testDefaults))

        let duplicateRes = manager.activateLicenseCode("26FR-NR", defaults: testDefaults, overrideCurrentDate: day10)
        XCTAssertFalse(duplicateRes.success)
        XCTAssertTrue(duplicateRes.message.contains("無法重複領取") || duplicateRes.message.contains("已兌換過"))
    }

    func testVipLicenseCodeActivationUnlocksExpiredState() throws {
        let launchDate = Date(timeIntervalSince1970: 1775000000)
        let manager = VersionLifecycleManager(explicitFirstLaunchDate: launchDate)
        let testDefaults = UserDefaults(suiteName: "VipTestDefaults_\(UUID().uuidString)")!
        let oneDay: TimeInterval = 86400.0

        let day35 = launchDate.addingTimeInterval(35 * oneDay)
        XCTAssertTrue(manager.isExpired(currentTime: day35, defaults: testDefaults))

        let invalidRes = manager.activateLicenseCode("INVALID-KEY-1234", defaults: testDefaults)
        XCTAssertFalse(invalidRes.success)
        XCTAssertTrue(manager.isExpired(currentTime: day35, defaults: testDefaults))

        XCTAssertFalse(manager.activateLicenseCode("RIDER-VIP-2026-PASS", defaults: testDefaults).success)
        XCTAssertFalse(manager.activateLicenseCode("RIDER-VIP-0000", defaults: testDefaults).success)
        XCTAssertFalse(manager.activateLicenseCode("FITNESS-PRO-ANNUAL-KEY", defaults: testDefaults).success)
        XCTAssertTrue(manager.isExpired(currentTime: day35, defaults: testDefaults))

        let testKey = P256.Signing.PrivateKey()
        let testPublicKeyB64 = testKey.publicKey.derRepresentation.base64EncodedString()
        let validSerial = try signVipSerial(privateKey: testKey, serialIdHex: "AABBCCDD", planDays: 365)

        XCTAssertNil(VipSerialVerifier.verify(validSerial))
        XCTAssertFalse(manager.activateLicenseCode(validSerial, defaults: testDefaults).success)

        let validRes = manager.activateLicenseCode(validSerial, defaults: testDefaults, testVipPublicKeyOverride: testPublicKeyB64)
        XCTAssertTrue(validRes.success)
        XCTAssertTrue(manager.evaluateVipStatus(currentTime: day35, defaults: testDefaults))
        XCTAssertFalse(manager.isExpired(currentTime: day35, defaults: testDefaults))
        XCTAssertEqual(manager.remainingDays(currentTime: day35, defaults: testDefaults), 365)
    }

    func testStackedVipExpiryPureFunction() {
        let oneDay: TimeInterval = 86400.0
        let now: Double = 1_800_000_000

        XCTAssertEqual(VersionLifecycleManager.stackedVipExpiry(nowMs: now, currentExpiryMs: nil, planDays: 90), now + 90 * oneDay)
        XCTAssertEqual(VersionLifecycleManager.stackedVipExpiry(nowMs: now, currentExpiryMs: now + 30 * oneDay, planDays: 90), now + 30 * oneDay + 90 * oneDay)
        XCTAssertEqual(VersionLifecycleManager.stackedVipExpiry(nowMs: now, currentExpiryMs: now - 10 * oneDay, planDays: 90), now + 90 * oneDay)
    }

    func testIsLifetimeVipPureFunction() {
        let oneDay: TimeInterval = 86400.0
        let now: Double = 1_800_000_000

        XCTAssertFalse(VersionLifecycleManager.isLifetimeVip(expiresMs: now + 9 * 365 * oneDay, nowMs: now))
        XCTAssertTrue(VersionLifecycleManager.isLifetimeVip(expiresMs: now + 11 * 365 * oneDay, nowMs: now))
    }

    func testFreshLifetimeVipSerialDisplaysLifetimePlanNameAndMessage() throws {
        let launchDate = Date(timeIntervalSince1970: 1_800_000_000)
        let manager = VersionLifecycleManager(explicitFirstLaunchDate: launchDate)
        let testDefaults = UserDefaults(suiteName: "LifetimeVipTestDefaults_\(UUID().uuidString)")!

        let testKey = P256.Signing.PrivateKey()
        let testPublicKeyB64 = testKey.publicKey.derRepresentation.base64EncodedString()
        let serial = try signVipSerial(privateKey: testKey, serialIdHex: "9A9B9C9D", planDays: 36500)

        let res = manager.activateLicenseCode(serial, defaults: testDefaults, testVipPublicKeyOverride: testPublicKeyB64, overrideCurrentDate: launchDate)
        XCTAssertTrue(res.success)
        XCTAssertTrue(res.message.contains("終身版 (VIP)"))
        XCTAssertEqual(manager.vipPlanName, "終身版 (VIP)")
    }

    func testVipSerialStackingAddsPlanDaysToExistingExpiry() throws {
        let launchDate = Date(timeIntervalSince1970: 1_800_000_000)
        let manager = VersionLifecycleManager(explicitFirstLaunchDate: launchDate)
        let testDefaults = UserDefaults(suiteName: "VipStackTestDefaults_\(UUID().uuidString)")!
        let oneDay: TimeInterval = 86400.0

        let testKey = P256.Signing.PrivateKey()
        let testPublicKeyB64 = testKey.publicKey.derRepresentation.base64EncodedString()
        let serialA = try signVipSerial(privateKey: testKey, serialIdHex: "11112222", planDays: 100)
        let serialB = try signVipSerial(privateKey: testKey, serialIdHex: "33334444", planDays: 30)

        let resA = manager.activateLicenseCode(serialA, defaults: testDefaults, testVipPublicKeyOverride: testPublicKeyB64, overrideCurrentDate: launchDate)
        XCTAssertTrue(resA.success)
        let expiresAfterA = testDefaults.double(forKey: "fitness_rider_vip_expires")
        XCTAssertEqual(expiresAfterA, launchDate.timeIntervalSince1970 + 100 * oneDay)

        let resB = manager.activateLicenseCode(serialB, defaults: testDefaults, testVipPublicKeyOverride: testPublicKeyB64, overrideCurrentDate: launchDate)
        XCTAssertTrue(resB.success)
        let expiresAfterB = testDefaults.double(forKey: "fitness_rider_vip_expires")
        XCTAssertEqual(expiresAfterB, expiresAfterA + 30 * oneDay)
    }

    func testSameVipSerialRedeemedTwiceDoesNotAddDays() throws {
        let launchDate = Date(timeIntervalSince1970: 1_800_000_000)
        let manager = VersionLifecycleManager(explicitFirstLaunchDate: launchDate)
        let testDefaults = UserDefaults(suiteName: "VipRepeatTestDefaults_\(UUID().uuidString)")!
        let oneDay: TimeInterval = 86400.0

        let testKey = P256.Signing.PrivateKey()
        let testPublicKeyB64 = testKey.publicKey.derRepresentation.base64EncodedString()
        let serial = try signVipSerial(privateKey: testKey, serialIdHex: "55556666", planDays: 200)

        let first = manager.activateLicenseCode(serial, defaults: testDefaults, testVipPublicKeyOverride: testPublicKeyB64, overrideCurrentDate: launchDate)
        XCTAssertTrue(first.success)
        let expiresAfterFirst = testDefaults.double(forKey: "fitness_rider_vip_expires")
        XCTAssertEqual(expiresAfterFirst, launchDate.timeIntervalSince1970 + 200 * oneDay)

        let later = launchDate.addingTimeInterval(5 * oneDay)
        let second = manager.activateLicenseCode(serial, defaults: testDefaults, testVipPublicKeyOverride: testPublicKeyB64, overrideCurrentDate: later)
        XCTAssertTrue(second.success)
        XCTAssertTrue(second.message.contains("已在本設備使用過"))
        let expiresAfterSecond = testDefaults.double(forKey: "fitness_rider_vip_expires")
        XCTAssertEqual(expiresAfterSecond, expiresAfterFirst)
    }

    func testSameVipSerialReenteredAfterExpiryFails() throws {
        let launchDate = Date(timeIntervalSince1970: 1_800_000_000)
        let manager = VersionLifecycleManager(explicitFirstLaunchDate: launchDate)
        let testDefaults = UserDefaults(suiteName: "VipExpiredRepeatTestDefaults_\(UUID().uuidString)")!
        let oneDay: TimeInterval = 86400.0

        let testKey = P256.Signing.PrivateKey()
        let testPublicKeyB64 = testKey.publicKey.derRepresentation.base64EncodedString()
        let serial = try signVipSerial(privateKey: testKey, serialIdHex: "77778888", planDays: 10)

        let first = manager.activateLicenseCode(serial, defaults: testDefaults, testVipPublicKeyOverride: testPublicKeyB64, overrideCurrentDate: launchDate)
        XCTAssertTrue(first.success)

        let afterExpiry = launchDate.addingTimeInterval(20 * oneDay)
        let second = manager.activateLicenseCode(serial, defaults: testDefaults, testVipPublicKeyOverride: testPublicKeyB64, overrideCurrentDate: afterExpiry)
        XCTAssertFalse(second.success)
        XCTAssertTrue(second.message.contains("已到期"))
    }

    func testVipSerialVerifierRejectsTamperedAndWrongKeySerials() throws {
        let keyPairA = P256.Signing.PrivateKey()
        let keyPairB = P256.Signing.PrivateKey()
        let publicKeyA = keyPairA.publicKey.derRepresentation.base64EncodedString()

        let serial = try signVipSerial(privateKey: keyPairA, serialIdHex: "01020304", planDays: 30)

        let info = VipSerialVerifier.verify(serial, publicKeySPKIBase64Override: publicKeyA)
        XCTAssertEqual(info?.serialId, "01020304")
        XCTAssertEqual(info?.planDays, 30)

        let serialSignedByB = try signVipSerial(privateKey: keyPairB, serialIdHex: "01020304", planDays: 30)
        XCTAssertNil(VipSerialVerifier.verify(serialSignedByB, publicKeySPKIBase64Override: publicKeyA))

        let tamperedPayloadHex = "0101020304012C"
        let originalSigHex = String(serial.split(separator: "-").last!)
        let tampered = "FRVIP-\(tamperedPayloadHex)-\(originalSigHex)"
        XCTAssertNil(VipSerialVerifier.verify(tampered, publicKeySPKIBase64Override: publicKeyA))

        XCTAssertNil(VipSerialVerifier.verify("RIDER-VIP-2026-PASS", publicKeySPKIBase64Override: publicKeyA))
        XCTAssertNil(VipSerialVerifier.verify("RIDER-VIP-0000000000", publicKeySPKIBase64Override: publicKeyA))
    }

    func testPromoCodeOnlyAcceptsCurrentYear() {
        let currentYear = Calendar.current.component(.year, from: Date()) % 100
        let currentYearCode = String(format: "%02dFR-NR", currentYear)
        let pastYearCode = String(format: "%02dFR-NR", (currentYear - 1 + 100) % 100)
        let futureYearCode = String(format: "%02dFR-NR", (currentYear + 1) % 100)

        XCTAssertTrue(VersionLifecycleManager.isPromoCode(currentYearCode))
        XCTAssertFalse(VersionLifecycleManager.isPromoCode(pastYearCode))
        XCTAssertFalse(VersionLifecycleManager.isPromoCode(futureYearCode))
        XCTAssertFalse(VersionLifecycleManager.isPromoCode("99FR-NR"))
    }

    func testMissingOrZeroVipExpiryIsNotTreatedAsVip() {
        let testDefaults = UserDefaults(suiteName: "MissingExpiryTestDefaults_\(UUID().uuidString)")!
        testDefaults.set(true, forKey: "fitness_rider_vip_active")

        let manager = VersionLifecycleManager(explicitFirstLaunchDate: Date(timeIntervalSince1970: 1775000000))
        XCTAssertFalse(manager.evaluateVipStatus(currentTime: Date(timeIntervalSince1970: 1775000000), defaults: testDefaults))
        XCTAssertFalse(manager.evaluateVipStatus(currentTime: Date.distantFuture, defaults: testDefaults))
    }

    func testMustUpdateNeverLocksWhenBackendUnreachableOrDisabled() {
        XCTAssertFalse(LicenseVerificationService.computeMustUpdate(minSupportedVersionCode: 0, currentBuildNumber: 1))
        XCTAssertFalse(LicenseVerificationService.computeMustUpdate(minSupportedVersionCode: -1, currentBuildNumber: 1))
        XCTAssertFalse(LicenseVerificationService.computeMustUpdate(minSupportedVersionCode: 5, currentBuildNumber: 5))
        XCTAssertFalse(LicenseVerificationService.computeMustUpdate(minSupportedVersionCode: 5, currentBuildNumber: 6))
        XCTAssertTrue(LicenseVerificationService.computeMustUpdate(minSupportedVersionCode: 5, currentBuildNumber: 4))
    }

    func testBusinessConstantsMatchAcrossPlatforms() {
        let thisFilePath = URL(fileURLWithPath: #filePath)
        let repoRoot = thisFilePath
            .deletingLastPathComponent()
            .deletingLastPathComponent()
            .deletingLastPathComponent()
        let promoPropsURL = repoRoot.appendingPathComponent("promo.properties")

        guard let content = try? String(contentsOf: promoPropsURL, encoding: .utf8) else {
            XCTFail("無法讀取 promo.properties: \(promoPropsURL.path)")
            return
        }

        var baseTrialDays: Int? = nil
        var promoTrialDays: Int? = nil

        for line in content.components(separatedBy: .newlines) {
            let trimmed = line.trimmingCharacters(in: .whitespacesAndNewlines)
            if trimmed.hasPrefix("BASE_TRIAL_DAYS=") {
                baseTrialDays = Int(trimmed.replacingOccurrences(of: "BASE_TRIAL_DAYS=", with: "").trimmingCharacters(in: .whitespacesAndNewlines))
            } else if trimmed.hasPrefix("TRIAL_DAYS=") {
                promoTrialDays = Int(trimmed.replacingOccurrences(of: "TRIAL_DAYS=", with: "").trimmingCharacters(in: .whitespacesAndNewlines))
            }
        }

        XCTAssertEqual(baseTrialDays, 7, "BASE_TRIAL_DAYS 應為 7")
        XCTAssertEqual(promoTrialDays, 30, "TRIAL_DAYS 應為 30")
        XCTAssertEqual(VersionLifecycleManager.lifecycleDays, baseTrialDays, "VersionLifecycleManager.lifecycleDays 必須與 promo.properties 一致")
        XCTAssertEqual(VersionLifecycleManager.promoTotalTrialDays, promoTrialDays, "VersionLifecycleManager.promoTotalTrialDays 必須與 promo.properties 一致")
    }

    func testPromoCodeRedemptionFailsIfDeviceOlderThan30DaysAndDoesNotBurn() {
        let testDefaults = UserDefaults(suiteName: "PromoOlderThan30Days_\(UUID().uuidString)")!
        let now = Date()
        let thirtyFiveDaysAgo = now.addingTimeInterval(-35 * 86_400)
        let manager = VersionLifecycleManager(explicitFirstLaunchDate: thirtyFiveDaysAgo)

        let currentYear = Calendar.current.component(.year, from: Date()) % 100
        let promoCode = String(format: "%02dFR-NR", currentYear)

        let result = manager.activateLicenseCode(promoCode, defaults: testDefaults, overrideCurrentDate: now)
        XCTAssertFalse(result.success, "首次啟動超過 30 天之設備不可兌換推廣代碼")
        XCTAssertTrue(
            result.message.contains("超過 \(VersionLifecycleManager.promoTotalTrialDays) 天"),
            "錯誤訊息應清楚告知已超過 \(VersionLifecycleManager.promoTotalTrialDays) 天"
        )

        let redeemedList = testDefaults.stringArray(forKey: "fitness_rider_redeemed_promos") ?? []
        XCTAssertFalse(redeemedList.contains(promoCode), "失敗時不可將代碼寫入已兌換清單（不得白燒額度）")
        XCTAssertFalse(testDefaults.bool(forKey: "fitness_rider_vip_active"), "不可設為 VIP 啟用")
    }

    func testPromoCodeCannotDowngradeActivePaidVip() throws {
        let testDefaults = UserDefaults(suiteName: "PromoNoDowngrade_\(UUID().uuidString)")!
        let now = Date()
        let manager = VersionLifecycleManager(explicitFirstLaunchDate: now)

        let keyPair = P256.Signing.PrivateKey()
        let publicKeyB64 = keyPair.publicKey.derRepresentation.base64EncodedString()
        let serial = try signVipSerial(privateKey: keyPair, serialIdHex: "0A0B0C0D", planDays: 365)

        let vipResult = manager.activateLicenseCode(
            serial,
            defaults: testDefaults,
            testVipPublicKeyOverride: publicKeyB64,
            overrideCurrentDate: now
        )
        XCTAssertTrue(vipResult.success)
        let paidExpiresTs = testDefaults.double(forKey: "fitness_rider_vip_expires")
        XCTAssertEqual(paidExpiresTs, now.addingTimeInterval(365 * 86_400).timeIntervalSince1970, accuracy: 1.0)

        let currentYear = Calendar.current.component(.year, from: Date()) % 100
        let promoCode = String(format: "%02dFR-NR", currentYear)
        let promoResult = manager.activateLicenseCode(promoCode, defaults: testDefaults, overrideCurrentDate: now)

        XCTAssertFalse(promoResult.success, "推廣代碼不可覆蓋生效中的付費年繳 VIP")
        XCTAssertTrue(promoResult.message.contains("已有生效中的專業年繳版"))
        XCTAssertEqual(testDefaults.double(forKey: "fitness_rider_vip_expires"), paidExpiresTs, accuracy: 0.001)
        let redeemedList = testDefaults.stringArray(forKey: "fitness_rider_redeemed_promos") ?? []
        XCTAssertFalse(redeemedList.contains(promoCode), "被拒絕時不可白燒推廣碼額度")
    }

    func testPromoBlockedByPaidVipMessageOnlyBlocksPaidVip() {
        let defaults = UserDefaults(suiteName: "PromoGuard_\(UUID().uuidString)")!
        let now = Date()
        let manager = VersionLifecycleManager(explicitFirstLaunchDate: now)
        let currentYear = Calendar.current.component(.year, from: now) % 100
        let promoCode = String(format: "%02dFR-NR", currentYear)

        XCTAssertNil(manager.promoBlockedByPaidVipMessage(promoCode, defaults: defaults, currentTime: now))

        defaults.set(true, forKey: "fitness_rider_vip_active")
        defaults.set(now.addingTimeInterval(86_400).timeIntervalSince1970, forKey: "fitness_rider_vip_expires")
        defaults.set("25FR-NR", forKey: "fitness_rider_vip_code")
        XCTAssertNil(manager.promoBlockedByPaidVipMessage(promoCode, defaults: defaults, currentTime: now))
        defaults.set("promo_verified", forKey: "fitness_rider_vip_code")
        XCTAssertNil(manager.promoBlockedByPaidVipMessage(promoCode, defaults: defaults, currentTime: now))

        defaults.set("FRVIP-01020304FFFF-AABB", forKey: "fitness_rider_vip_code")
        XCTAssertTrue(
            manager.promoBlockedByPaidVipMessage(promoCode, defaults: defaults, currentTime: now)?
                .contains("已有生效中的專業年繳版") == true
        )

        XCTAssertNil(manager.promoBlockedByPaidVipMessage("FRVIP-01020304FFFF-AABB", defaults: defaults, currentTime: now))

        defaults.set(now.addingTimeInterval(-1).timeIntervalSince1970, forKey: "fitness_rider_vip_expires")
        XCTAssertNil(manager.promoBlockedByPaidVipMessage(promoCode, defaults: defaults, currentTime: now))
    }

    func testIsPromoVipCodeIsYearAgnostic() {
        XCTAssertTrue(VersionLifecycleManager.isPromoVipCode("26FR-NR"))
        XCTAssertTrue(VersionLifecycleManager.isPromoVipCode("99FR-NR"))
        XCTAssertTrue(VersionLifecycleManager.isPromoVipCode("promo_verified"))
        XCTAssertFalse(VersionLifecycleManager.isPromoVipCode("server_verified"))
        XCTAssertFalse(VersionLifecycleManager.isPromoVipCode("FRVIP-01020304FFFF-AABB"))
        XCTAssertFalse(VersionLifecycleManager.isPromoVipCode(nil))
    }

    func testDeviceIdentifierServiceKeychainAccessors() {
        let service = DeviceIdentifierService.shared
        let testKey = "app.fitnessrider.unit_test_key"
        let testVal = "test_value_\(UUID().uuidString)"

        service.setKeychainString(key: testKey, value: testVal)
        XCTAssertEqual(service.getKeychainString(key: testKey), testVal)

        service.deleteKeychainString(key: testKey)
        XCTAssertNil(service.getKeychainString(key: testKey))
    }

    func testZipSlipPathTraversalBlocked() {
        let tempDir = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try? FileManager.default.createDirectory(at: tempDir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: tempDir) }

        let baseStandardized = tempDir.standardizedFileURL.path
        let maliciousNames = [
            "../evil.mp3",
            "../../etc/passwd",
            "sub/../../evil.mp3"
        ]
        for name in maliciousNames {
            let destURL = tempDir.appendingPathComponent(name).standardizedFileURL
            let isSafe = destURL.path.hasPrefix(baseStandardized + "/")
            XCTAssertFalse(isSafe, "Path traversal name '\(name)' should be rejected")
        }

        let validURL = tempDir.appendingPathComponent("normal_track.mp3").standardizedFileURL
        XCTAssertTrue(validURL.path.hasPrefix(baseStandardized + "/"))
    }

    func testEqualPowerCrossfadeCalculation() {
        let (out0, in0) = CrossfadeCalculator.equalPowerVolumes(progress: 0.0)
        XCTAssertEqual(out0, 1.0, accuracy: 0.0001)
        XCTAssertEqual(in0, 0.0, accuracy: 0.0001)

        let (out1, in1) = CrossfadeCalculator.equalPowerVolumes(progress: 1.0)
        XCTAssertEqual(out1, 0.0, accuracy: 0.0001)
        XCTAssertEqual(in1, 1.0, accuracy: 0.0001)

        let (outMid, inMid) = CrossfadeCalculator.equalPowerVolumes(progress: 0.5)
        XCTAssertEqual(outMid, 0.7071, accuracy: 0.001)
        XCTAssertEqual(inMid, 0.7071, accuracy: 0.001)

        let testPoints = [0.0, 0.1, 0.25, 0.33, 0.5, 0.67, 0.75, 0.9, 1.0]
        for p in testPoints {
            let (vOut, vIn) = CrossfadeCalculator.equalPowerVolumes(progress: p)
            let totalPower = (vOut * vOut) + (vIn * vIn)
            XCTAssertEqual(totalPower, 1.0, accuracy: 0.001, "Power should be 1.0 at progress \(p)")
        }

        let (outNeg, inNeg) = CrossfadeCalculator.equalPowerVolumes(progress: -0.5)
        XCTAssertEqual(outNeg, 1.0, accuracy: 0.0001)
        XCTAssertEqual(inNeg, 0.0, accuracy: 0.0001)

        let (outOver, inOver) = CrossfadeCalculator.equalPowerVolumes(progress: 1.8)
        XCTAssertEqual(outOver, 0.0, accuracy: 0.0001)
        XCTAssertEqual(inOver, 1.0, accuracy: 0.0001)
    }

    func testEffectiveCrossfadeDuration() {
        let autoPauseDuration = CrossfadeCalculator.effectiveDuration(
            requestedDuration: 2.0,
            segmentDuration: 60.0,
            isAutoPauseEnabled: true
        )
        XCTAssertEqual(autoPauseDuration, 0.0)

        let zeroDuration = CrossfadeCalculator.effectiveDuration(
            requestedDuration: 0.0,
            segmentDuration: 60.0,
            isAutoPauseEnabled: false
        )
        XCTAssertEqual(zeroDuration, 0.0)

        let normalDuration = CrossfadeCalculator.effectiveDuration(
            requestedDuration: 2.0,
            segmentDuration: 60.0,
            isAutoPauseEnabled: false
        )
        XCTAssertEqual(normalDuration, 2.0)

        let shortDuration = CrossfadeCalculator.effectiveDuration(
            requestedDuration: 2.0,
            segmentDuration: 1.0,
            isAutoPauseEnabled: false
        )
        XCTAssertEqual(shortDuration, 0.5)
    }

    func testManualJumpFadeDuration() {
        let whilePaused = CrossfadeCalculator.manualJumpFadeDuration(
            requestedDuration: 2.0,
            targetSegmentDuration: 60.0,
            isAutoPauseEnabled: false,
            isPlaying: false
        )
        XCTAssertEqual(whilePaused, 0.0)

        let autoPauseEnabled = CrossfadeCalculator.manualJumpFadeDuration(
            requestedDuration: 2.0,
            targetSegmentDuration: 60.0,
            isAutoPauseEnabled: true,
            isPlaying: true
        )
        XCTAssertEqual(autoPauseEnabled, 0.0)

        let settingZero = CrossfadeCalculator.manualJumpFadeDuration(
            requestedDuration: 0.0,
            targetSegmentDuration: 60.0,
            isAutoPauseEnabled: false,
            isPlaying: true
        )
        XCTAssertEqual(settingZero, 0.0)

        let normal = CrossfadeCalculator.manualJumpFadeDuration(
            requestedDuration: 2.0,
            targetSegmentDuration: 60.0,
            isAutoPauseEnabled: false,
            isPlaying: true
        )
        XCTAssertEqual(normal, 2.0)

        let clampedByHalfSegment = CrossfadeCalculator.manualJumpFadeDuration(
            requestedDuration: 15.0,
            targetSegmentDuration: 20.0,
            isAutoPauseEnabled: false,
            isPlaying: true
        )
        XCTAssertEqual(clampedByHalfSegment, 10.0)
    }

    func testManualTailVolume() {
        let fullStartAtZero = CrossfadeCalculator.manualTailVolume(startVolume: 1.0, progress: 0.0)
        XCTAssertEqual(fullStartAtZero, 1.0, accuracy: 0.0001)

        let partialStartAtZero = CrossfadeCalculator.manualTailVolume(startVolume: 0.3, progress: 0.0)
        XCTAssertEqual(partialStartAtZero, 0.3, accuracy: 0.0001)

        let fullStartAtEnd = CrossfadeCalculator.manualTailVolume(startVolume: 1.0, progress: 1.0)
        XCTAssertEqual(fullStartAtEnd, 0.0, accuracy: 0.0001)

        let partialStartAtEnd = CrossfadeCalculator.manualTailVolume(startVolume: 0.3, progress: 1.0)
        XCTAssertEqual(partialStartAtEnd, 0.0, accuracy: 0.0001)

        let startVolumes: [Float] = [0.1, 0.3, 0.6, 1.0]
        let progressPoints = [0.0, 0.1, 0.25, 0.5, 0.75, 0.9, 1.0]
        for start in startVolumes {
            for p in progressPoints {
                let v = CrossfadeCalculator.manualTailVolume(startVolume: start, progress: p)
                XCTAssertLessThanOrEqual(v, start + 0.0001, "manualTailVolume(\(start), \(p)) = \(v) must never exceed startVolume \(start)")
            }
        }
    }

    func testCrossfadeHandoverElapsedAndVolumesMatchPreHandover() {
        let progress = 0.3
        let effectiveDuration = 10.0

        let elapsed = CrossfadeCalculator.crossfadeHandoverElapsed(progress: progress, effectiveDuration: effectiveDuration)
        XCTAssertEqual(elapsed, 3.0, accuracy: 0.0001)

        let recomputedProgress = elapsed / effectiveDuration
        let (preHandoverFadeOut, preHandoverFadeIn) = CrossfadeCalculator.equalPowerVolumes(progress: progress)
        let tailVolume = CrossfadeCalculator.manualTailVolume(startVolume: 1.0, progress: recomputedProgress)
        let (_, newActiveVolume) = CrossfadeCalculator.equalPowerVolumes(progress: recomputedProgress)

        XCTAssertEqual(tailVolume, preHandoverFadeOut, accuracy: 0.0001, "尾巴音量要與接手前的舊曲淡出音量相同")
        XCTAssertEqual(newActiveVolume, preHandoverFadeIn, accuracy: 0.0001, "新 active 音量要與接手前的淡入音量相同")

        let clampedNegative = CrossfadeCalculator.crossfadeHandoverElapsed(progress: -0.5, effectiveDuration: effectiveDuration)
        XCTAssertEqual(clampedNegative, 0.0, accuracy: 0.0001)

        let clampedOver = CrossfadeCalculator.crossfadeHandoverElapsed(progress: 1.8, effectiveDuration: effectiveDuration)
        XCTAssertEqual(clampedOver, effectiveDuration, accuracy: 0.0001)
    }

    func testIncomingLouderBecomesTail() {
        XCTAssertTrue(
            CrossfadeCalculator.isIncomingTrackTheTail(activeVolume: 0.4, incomingVolume: 0.9),
            "淡入軌音量較大時，淡入軌應該當尾巴"
        )
        XCTAssertFalse(
            CrossfadeCalculator.isIncomingTrackTheTail(activeVolume: 0.9, incomingVolume: 0.4),
            "淡出軌（active）音量較大或相等時，active 應該當尾巴，不是 incoming"
        )
        XCTAssertFalse(
            CrossfadeCalculator.isIncomingTrackTheTail(activeVolume: 0.5, incomingVolume: 0.5),
            "音量相等時不翻轉，active 當尾巴"
        )
    }

    @MainActor
    func testManualJumpBackDuringTailFadeDoesNotSkipSegmentFromStaleCompletion() throws {
        let settings = AppSettings.shared
        let originalCrossfade = settings.crossfadeDurationSeconds
        let originalAutoPause = settings.isAutoPauseBetweenSegmentsEnabled
        settings.crossfadeDurationSeconds = 3.0
        settings.isAutoPauseBetweenSegmentsEnabled = false
        defer {
            settings.crossfadeDurationSeconds = originalCrossfade
            settings.isAutoPauseBetweenSegmentsEnabled = originalAutoPause
        }

        let musicDir = SQLiteDatabase.shared.musicDirectoryURL
        let fileNameA = "f2_silence_a_\(UUID().uuidString).caf"
        let fileNameB = "f2_silence_b_\(UUID().uuidString).caf"
        let urlA = musicDir.appendingPathComponent(fileNameA)
        let urlB = musicDir.appendingPathComponent(fileNameB)
        try writeSilentAudioFile(to: urlA, seconds: 30.0)
        try writeSilentAudioFile(to: urlB, seconds: 30.0)
        defer {
            try? FileManager.default.removeItem(at: urlA)
            try? FileManager.default.removeItem(at: urlB)
        }

        let classId = UUID()
        let workoutClass = WorkoutClass(
            id: classId,
            title: "F2 尾巴回呼測試",
            segments: [
                WorkoutSegment(
                    id: UUID(), classId: classId, orderIndex: 0, title: "段落一",
                    musicFileName: fileNameA, durationMs: 30_000, baseBpm: 120.0,
                    playbackRate: 1.0, intensityZone: 2, cues: []
                ),
                WorkoutSegment(
                    id: UUID(), classId: classId, orderIndex: 1, title: "段落二",
                    musicFileName: fileNameB, durationMs: 30_000, baseBpm: 120.0,
                    playbackRate: 1.0, intensityZone: 2, cues: []
                )
            ]
        )

        let engine = AudioEngineManager.shared
        engine.loadClass(workoutClass, startSegmentIndex: 0)
        engine.play()
        XCTAssertEqual(engine.currentSegmentIndex, 0)

        engine.nextSegment()
        XCTAssertEqual(engine.currentSegmentIndex, 1)

        engine.previousSegment()
        XCTAssertEqual(engine.currentSegmentIndex, 0)

        RunLoop.main.run(until: Date().addingTimeInterval(1.0))

        XCTAssertEqual(
            engine.currentSegmentIndex, 0,
            "尾巴 deck 被 clearManualTail() 停掉觸發的舊世代 completion 不應該把 currentSegmentIndex 推進到 1"
        )

        engine.pause()
    }

    @MainActor
    func testManualNextDuringAutoCrossfadeConvertsToManualTailWithoutSkippingSegment() throws {
        let settings = AppSettings.shared
        let originalCrossfade = settings.crossfadeDurationSeconds
        let originalAutoPause = settings.isAutoPauseBetweenSegmentsEnabled
        settings.crossfadeDurationSeconds = 3.0
        settings.isAutoPauseBetweenSegmentsEnabled = false
        defer {
            settings.crossfadeDurationSeconds = originalCrossfade
            settings.isAutoPauseBetweenSegmentsEnabled = originalAutoPause
        }

        let musicDir = SQLiteDatabase.shared.musicDirectoryURL
        let fileNameA = "f3_silence_a_\(UUID().uuidString).caf"
        let fileNameB = "f3_silence_b_\(UUID().uuidString).caf"
        let urlA = musicDir.appendingPathComponent(fileNameA)
        let urlB = musicDir.appendingPathComponent(fileNameB)
        try writeSilentAudioFile(to: urlA, seconds: 8.0)
        try writeSilentAudioFile(to: urlB, seconds: 8.0)
        defer {
            try? FileManager.default.removeItem(at: urlA)
            try? FileManager.default.removeItem(at: urlB)
        }

        let classId = UUID()
        let workoutClass = WorkoutClass(
            id: classId,
            title: "F3 自動轉手動尾巴測試",
            segments: [
                WorkoutSegment(
                    id: UUID(), classId: classId, orderIndex: 0, title: "段落一",
                    musicFileName: fileNameA, durationMs: 8_000, baseBpm: 120.0,
                    playbackRate: 1.0, intensityZone: 2, cues: []
                ),
                WorkoutSegment(
                    id: UUID(), classId: classId, orderIndex: 1, title: "段落二",
                    musicFileName: fileNameB, durationMs: 8_000, baseBpm: 120.0,
                    playbackRate: 1.0, intensityZone: 2, cues: []
                )
            ]
        )

        let engine = AudioEngineManager.shared
        engine.loadClass(workoutClass, startSegmentIndex: 0)
        engine.play()
        XCTAssertEqual(engine.currentSegmentIndex, 0)

        var waited = 0.0
        while !engine.isCrossfading && waited < 8.0 {
            RunLoop.main.run(until: Date().addingTimeInterval(0.2))
            waited += 0.2
        }
        XCTAssertTrue(engine.isCrossfading, "應該已進入自動 crossfade 才能測試中途手動換曲")

        engine.nextSegment()

        XCTAssertEqual(engine.currentSegmentIndex, 1, "手動換到正在淡入的段落應該剛好前進一格，不多不少")
        XCTAssertFalse(engine.isCrossfading, "轉成手動尾巴後不應該還在自動 crossfade 狀態")

        RunLoop.main.run(until: Date().addingTimeInterval(0.3))
        XCTAssertEqual(engine.currentSegmentIndex, 1, "轉換後不應該被任何殘留回呼推進或跳回")

        engine.pause()
    }

    @MainActor
    func testAppSettingsCrossfadeDuration() {
        let settings = AppSettings.shared
        let originalValue = settings.crossfadeDurationSeconds

        settings.crossfadeDurationSeconds = 3.0
        XCTAssertEqual(settings.crossfadeDurationSeconds, 3.0)

        settings.crossfadeDurationSeconds = 0.0
        XCTAssertEqual(settings.crossfadeDurationSeconds, 0.0)

        settings.crossfadeDurationSeconds = originalValue
    }

    @MainActor
    func testCrossfadeOptionsSecondsMatchAcrossPlatforms() {
        let options = AppSettings.crossfadeOptionsSeconds
        XCTAssertEqual(options, [0.0, 1.0, 2.0, 3.0, 5.0, 8.0, 10.0, 15.0])
        XCTAssertTrue(options.contains(2.0), "預設值 2 秒必須仍是合法選項之一")
    }

    func testImportProgressFraction() {
        XCTAssertEqual(importProgressFraction(done: 0, total: 0), 0, accuracy: 0.0001)
        XCTAssertEqual(importProgressFraction(done: 3, total: -1), 0, accuracy: 0.0001)
        XCTAssertEqual(importProgressFraction(done: 0, total: 5), 0, accuracy: 0.0001)
        XCTAssertEqual(importProgressFraction(done: 2, total: 5), 0.4, accuracy: 0.0001)
        XCTAssertEqual(importProgressFraction(done: 5, total: 5), 1, accuracy: 0.0001)
        XCTAssertEqual(importProgressFraction(done: 7, total: 5), 1, accuracy: 0.0001)
        XCTAssertEqual(importProgressFraction(done: -2, total: 5), 0, accuracy: 0.0001)
    }

    func testImportProgressDelayMatchesAcrossPlatforms() {
        XCTAssertEqual(importProgressDelayMs, 500)
    }

    @MainActor
    func testAntiAbuseCodesMatchAcrossPlatforms() {
        let codes = LicenseVerificationService.antiAbuseCodes
        XCTAssertEqual(codes, [
            "PROMO_EXPIRED",
            "PROMO_ALREADY_REDEEMED",
            "VIP_SERIAL_ALREADY_CLAIMED",
            "VIP_ALREADY_ACTIVE",
            "PROMO_YEAR_EXPIRED",
            "VIP_SERIAL_ALREADY_USED"
        ])
        XCTAssertTrue(codes.contains("VIP_SERIAL_ALREADY_USED"))
    }

    @MainActor
    func testAppSettingsHapticFeedbackEnabled() {
        let settings = AppSettings.shared
        let originalValue = settings.isHapticFeedbackEnabled

        settings.isHapticFeedbackEnabled = false
        XCTAssertFalse(settings.isHapticFeedbackEnabled)

        settings.isHapticFeedbackEnabled = true
        XCTAssertTrue(settings.isHapticFeedbackEnabled)

        settings.isHapticFeedbackEnabled = originalValue
    }

    func testDeviceTransferResultModel() {
        let failureRes = DeviceTransferResult(
            success: false,
            message: "換機次數受限",
            remainingCooldownDays: 14
        )
        XCTAssertFalse(failureRes.success)
        XCTAssertEqual(failureRes.remainingCooldownDays, 14)
        XCTAssertNil(failureRes.planType)

        let successRes = DeviceTransferResult(
            success: true,
            message: "設備轉移成功",
            planType: "專業年繳版 (VIP)",
            remainingDays: 365
        )
        XCTAssertTrue(successRes.success)
        XCTAssertNil(successRes.remainingCooldownDays)
        XCTAssertEqual(successRes.planType, "專業年繳版 (VIP)")
        XCTAssertEqual(successRes.remainingDays, 365)
    }

    func testDeviceTransferCooldownDaysCalculation() {
        let oneDay: TimeInterval = 86400
        let lastTransfer = Date(timeIntervalSince1970: 1775000000)

        let tenDaysLater = lastTransfer.addingTimeInterval(10 * oneDay)
        let elapsed1 = tenDaysLater.timeIntervalSince(lastTransfer) / oneDay
        let remaining1 = max(0, Int(ceil(30.0 - elapsed1)))
        XCTAssertEqual(remaining1, 20)

        let almostEnd = lastTransfer.addingTimeInterval(29.5 * oneDay)
        let elapsed2 = almostEnd.timeIntervalSince(lastTransfer) / oneDay
        let remaining2 = max(0, Int(ceil(30.0 - elapsed2)))
        XCTAssertEqual(remaining2, 1)

        let expiredCooldown = lastTransfer.addingTimeInterval(30.1 * oneDay)
        let elapsed3 = expiredCooldown.timeIntervalSince(lastTransfer) / oneDay
        let remaining3 = max(0, Int(ceil(30.0 - elapsed3)))
        XCTAssertEqual(remaining3, 0)
    }

    func testDeviceTransferUnlocksLocalVip() {
        let manager = VersionLifecycleManager(explicitFirstLaunchDate: Date(timeIntervalSince1970: 1700000000))
        let testDefaults = UserDefaults(suiteName: "TransferTestDefaults_\(UUID().uuidString)")!

        let future = Date(timeIntervalSince1970: 1800000000)
        XCTAssertTrue(manager.isExpired(currentTime: future, defaults: testDefaults))

        let expiresAt = future.addingTimeInterval(365 * 86400.0)
        manager.activateVipFromServer(expiresAt: expiresAt, defaults: testDefaults)
        XCTAssertFalse(manager.isExpired(currentTime: future, defaults: testDefaults))
        XCTAssertTrue(manager.evaluateVipStatus(currentTime: future, defaults: testDefaults))
        XCTAssertEqual(manager.vipPlanName, "專業年繳版 (VIP)")
    }

    func testActivateVipFromServerWithPromoLabelsCorrectly() {
        let manager = VersionLifecycleManager(explicitFirstLaunchDate: Date())
        let testDefaults = UserDefaults(suiteName: "PromoTestDefaults_\(UUID().uuidString)")!
        let expiresAt = Date().addingTimeInterval(30 * 86400.0)

        manager.activateVipFromServer(expiresAt: expiresAt, isPromo: true, code: "26FR-NR", defaults: testDefaults)
        XCTAssertTrue(manager.evaluateVipStatus(defaults: testDefaults))
        XCTAssertEqual(manager.vipPlanName, "推廣課程專屬版 (\(VersionLifecycleManager.promoTotalTrialDays)天免費)")
    }

    func testSegmentReorderAndDeleteReindexesOrderIndex() {
        let classId = UUID()
        func seg(_ title: String, _ order: Int) -> WorkoutSegment {
            WorkoutSegment(id: UUID(), classId: classId, orderIndex: order, title: title)
        }
        let original = [seg("A", 0), seg("B", 1), seg("C", 2), seg("D", 3)]

        let movedOnce = segmentsAfterMove(original, index: 0, offset: 1)
        XCTAssertEqual(movedOnce.map { $0.title }, ["B", "A", "C", "D"])
        XCTAssertEqual(movedOnce.map { $0.orderIndex }, [0, 1, 2, 3])

        let movedToEnd = segmentsAfterMove(original, index: 0, offset: 3)
        XCTAssertEqual(movedToEnd.map { $0.title }, ["B", "C", "D", "A"])
        XCTAssertEqual(movedToEnd.map { $0.orderIndex }, [0, 1, 2, 3])

        let afterRemoval = segmentsAfterRemoval(original, index: 1)
        XCTAssertEqual(afterRemoval.map { $0.title }, ["A", "C", "D"])
        XCTAssertEqual(afterRemoval.map { $0.orderIndex }, [0, 1, 2])

        let outOfRangeMove = segmentsAfterMove(original, index: 0, offset: -1)
        XCTAssertEqual(outOfRangeMove, original)

        let outOfRangeRemoval = segmentsAfterRemoval(original, index: 99)
        XCTAssertEqual(outOfRangeRemoval, original)
    }

    func testSelectedSegmentIndexTracksMoveAndRemoval() {
        XCTAssertEqual(selectedIndexAfterMove(2, movedFromIndex: 2, movedToIndex: 1), 1)
        XCTAssertEqual(selectedIndexAfterMove(1, movedFromIndex: 2, movedToIndex: 1), 2)
        XCTAssertEqual(selectedIndexAfterMove(3, movedFromIndex: 0, movedToIndex: 1), 3)

        XCTAssertEqual(selectedIndexAfterRemoval(2, removedIndex: 0, newSize: 3), 1)
        XCTAssertEqual(selectedIndexAfterRemoval(0, removedIndex: 2, newSize: 3), 0)
        XCTAssertEqual(selectedIndexAfterRemoval(0, removedIndex: 0, newSize: 0), 0)
        XCTAssertEqual(selectedIndexAfterRemoval(3, removedIndex: 3, newSize: 3), 2)
    }

    func testPlaylistSearchIndicesReturnsOriginalIndices() {
        let titles = ["I Swear--All-4-One", "Like a virgin-Madonna", "飛輪暖身", "La Bamba", "I Swear--All-4-One"]
        XCTAssertEqual(playlistSearchIndices(titles: titles, query: ""), [0, 1, 2, 3, 4])
        XCTAssertEqual(playlistSearchIndices(titles: titles, query: "   "), [0, 1, 2, 3, 4])
        XCTAssertEqual(playlistSearchIndices(titles: titles, query: "MADONNA"), [1])
        XCTAssertEqual(playlistSearchIndices(titles: titles, query: "暖身"), [2])
        XCTAssertEqual(playlistSearchIndices(titles: titles, query: "  bamba "), [3])
        XCTAssertEqual(playlistSearchIndices(titles: titles, query: "Queen"), [])
        XCTAssertEqual(playlistSearchIndices(titles: titles, query: "swear"), [0, 4])
    }

    func testPlaylistAutoScrollTargetKeepsPreviousSongAboveCurrent() {
        XCTAssertEqual(playlistAutoScrollTarget(currentIndex: 0, isSearchOpen: false), 0)
        XCTAssertEqual(playlistAutoScrollTarget(currentIndex: 1, isSearchOpen: false), 0)
        XCTAssertEqual(playlistAutoScrollTarget(currentIndex: 42, isSearchOpen: false), 41)
        XCTAssertNil(playlistAutoScrollTarget(currentIndex: 42, isSearchOpen: true))
    }

    func testHudScaleClampsAroundSixHundredFortyBase() {
        XCTAssertEqual(hudScale(availableHeight: 640, availableWidth: 2000), 1.0, accuracy: 0.0001)
        XCTAssertEqual(hudScale(availableHeight: 710.4, availableWidth: 2000), 1.11, accuracy: 0.0001)
        XCTAssertEqual(hudScale(availableHeight: 330, availableWidth: 2000), 0.7, accuracy: 0.0001)
        XCTAssertEqual(hudScale(availableHeight: 2000, availableWidth: 3000), 1.6, accuracy: 0.0001)
        XCTAssertEqual(hudScale(availableHeight: 768, availableWidth: 2000), 1.2, accuracy: 0.0001)
        XCTAssertEqual(hudScale(availableHeight: 760, availableWidth: 1180), 1180.0 / 1220.0, accuracy: 0.0001)
        XCTAssertEqual(hudScale(availableHeight: 2000, availableWidth: 500), 0.7, accuracy: 0.0001)
        XCTAssertEqual(hudScale(availableHeight: 800, availableWidth: 1220), 1.0, accuracy: 0.0001)
    }

    func testRateStepForSwipeHorizontalPastThreshold() {
        XCTAssertEqual(rateStepForSwipe(dx: 80, dy: 0, threshold: 60), 1)
        XCTAssertEqual(rateStepForSwipe(dx: -80, dy: 0, threshold: 60), -1)
        XCTAssertEqual(rateStepForSwipe(dx: 500, dy: 0, threshold: 60), 1)
    }

    func testRateStepForSwipeBelowThresholdIsIgnored() {
        XCTAssertEqual(rateStepForSwipe(dx: 40, dy: 0, threshold: 60), 0)
        XCTAssertEqual(rateStepForSwipe(dx: -59, dy: 0, threshold: 60), 0)
        XCTAssertEqual(rateStepForSwipe(dx: 60, dy: 0, threshold: 60), 0)
    }

    func testRateStepForSwipeVerticalDominantIsIgnored() {
        XCTAssertEqual(rateStepForSwipe(dx: 70, dy: 90, threshold: 60), 0)
        XCTAssertEqual(rateStepForSwipe(dx: -70, dy: 100, threshold: 60), 0)
        XCTAssertEqual(rateStepForSwipe(dx: 90, dy: 70, threshold: 60), 1)
    }

    func testSegmentStepForSwipeVerticalPastThreshold() {
        XCTAssertEqual(segmentStepForSwipe(dx: 0, dy: 100, threshold: 80), 1)
        XCTAssertEqual(segmentStepForSwipe(dx: 0, dy: -100, threshold: 80), -1)
        XCTAssertEqual(segmentStepForSwipe(dx: 0, dy: -60, threshold: 80), 0)
        XCTAssertEqual(segmentStepForSwipe(dx: 0, dy: -80, threshold: 80), 0)
        XCTAssertEqual(segmentStepForSwipe(dx: 200, dy: -100, threshold: 80), 0)
    }

    func testRateAndSegmentSwipesAreMutuallyExclusive() {
        let swipes: [(CGFloat, CGFloat)] = [
            (200, 0), (-200, 0),
            (0, 200), (0, -200),
            (100, 120), (-100, 120),
            (100, -160), (160, -100)
        ]
        for (dx, dy) in swipes {
            let rate = rateStepForSwipe(dx: dx, dy: dy, threshold: 60)
            let segment = segmentStepForSwipe(dx: dx, dy: dy, threshold: 80)
            XCTAssertFalse(rate != 0 && segment != 0, "同一次滑動 (\(dx), \(dy)) 同時觸發了變速與換曲")
        }
        XCTAssertEqual(rateStepForSwipe(dx: 100, dy: 120, threshold: 60), 0)
        XCTAssertEqual(segmentStepForSwipe(dx: 100, dy: 120, threshold: 80), 0)
    }

    func testPaywallPricingMatchesSpecAndYearlySavingsArithmetic() {
        XCTAssertEqual(PaywallPricing.monthlyPriceTWD, 390)
        XCTAssertEqual(PaywallPricing.quarterlyPriceTWD, 890)
        XCTAssertEqual(PaywallPricing.yearlyPriceTWD, 2390)
        XCTAssertEqual(PaywallPricing.yearlySavingsTWD, 2290)
        XCTAssertEqual(
            PaywallPricing.monthlyPriceTWD * 12 - PaywallPricing.yearlyPriceTWD,
            PaywallPricing.yearlySavingsTWD
        )
        XCTAssertEqual(PaywallPricing.formatTwd(PaywallPricing.yearlyPriceTWD), "NT$2,390")
        XCTAssertEqual(PaywallPricing.formatTwd(PaywallPricing.monthlyPriceTWD), "NT$390")
        XCTAssertTrue(PaywallPricing.yearlyBadgeText.contains("NT$2,290"))
    }

    func testRider3DFlagMatchesBundleIdentifier() {
        XCTAssertEqual(AppVariant.isRider3D, Bundle.main.bundleIdentifier == "app.fitnessrider.rider3d")
    }

    func testRenamedSegmentTitle() {
        XCTAssertEqual(renamedSegmentTitle("舊名稱", "  新名稱  "), "新名稱")
        XCTAssertEqual(renamedSegmentTitle("舊名稱", "   "), "舊名稱")
        XCTAssertEqual(renamedSegmentTitle("舊名稱", ""), "舊名稱")
        XCTAssertEqual(renamedSegmentTitle("舊名稱", "Song"), "Song")
    }

    func testQuickTrackInfoSelectionRules() {
        var info = quickTrackInfo(cachedDurationMs: 200_000, cachedBpm: 120.0, cacheIsCurrent: true, headerDurationMs: 199_000, tagBpm: 100.0)
        XCTAssertEqual(info.durationMs, 200_000)
        XCTAssertEqual(info.bpm, 120.0)

        info = quickTrackInfo(cachedDurationMs: 200_000, cachedBpm: 120.0, cacheIsCurrent: false, headerDurationMs: 199_000, tagBpm: 100.0)
        XCTAssertEqual(info.durationMs, 200_000)
        XCTAssertEqual(info.bpm, 100.0)

        info = quickTrackInfo(cachedDurationMs: 200_000, cachedBpm: 120.0, cacheIsCurrent: false, headerDurationMs: 199_000, tagBpm: nil)
        XCTAssertEqual(info.durationMs, 200_000)
        XCTAssertEqual(info.bpm, 128.0)

        info = quickTrackInfo(cachedDurationMs: nil, cachedBpm: nil, cacheIsCurrent: false, headerDurationMs: 199_000, tagBpm: nil)
        XCTAssertEqual(info.durationMs, 199_000)
        XCTAssertEqual(info.bpm, 128.0)

        info = quickTrackInfo(cachedDurationMs: nil, cachedBpm: nil, cacheIsCurrent: false, headerDurationMs: nil, tagBpm: nil)
        XCTAssertEqual(info.durationMs, 300_000)
        XCTAssertEqual(info.bpm, 128.0)

        info = quickTrackInfo(cachedDurationMs: nil, cachedBpm: nil, cacheIsCurrent: false, headerDurationMs: 0, tagBpm: nil)
        XCTAssertEqual(info.durationMs, 300_000)

        info = quickTrackInfo(cachedDurationMs: nil, cachedBpm: nil, cacheIsCurrent: false, headerDurationMs: -5, tagBpm: nil)
        XCTAssertEqual(info.durationMs, 300_000)
    }

    func testShouldAutoStartOnHudEntry() {
        XCTAssertTrue(shouldAutoStartOnHudEntry(isStreamingSegment: false, followEnabled: true, isOtherAudioPlaying: false))
        XCTAssertTrue(shouldAutoStartOnHudEntry(isStreamingSegment: false, followEnabled: false, isOtherAudioPlaying: false))
        XCTAssertTrue(shouldAutoStartOnHudEntry(isStreamingSegment: true, followEnabled: false, isOtherAudioPlaying: false))
        XCTAssertFalse(shouldAutoStartOnHudEntry(isStreamingSegment: true, followEnabled: true, isOtherAudioPlaying: false))
        XCTAssertTrue(shouldAutoStartOnHudEntry(isStreamingSegment: true, followEnabled: true, isOtherAudioPlaying: true))
    }

    func testStreamingFollowDebounceConstant() {
        XCTAssertEqual(streamingFollowDebounceMs, 800)
    }

    func testStreamingFollowInitialSignalDoesNotAct() {
        let on = streamingFollowStep(state: nil, signal: true, nowMs: 1_000)
        XCTAssertEqual(on.state, StreamingFollowState(signal: true, pendingSinceMs: nil))
        XCTAssertEqual(on.action, .none)
        let off = streamingFollowStep(state: nil, signal: false, nowMs: 1_000)
        XCTAssertEqual(off.state, StreamingFollowState(signal: false, pendingSinceMs: nil))
        XCTAssertEqual(off.action, .none)
    }

    func testStreamingFollowChangeShorterThanDebounceDoesNotAct() {
        let first = streamingFollowStep(state: StreamingFollowState(signal: false, pendingSinceMs: nil), signal: true, nowMs: 1_000)
        XCTAssertEqual(first.action, .none)
        let second = streamingFollowStep(state: first.state, signal: true, nowMs: 1_799)
        XCTAssertEqual(second.action, .none)
        XCTAssertEqual(second.state.signal, false)
    }

    func testStreamingFollowPlaysWhenSignalTurnsOnForDebounce() {
        let pending = streamingFollowStep(state: StreamingFollowState(signal: false, pendingSinceMs: nil), signal: true, nowMs: 1_000)
        let settled = streamingFollowStep(state: pending.state, signal: true, nowMs: 1_800)
        XCTAssertEqual(settled.action, .play)
        XCTAssertEqual(settled.state, StreamingFollowState(signal: true, pendingSinceMs: nil))
    }

    func testStreamingFollowPausesWhenSignalTurnsOffForDebounce() {
        let pending = streamingFollowStep(state: StreamingFollowState(signal: true, pendingSinceMs: nil), signal: false, nowMs: 5_000)
        let settled = streamingFollowStep(state: pending.state, signal: false, nowMs: 5_800)
        XCTAssertEqual(settled.action, .pause)
        XCTAssertEqual(settled.state, StreamingFollowState(signal: false, pendingSinceMs: nil))
    }

    func testStreamingFollowJitterThatReturnsDoesNotAct() {
        let pending = streamingFollowStep(state: StreamingFollowState(signal: false, pendingSinceMs: nil), signal: true, nowMs: 1_000)
        let returned = streamingFollowStep(state: pending.state, signal: false, nowMs: 1_300)
        XCTAssertEqual(returned.action, .none)
        XCTAssertEqual(returned.state, StreamingFollowState(signal: false, pendingSinceMs: nil))
        let again = streamingFollowStep(state: returned.state, signal: true, nowMs: 1_400)
        XCTAssertEqual(again.action, .none)
        let late = streamingFollowStep(state: again.state, signal: true, nowMs: 1_900)
        XCTAssertEqual(late.action, .none)
    }

    func testStreamingFollowActsOnlyOncePerChange() {
        let settled = streamingFollowStep(state: StreamingFollowState(signal: true, pendingSinceMs: 1_000), signal: true, nowMs: 1_800)
        let repeated = streamingFollowStep(state: settled.state, signal: true, nowMs: 2_000)
        XCTAssertEqual(repeated.action, .none)
    }

    func testNormalizedRider3DBaseUrl() {
        XCTAssertEqual(normalizedRider3DBaseUrl("192.168.0.115"), "http://192.168.0.115:8000")
        XCTAssertEqual(normalizedRider3DBaseUrl("  192.168.0.115:8000  "), "http://192.168.0.115:8000")
        XCTAssertEqual(normalizedRider3DBaseUrl("http://192.168.0.115:9000"), "http://192.168.0.115:9000")
        XCTAssertEqual(normalizedRider3DBaseUrl("HTTP://UGYM-HOST.LOCAL"), "http://ugym-host.local:8000")
        XCTAssertNil(normalizedRider3DBaseUrl(""))
        XCTAssertNil(normalizedRider3DBaseUrl("   "))
        XCTAssertNil(normalizedRider3DBaseUrl("https://192.168.0.115:8000"))
        XCTAssertNil(normalizedRider3DBaseUrl("192.168.0.115:0"))
        XCTAssertNil(normalizedRider3DBaseUrl("192.168.0.115:70000"))
        XCTAssertNil(normalizedRider3DBaseUrl("192.168.0.115:abc"))
        XCTAssertNil(normalizedRider3DBaseUrl("192.168.0.115/api"))
        XCTAssertNil(normalizedRider3DBaseUrl("192.168.0.115:8000:1"))
        XCTAssertNil(normalizedRider3DBaseUrl(".192.168.0.115"))
    }

    func testIsRider3DActive() {
        XCTAssertTrue(isRider3DActive(isRider3DApp: true, isEnabled: true, hostInput: "192.168.0.115"))
        XCTAssertFalse(isRider3DActive(isRider3DApp: false, isEnabled: true, hostInput: "192.168.0.115"))
        XCTAssertFalse(isRider3DActive(isRider3DApp: true, isEnabled: false, hostInput: "192.168.0.115"))
        XCTAssertFalse(isRider3DActive(isRider3DApp: true, isEnabled: true, hostInput: ""))
    }

    func testRider3DStartAction() {
        XCTAssertEqual(rider3DStartAction(isRider3DApp: false, isEnabled: true, hostInput: ""), .plainStart)
        XCTAssertEqual(rider3DStartAction(isRider3DApp: true, isEnabled: false, hostInput: ""), .plainStart)
        XCTAssertEqual(rider3DStartAction(isRider3DApp: true, isEnabled: true, hostInput: ""), .needsHost)
        XCTAssertEqual(rider3DStartAction(isRider3DApp: true, isEnabled: true, hostInput: "not a host"), .needsHost)
        XCTAssertEqual(rider3DStartAction(isRider3DApp: true, isEnabled: true, hostInput: "192.168.0.115:8000"), .pickScene)
    }

    func testIsRider3DHostStuck() {
        XCTAssertTrue(isRider3DHostStuck("waitUnity"))
        XCTAssertTrue(isRider3DHostStuck("prepare"))
        XCTAssertTrue(isRider3DHostStuck("start"))
        XCTAssertFalse(isRider3DHostStuck(""))
        XCTAssertFalse(isRider3DHostStuck("result"))
        XCTAssertFalse(isRider3DHostStuck("unknown"))
    }

    func testIsRider3DSceneReady() {
        XCTAssertFalse(isRider3DSceneReady(""))
        XCTAssertFalse(isRider3DSceneReady("waitUnity"))
        XCTAssertTrue(isRider3DSceneReady("prepare"))
        XCTAssertTrue(isRider3DSceneReady("start"))
        XCTAssertFalse(isRider3DSceneReady("result"))
    }

    func testRider3DEndClassSucceeded() {
        XCTAssertFalse(rider3DEndClassSucceeded(exitAcked: false, statusAfter: nil))
        XCTAssertFalse(rider3DEndClassSucceeded(exitAcked: false, statusAfter: ""))
        XCTAssertFalse(rider3DEndClassSucceeded(exitAcked: true, statusAfter: "start"))
        XCTAssertFalse(rider3DEndClassSucceeded(exitAcked: true, statusAfter: "prepare"))
        XCTAssertFalse(rider3DEndClassSucceeded(exitAcked: true, statusAfter: "waitUnity"))
        XCTAssertTrue(rider3DEndClassSucceeded(exitAcked: true, statusAfter: ""))
        XCTAssertTrue(rider3DEndClassSucceeded(exitAcked: true, statusAfter: "result"))
        XCTAssertTrue(rider3DEndClassSucceeded(exitAcked: true, statusAfter: nil))
    }

    func testRider3DStageUrlAndParseResponse() {
        XCTAssertEqual(
            rider3DStageUrl("192.168.0.115"),
            "http://192.168.0.115:8000/api/v1/fitnessrider3d/GetUGymBikeStage"
        )
        XCTAssertNil(rider3DStageUrl(""))

        let idleJson = #"{"ErrVer":1,"ErrPairs":[{"ErrCode":0,"ErrMsg":null}],"Obj":{"stage":"launcher","status":"","extra":null}}"#
        let idleResult = parseRider3DStageResponse(idleJson)
        XCTAssertTrue(idleResult.isSuccess)
        XCTAssertEqual(idleResult.data, Rider3DStage(stage: "launcher", status: ""))

        let prepareJson = #"{"ErrVer":1,"ErrPairs":[{"ErrCode":0,"ErrMsg":null}],"Obj":{"stage":"launcher","status":"prepare","extra":null}}"#
        let prepareResult = parseRider3DStageResponse(prepareJson)
        XCTAssertTrue(prepareResult.isSuccess)
        XCTAssertEqual(prepareResult.data, Rider3DStage(stage: "launcher", status: "prepare"))

        let errJson = #"{"ErrVer":1,"ErrPairs":[{"ErrCode":20,"ErrMsg":"General_ProcessFail"}],"Obj":null}"#
        let errResult = parseRider3DStageResponse(errJson)
        XCTAssertFalse(errResult.isSuccess)
        XCTAssertTrue(errResult.errorMessage?.contains("20") == true)

        let badJson = parseRider3DStageResponse("not json")
        XCTAssertFalse(badJson.isSuccess)
    }

    func testRider3DStageDisplayText() {
        XCTAssertEqual(rider3DStageDisplayText(stage: "launcher", status: ""), "已連線（主機待命）")
        XCTAssertEqual(rider3DStageDisplayText(stage: "launcher", status: "waitUnity"), "已連線（正在啟動 3D 場景）")
        XCTAssertEqual(rider3DStageDisplayText(stage: "launcher", status: "prepare"), "已連線（3D 場景準備完成）")
        XCTAssertEqual(rider3DStageDisplayText(stage: "launcher", status: "start"), "已連線（3D 訓練進行中）")
        XCTAssertEqual(rider3DStageDisplayText(stage: "launcher", status: "result"), "已連線（顯示訓練結果）")
    }

    func testRider3DPostureAndIntensityMapping() {
        XCTAssertEqual(rider3DPostureCode(.seatedFlat), "0")
        XCTAssertEqual(rider3DPostureCode(.seatedClimb), "1")
        XCTAssertEqual(rider3DPostureCode(.standingFlat), "2")
        XCTAssertEqual(rider3DPostureCode(.standingClimb), "3")
        XCTAssertEqual(rider3DPostureCode(.recovery), "0")
        XCTAssertEqual(rider3DPostureCode(.sprint), "0")
        XCTAssertEqual(rider3DPostureCode(.jumps), "2")

        XCTAssertEqual(rider3DIntensityPercent(1), "55")
        XCTAssertEqual(rider3DIntensityPercent(2), "65")
        XCTAssertEqual(rider3DIntensityPercent(3), "75")
        XCTAssertEqual(rider3DIntensityPercent(4), "85")
        XCTAssertEqual(rider3DIntensityPercent(5), "90")
        XCTAssertEqual(rider3DIntensityPercent(99), "65")

        XCTAssertEqual(rider3DTargetRpmString(85), "85")
        XCTAssertEqual(rider3DTargetRpmString(0), "1")
        XCTAssertEqual(rider3DTargetRpmString(300), "250")
    }

    func testSelectInitialRider3DSceneIdAndParseScenes() {
        let scenesJson = #"{"ErrVer":1,"ErrPairs":[{"ErrCode":0,"ErrMsg":null}],"Obj":{"sceneInfos":[{"Id":"1","Name":"山林公路","Description":"森林"},{"Id":"2","Name":"海濱大道","Description":"海岸"}]}}"#
        let parsed = parseRider3DScenesResponse(scenesJson)
        XCTAssertTrue(parsed.isSuccess)
        let scenes = parsed.data ?? []
        XCTAssertEqual(scenes.count, 2)
        XCTAssertEqual(scenes.first, Rider3DScene(id: "1", name: "山林公路", description: "森林"))
        XCTAssertEqual(selectInitialRider3DSceneId(scenes: scenes, lastSceneId: "2"), "2")
        XCTAssertEqual(selectInitialRider3DSceneId(scenes: scenes, lastSceneId: "99"), "1")
        XCTAssertEqual(selectInitialRider3DSceneId(scenes: [], lastSceneId: ""), "1")
    }

    func testBuildRider3DEnterTrainingAndUpdateWorkoutJson() throws {
        let enterJsonStr = buildRider3DEnterTrainingJson(classId: "c1", classTitle: "極限燃脂", classDurationMs: 300_000, sceneId: "")
        let enterObj = try JSONSerialization.jsonObject(with: Data(enterJsonStr.utf8)) as? [String: Any]
        XCTAssertEqual(enterObj?["classId"] as? String, "c1")
        XCTAssertEqual(enterObj?["classTitle"] as? String, "極限燃脂")
        XCTAssertEqual(enterObj?["classDuration"] as? String, "300000")
        XCTAssertEqual(enterObj?["sceneId"] as? String, "1")

        let enterUrl = rider3DEnterTrainingUrl(hostInput: "192.168.0.115", classId: "c1", classTitle: "Test", classDurationMs: 60_000, sceneId: "2")
        XCTAssertTrue(enterUrl?.hasPrefix("http://192.168.0.115:8000/api/v1/fitnessrider3d/EnterTraining?json=") == true)

        let startJsonStr = buildRider3DUpdateWorkoutJson(command: "start", trap: false, groupRide: true)
        let startObj = try JSONSerialization.jsonObject(with: Data(startJsonStr.utf8)) as? [String: Any]
        XCTAssertEqual(startObj?["command"] as? String, "start")
        XCTAssertEqual(startObj?["trap"] as? Bool, false)
        XCTAssertEqual(startObj?["groupRide"] as? Bool, true)

        let updateJsonStr = buildRider3DUpdateWorkoutJson(
            command: "update",
            targetRpm: 110,
            intensityZone: 4,
            posture: .sprint
        )
        let updateObj = try JSONSerialization.jsonObject(with: Data(updateJsonStr.utf8)) as? [String: Any]
        XCTAssertEqual(updateObj?["command"] as? String, "update")
        XCTAssertEqual(updateObj?["rpm"] as? String, "110")
        XCTAssertEqual(updateObj?["intensity"] as? String, "85")
        XCTAssertEqual(updateObj?["posture"] as? String, "0")
    }

    func testRider3DViewCommandJsonAndGate() throws {
        let onStr = buildRider3DUpdateWorkoutJson(command: "rpmview", rpmView: true)
        XCTAssertTrue(onStr.contains("\"rpmView\":true"))
        let onObj = try JSONSerialization.jsonObject(with: Data(onStr.utf8)) as? [String: Any]
        XCTAssertEqual(onObj?["command"] as? String, "rpmview")
        XCTAssertEqual(onObj?["rpmView"] as? Bool, true)
        let offStr = buildRider3DUpdateWorkoutJson(command: "RpmView", rpmView: false)
        XCTAssertTrue(offStr.contains("\"rpmView\":false"))
        let lineupObj = try JSONSerialization.jsonObject(with: Data(buildRider3DUpdateWorkoutJson(command: "lineup").utf8)) as? [String: Any]
        XCTAssertEqual(lineupObj?["command"] as? String, "lineup")
        XCTAssertEqual(lineupObj?.count, 1)

        XCTAssertTrue(canSendRider3DViewCommand(isActiveInHud: true, hasStartedOnHost: true, hasStoppedOnHost: false))
        XCTAssertFalse(canSendRider3DViewCommand(isActiveInHud: false, hasStartedOnHost: true, hasStoppedOnHost: false))
        XCTAssertFalse(canSendRider3DViewCommand(isActiveInHud: true, hasStartedOnHost: false, hasStoppedOnHost: false))
        XCTAssertFalse(canSendRider3DViewCommand(isActiveInHud: true, hasStartedOnHost: true, hasStoppedOnHost: true))
    }

    func testRider3DFocusCommandJson() throws {
        let rankObj = try JSONSerialization.jsonObject(with: Data(buildRider3DUpdateWorkoutJson(command: "focusRank", focusRank: 2).utf8)) as? [String: Any]
        XCTAssertEqual(rankObj?["command"] as? String, "focusrank")
        XCTAssertEqual(rankObj?["focusRank"] as? String, "2")
        XCTAssertEqual(rankObj?.count, 2)
        let userObj = try JSONSerialization.jsonObject(with: Data(buildRider3DUpdateWorkoutJson(command: "focusUser", focusUserId: "0912345678").utf8)) as? [String: Any]
        XCTAssertEqual(userObj?["command"] as? String, "focususer")
        XCTAssertEqual(userObj?["focusUserId"] as? String, "0912345678")
        XCTAssertEqual(userObj?.count, 2)
        XCTAssertEqual(
            rider3DUserTrainingInfosUrl("192.168.0.115"),
            "http://192.168.0.115:8000/api/v1/fitnessrider3d/GetUserTrainingInfos"
        )
        XCTAssertNil(rider3DUserTrainingInfosUrl(""))
    }

    func testParseRider3DUserTrainingInfos() {
        let body = #"{"ErrVer":1,"ErrPairs":[{"ErrCode":0,"ErrMsg":null}],"Obj":{"userTrainingInfos":[{"name":"小明","phone":"0911","imageUrl":"","status":"2","type":"x","rpm":80,"hr":120,"calorie":1.5,"sideForces":[],"rank":1,"deviceNo":"1"},{"name":"","phone":"0922","status":"2","rank":2,"deviceNo":3},{"phone":null}],"currentSeconds":159}}"#
        let result = parseRider3DUserTrainingInfos(body)
        XCTAssertTrue(result.isSuccess)
        XCTAssertEqual(result.data, [
            Rider3DRider(name: "小明", phone: "0911", deviceNo: "1"),
            Rider3DRider(name: "", phone: "0922", deviceNo: "3"),
            Rider3DRider(name: "", phone: "", deviceNo: "")
        ])

        let empty = parseRider3DUserTrainingInfos(#"{"ErrVer":1,"ErrPairs":[{"ErrCode":0,"ErrMsg":null}],"Obj":{"userTrainingInfos":[],"currentSeconds":0}}"#)
        XCTAssertTrue(empty.isSuccess)
        XCTAssertEqual(empty.data, [])

        let noList = parseRider3DUserTrainingInfos(#"{"ErrVer":1,"ErrPairs":[{"ErrCode":0,"ErrMsg":null}],"Obj":{}}"#)
        XCTAssertEqual(noList.data, [])

        let failed = parseRider3DUserTrainingInfos(#"{"ErrVer":1,"ErrPairs":[{"ErrCode":20,"ErrMsg":"x"}],"Obj":null}"#)
        XCTAssertFalse(failed.isSuccess)
        XCTAssertEqual(failed.errorCode, 20)

        XCTAssertFalse(parseRider3DUserTrainingInfos("not json").isSuccess)
    }

    func testRider3DFocusHelpers() {
        XCTAssertEqual(rider3DFocusRankOptions(userCount: 0), [])
        XCTAssertEqual(rider3DFocusRankOptions(userCount: -1), [])
        XCTAssertEqual(rider3DFocusRankOptions(userCount: 3), [1, 2, 3])

        XCTAssertEqual(clampedRider3DFocusRank(0, userCount: 5), 1)
        XCTAssertEqual(clampedRider3DFocusRank(-3, userCount: 5), 1)
        XCTAssertEqual(clampedRider3DFocusRank(4, userCount: 5), 4)
        XCTAssertEqual(clampedRider3DFocusRank(9, userCount: 5), 5)
        XCTAssertEqual(clampedRider3DFocusRank(4, userCount: 0), 1)

        func rider(_ deviceNo: String) -> Rider3DRider {
            Rider3DRider(name: "", phone: "p\(deviceNo)", deviceNo: deviceNo)
        }
        let sorted = rider3DRidersSortedByDeviceNo([rider(""), rider("10"), rider("B"), rider("2"), rider(" 1 "), rider("A"), rider("2")])
        XCTAssertEqual(sorted.map { $0.deviceNo }, [" 1 ", "2", "2", "10", "A", "B", ""])
        XCTAssertEqual(rider3DRidersSortedByDeviceNo([]), [])

        XCTAssertEqual(rider3DFocusErrorMessage(errorCode: 0x09005), "名次超過目前騎乘人數")
        XCTAssertEqual(rider3DFocusErrorMessage(errorCode: 36869), "名次超過目前騎乘人數")
        XCTAssertEqual(rider3DFocusErrorMessage(errorCode: 0x02000), "找不到這位學員")
        XCTAssertEqual(rider3DFocusErrorMessage(errorCode: 8192), "找不到這位學員")
        XCTAssertEqual(rider3DFocusErrorMessage(errorCode: 20), "3D 連線異常")
        XCTAssertEqual(rider3DFocusErrorMessage(errorCode: nil), "3D 連線異常")

        let rankErr = parseRider3DAckResponse(#"{"ErrVer":1,"ErrPairs":[{"ErrCode":36869,"ErrMsg":null}],"Obj":null}"#)
        XCTAssertFalse(rankErr.isSuccess)
        XCTAssertEqual(rankErr.errorCode, 36869)
        XCTAssertEqual(rider3DFocusErrorMessage(errorCode: rankErr.errorCode), "名次超過目前騎乘人數")
        XCTAssertNil(parseRider3DAckResponse(#"{"ErrVer":1,"ErrPairs":[{"ErrCode":0,"ErrMsg":null}],"Obj":null}"#).errorCode)
    }

    func testRider3DStepCommandsAndExitCommand() {
        let cue1 = Rider3DCueSnapshot(segmentIndex: 0, cueId: "cue1", targetRpm: 85, intensityZone: 2, posture: .seatedFlat)
        let cue2 = Rider3DCueSnapshot(segmentIndex: 0, cueId: "cue2", targetRpm: 65, intensityZone: 4, posture: .standingClimb)

        let waitStep = rider3DStepCommands(
            state: Rider3DSyncState(),
            hostStatus: "waitUnity",
            isPlaying: true,
            totalSegments: 2,
            currentSegmentIndex: 0,
            currentOffsetSeconds: 1.0,
            currentDurationSeconds: 180.0,
            snapshot: cue1
        )
        XCTAssertTrue(waitStep.commands.isEmpty)
        XCTAssertFalse(waitStep.state.hasStartedOnHost)

        let startedStep = rider3DStepCommands(
            state: waitStep.state,
            hostStatus: "prepare",
            isPlaying: true,
            totalSegments: 2,
            currentSegmentIndex: 0,
            currentOffsetSeconds: 2.0,
            currentDurationSeconds: 180.0,
            snapshot: cue1
        )
        XCTAssertTrue(startedStep.state.hasStartedOnHost)
        XCTAssertEqual(
            startedStep.commands,
            [
                Rider3DCommandSpec(command: "start"),
                Rider3DCommandSpec(command: "update", targetRpm: 85, intensityZone: 2, posture: .seatedFlat)
            ]
        )

        let sameStep = rider3DStepCommands(
            state: startedStep.state,
            hostStatus: "start",
            isPlaying: true,
            totalSegments: 2,
            currentSegmentIndex: 0,
            currentOffsetSeconds: 5.0,
            currentDurationSeconds: 180.0,
            snapshot: cue1
        )
        XCTAssertTrue(sameStep.commands.isEmpty)

        let nextCueStep = rider3DStepCommands(
            state: sameStep.state,
            hostStatus: "start",
            isPlaying: true,
            totalSegments: 2,
            currentSegmentIndex: 0,
            currentOffsetSeconds: 30.0,
            currentDurationSeconds: 180.0,
            snapshot: cue2
        )
        XCTAssertEqual(
            nextCueStep.commands,
            [Rider3DCommandSpec(command: "update", targetRpm: 65, intensityZone: 4, posture: .standingClimb)]
        )

        let pauseStep = rider3DStepCommands(
            state: nextCueStep.state,
            hostStatus: "start",
            isPlaying: false,
            totalSegments: 2,
            currentSegmentIndex: 0,
            currentOffsetSeconds: 40.0,
            currentDurationSeconds: 180.0,
            snapshot: cue2
        )
        XCTAssertEqual(pauseStep.commands, [Rider3DCommandSpec(command: "pause")])
        XCTAssertEqual(rider3DCommandOnHudExit(hasStoppedOnHost: pauseStep.state.hasStoppedOnHost), "exit")

        var nearEndState = pauseStep.state
        nearEndState.lastIsPlaying = true
        nearEndState.lastOffsetSeconds = 179.5
        let stopStep = rider3DStepCommands(
            state: nearEndState,
            hostStatus: "start",
            isPlaying: false,
            totalSegments: 2,
            currentSegmentIndex: 1,
            currentOffsetSeconds: 0.0,
            currentDurationSeconds: 180.0,
            snapshot: cue2
        )
        XCTAssertTrue(stopStep.state.hasStoppedOnHost)
        XCTAssertEqual(stopStep.commands, [Rider3DCommandSpec(command: "stop")])
        XCTAssertNil(rider3DCommandOnHudExit(hasStoppedOnHost: stopStep.state.hasStoppedOnHost))
    }

    func testIntensityBarHeightFraction() {
        XCTAssertEqual(intensityBarHeightFraction(1), 0.2, accuracy: 0.0001)
        XCTAssertEqual(intensityBarHeightFraction(3), 0.6, accuracy: 0.0001)
        XCTAssertEqual(intensityBarHeightFraction(5), 1.0, accuracy: 0.0001)
        XCTAssertEqual(intensityBarHeightFraction(0), 0.2, accuracy: 0.0001)
        XCTAssertEqual(intensityBarHeightFraction(9), 1.0, accuracy: 0.0001)
    }

    func testSoundEffectLibraryCompletenessAndHelpers() {
        XCTAssertEqual(SoundEffectLibrary.presets.count, 19)
        let ids = Set(SoundEffectLibrary.presets.map { $0.id })
        XCTAssertEqual(ids.count, 19)
        XCTAssertTrue(ids.contains("cheer"))
        XCTAssertTrue(ids.contains("applause"))
        XCTAssertTrue(ids.contains("stadium_cheer"))
        XCTAssertTrue(ids.contains("small_applause"))
        XCTAssertTrue(ids.contains("fanfare"))
        XCTAssertTrue(ids.contains("level_up"))
        XCTAssertTrue(ids.contains("victory"))
        XCTAssertTrue(ids.contains("success_chime"))
        XCTAssertTrue(ids.contains("countdown_beep"))
        XCTAssertTrue(ids.contains("countdown5"))
        XCTAssertTrue(ids.contains("whistle"))
        XCTAssertTrue(ids.contains("airhorn"))
        XCTAssertTrue(ids.contains("bell"))
        XCTAssertTrue(ids.contains("heartbeat"))
        XCTAssertTrue(ids.contains("drumroll"))
        XCTAssertTrue(ids.contains("boing"))
        XCTAssertTrue(ids.contains("fail_trombone"))
        XCTAssertTrue(ids.contains("duck"))
        XCTAssertTrue(ids.contains("laser"))
        XCTAssertTrue(SoundEffectLibrary.presets.allSatisfy { !$0.scenarioHint.isEmpty })

        XCTAssertEqual(SoundEffectLibrary.presets(category: .motivation).count, 8)
        XCTAssertEqual(SoundEffectLibrary.presets(category: .countdown).count, 7)
        XCTAssertEqual(SoundEffectLibrary.presets(category: .fun).count, 4)

        XCTAssertTrue(SoundEffectLibrary.isSupportedAudioFileName("horn.mp3"))
        XCTAssertTrue(SoundEffectLibrary.isSupportedAudioFileName("bell.WAV"))
        XCTAssertFalse(SoundEffectLibrary.isSupportedAudioFileName("notes.txt"))

        let presetEffect = WorkoutSoundEffect(segmentId: UUID(), offsetMs: 5000, effectId: "countdown5")
        XCTAssertEqual(soundEffectDisplayTitle(presetEffect), "語音倒數五秒")
        XCTAssertEqual(soundEffectEmoji("countdown5"), "⏱️")

        let customBuilt = buildCustomWorkoutSoundEffect(segmentId: UUID(), offsetMs: 12000, customFileName: "coach_shout.mp3")
        XCTAssertEqual(customBuilt.effectId, SoundEffectLibrary.customEffectId)
        XCTAssertEqual(customBuilt.title, "coach_shout")
        XCTAssertEqual(soundEffectEmoji(customBuilt.effectId), "🔊")

        XCTAssertEqual(clampedSoundEffectOffsetMs(-500, durationMs: 120_000), 0)
        XCTAssertEqual(clampedSoundEffectOffsetMs(150_000, durationMs: 120_000), 120_000)
        XCTAssertEqual(clampedSoundEffectOffsetMs(45_000, durationMs: 120_000), 45_000)
    }

    func testTriggeredSoundEffectsAndSorting() {
        let e0 = WorkoutSoundEffect(id: UUID(), offsetMs: 0, effectId: "whistle")
        let e1 = WorkoutSoundEffect(id: UUID(), offsetMs: 15_000, effectId: "cheer")
        let e2 = WorkoutSoundEffect(id: UUID(), offsetMs: 45_000, effectId: "countdown5")
        let ordered = sortedSoundEffects([e2, e0, e1])
        XCTAssertEqual(ordered.map { $0.id }, [e0.id, e1.id, e2.id])

        let atStart = triggeredSoundEffects(effects: ordered, previousOffsetMs: -1, currentOffsetMs: 100, triggeredIds: [])
        XCTAssertEqual(atStart.map { $0.id }, [e0.id])

        let alreadyTriggered = triggeredSoundEffects(effects: ordered, previousOffsetMs: 14_900, currentOffsetMs: 15_100, triggeredIds: [e1.id])
        XCTAssertTrue(alreadyTriggered.isEmpty)

        let crossed = triggeredSoundEffects(effects: ordered, previousOffsetMs: 14_900, currentOffsetMs: 15_100, triggeredIds: [e0.id])
        XCTAssertEqual(crossed.map { $0.id }, [e1.id])

        let seekForwardJump = triggeredSoundEffects(effects: ordered, previousOffsetMs: 1000, currentOffsetMs: 50_000, triggeredIds: [])
        XCTAssertTrue(seekForwardJump.isEmpty)

        let seekBackward = triggeredSoundEffects(effects: ordered, previousOffsetMs: 20_000, currentOffsetMs: 15_000, triggeredIds: [])
        XCTAssertTrue(seekBackward.isEmpty)
    }

    func testSoundEffectsPersistenceAndRiderClassArchive() throws {
        let sfxDir = SQLiteDatabase.shared.soundEffectsDirectoryURL
        let customFile = "test_sfx_\(UUID().uuidString.prefix(8)).wav"
        let customURL = sfxDir.appendingPathComponent(customFile)
        try Data("RIFF0000WAVE".utf8).write(to: customURL)
        defer { try? FileManager.default.removeItem(at: customURL) }

        let classId = UUID()
        let segId = UUID()
        let workoutClass = WorkoutClass(
            id: classId,
            title: "音效持久化測試課表",
            author: "Coach",
            segments: [
                WorkoutSegment(
                    id: segId,
                    classId: classId,
                    orderIndex: 0,
                    title: "衝刺段",
                    musicFileName: "sprint.mp3",
                    durationMs: 180_000,
                    cues: [
                        WorkoutCue(id: UUID(), segmentId: segId, offsetMs: 10_000)
                    ],
                    soundEffects: [
                        WorkoutSoundEffect(
                            id: UUID(),
                            segmentId: segId,
                            offsetMs: 30_000,
                            effectId: "cheer",
                            title: "全場歡呼"
                        ),
                        WorkoutSoundEffect(
                            id: UUID(),
                            segmentId: segId,
                            offsetMs: 120_000,
                            effectId: SoundEffectLibrary.customEffectId,
                            title: "教練彩蛋",
                            customFileName: customFile
                        )
                    ]
                )
            ]
        )

        ClassRepository.shared.saveClass(workoutClass)
        defer { ClassRepository.shared.deleteClass(byId: classId) }

        let fetched = ClassRepository.shared.fetchClass(byId: classId)
        XCTAssertEqual(fetched?.segments.first?.soundEffects.count, 2)
        XCTAssertEqual(fetched?.segments.first?.soundEffects.first?.effectId, "cheer")
        XCTAssertEqual(fetched?.segments.first?.soundEffects.last?.customFileName, customFile)

        let archiveURL = try RiderClassArchiveService.shared.exportRiderClass(for: workoutClass)
        defer { try? FileManager.default.removeItem(at: archiveURL) }

        try? FileManager.default.removeItem(at: customURL)

        let imported = try RiderClassArchiveService.shared.importRiderClass(from: archiveURL)
        defer {
            if let importedCustom = imported.segments.first?.soundEffects.last?.customFileName, !importedCustom.isEmpty {
                try? FileManager.default.removeItem(at: sfxDir.appendingPathComponent(importedCustom))
            }
            ClassRepository.shared.deleteClass(byId: imported.id)
        }

        XCTAssertNotEqual(imported.id, classId)
        XCTAssertEqual(imported.segments.first?.soundEffects.count, 2)
        let importedCustomName = try XCTUnwrap(imported.segments.first?.soundEffects.last?.customFileName)
        XCTAssertEqual(importedCustomName, customFile)
        XCTAssertTrue(FileManager.default.fileExists(atPath: sfxDir.appendingPathComponent(importedCustomName).path))

        let legacyJson = """
        {
          "id": "11111111-1111-1111-1111-111111111111",
          "classId": "22222222-2222-2222-2222-222222222222",
          "orderIndex": 0,
          "title": "舊版段落",
          "musicFileName": "warm.mp3",
          "durationMs": 60000,
          "baseBpm": 120.0,
          "playbackRate": 1.0,
          "intensityZone": 2,
          "cues": []
        }
        """
        let decodedLegacySegment = try JSONDecoder().decode(WorkoutSegment.self, from: Data(legacyJson.utf8))
        XCTAssertTrue(decodedLegacySegment.soundEffects.isEmpty)
    }

    func testDuplicatedClassTitle() {
        func title(_ source: String, _ existing: String...) -> String {
            RiderClassArchiveService.duplicatedClassTitle(source, existingTitles: existing)
        }
        XCTAssertEqual(title("週一班", "週一班"), "週一班（複製）")
        XCTAssertEqual(title("週一班", "週一班", "週一班（複製）"), "週一班（複製 2）")
        XCTAssertEqual(title("週一班（複製）", "週一班（複製）", "週一班（複製 2）"), "週一班（複製 3）")
        XCTAssertEqual(title("週一班（複製 2）", "週一班（複製 2）"), "週一班（複製）")
    }

    func testDuplicatedClassKeepsContentWithNewIds() throws {
        let classId = UUID()
        let segmentId = UUID()
        let cue = WorkoutCue(segmentId: segmentId, offsetMs: 5_000, targetRpm: 90)
        let effect = WorkoutSoundEffect(segmentId: segmentId, offsetMs: 8_000, effectId: SoundEffectLibrary.customEffectId, title: "歡呼", customFileName: "cheer.mp3")
        let segment = WorkoutSegment(
            id: segmentId, classId: classId, orderIndex: 0, title: "爬坡", musicFileName: "climb.mp3",
            durationMs: 200_000, playbackRate: 0.96, cues: [cue], soundEffects: [effect]
        )
        let source = WorkoutClass(
            id: classId, title: "週一班", createdAt: Date(timeIntervalSince1970: 0), segments: [segment],
            streamingPlaylistUrl: "https://open.spotify.com/playlist/abc"
        )
        ClassRepository.shared.saveClass(source)
        let copy = RiderClassArchiveService.duplicatedClass(source, existingTitles: ["週一班"])
        ClassRepository.shared.saveClass(copy)
        defer {
            ClassRepository.shared.deleteClass(byId: source.id)
            ClassRepository.shared.deleteClass(byId: copy.id)
        }

        let savedSource = try XCTUnwrap(ClassRepository.shared.fetchClass(byId: source.id))
        let savedCopy = try XCTUnwrap(ClassRepository.shared.fetchClass(byId: copy.id))
        XCTAssertEqual(savedSource.title, "週一班")
        XCTAssertEqual(savedSource.segments.first?.cues.count, 1)
        XCTAssertEqual(savedCopy.title, "週一班（複製）")
        XCTAssertEqual(savedCopy.streamingPlaylistUrl, source.streamingPlaylistUrl)
        XCTAssertGreaterThan(savedCopy.createdAt, savedSource.createdAt)

        let copiedSegment = try XCTUnwrap(savedCopy.segments.first)
        XCTAssertNotEqual(copiedSegment.id, segment.id)
        XCTAssertEqual(copiedSegment.classId, savedCopy.id)
        XCTAssertEqual(copiedSegment.title, "爬坡")
        XCTAssertEqual(copiedSegment.musicFileName, "climb.mp3")
        XCTAssertEqual(copiedSegment.playbackRate, 0.96, accuracy: 0.0001)
        XCTAssertNotEqual(copiedSegment.cues.first?.id, cue.id)
        XCTAssertEqual(copiedSegment.cues.first?.targetRpm, 90)
        XCTAssertNotEqual(copiedSegment.soundEffects.first?.id, effect.id)
        XCTAssertEqual(copiedSegment.soundEffects.first?.customFileName, "cheer.mp3")
    }
}
