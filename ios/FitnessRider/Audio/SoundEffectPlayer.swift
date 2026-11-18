import AVFoundation
import Foundation

@MainActor
public final class SoundEffectPlayer: NSObject, AVAudioPlayerDelegate {
    public static let shared = SoundEffectPlayer()

    private var activePlayers: [AVAudioPlayer] = []
    public var onDuckingChanged: ((Bool) -> Void)?
    public var onPreviewDuckingChanged: ((Bool) -> Void)?

    private var soundEffectsDir: URL {
        SQLiteDatabase.shared.soundEffectsDirectoryURL
    }

    private override init() {
        super.init()
    }

    public func play(_ effect: WorkoutSoundEffect) {
        if !effect.customFileName.isEmpty {
            playCustomFile(effect.customFileName)
        } else {
            playPreset(effect.effectId)
        }
    }

    public func playPreset(_ effectId: String) {
        guard let preset = SoundEffectLibrary.preset(id: effectId),
              let url = Bundle.main.url(forResource: preset.resourceName, withExtension: "wav") else {
            return
        }
        playFile(at: url)
    }

    public func playCustomFile(_ fileName: String) {
        let url = soundEffectsDir.appendingPathComponent(fileName)
        guard FileManager.default.fileExists(atPath: url.path) else { return }
        playFile(at: url)
    }

    private func playFile(at url: URL) {
        do {
            let player = try AVAudioPlayer(contentsOf: url)
            player.delegate = self
            player.volume = 1.0
            player.prepareToPlay()
            activePlayers.append(player)
            notifyDucking()
            if !player.play() {
                activePlayers.removeAll { $0 === player }
                notifyDucking()
            }
        } catch {
            print("SoundEffectPlayer error: \(error)")
        }
    }

    public func stopAll() {
        let current = activePlayers
        activePlayers.removeAll()
        for player in current {
            player.stop()
        }
        notifyDucking()
    }

    public nonisolated func audioPlayerDidFinishPlaying(_ player: AVAudioPlayer, successfully flag: Bool) {
        Task { @MainActor in
            self.activePlayers.removeAll { $0 === player }
            self.notifyDucking()
        }
    }

    public nonisolated func audioPlayerDecodeErrorDidOccur(_ player: AVAudioPlayer, error: Error?) {
        Task { @MainActor in
            self.activePlayers.removeAll { $0 === player }
            self.notifyDucking()
        }
    }

    private func notifyDucking() {
        let isDucking = !activePlayers.isEmpty
        onDuckingChanged?(isDucking)
        onPreviewDuckingChanged?(isDucking)
    }

    public func listCustomFiles() -> [String] {
        let files = (try? FileManager.default.contentsOfDirectory(atPath: soundEffectsDir.path)) ?? []
        return customSoundEffectFileNames(files)
    }

    @discardableResult
    public func deleteCustomFile(_ fileName: String) -> Bool {
        let url = soundEffectsDir.appendingPathComponent(fileName)
        guard FileManager.default.fileExists(atPath: url.path) else { return false }
        do {
            try FileManager.default.removeItem(at: url)
            return true
        } catch {
            return false
        }
    }

    public func importCustomFile(from sourceURL: URL) -> String? {
        let accessed = sourceURL.startAccessingSecurityScopedResource()
        defer {
            if accessed { sourceURL.stopAccessingSecurityScopedResource() }
        }
        let rawName = sourceURL.lastPathComponent.isEmpty ? "custom_sfx_\(Int(Date().timeIntervalSince1970)).mp3" : sourceURL.lastPathComponent
        let sanitizedName = rawName.replacingOccurrences(of: "/", with: "_")
        let finalBaseName = SoundEffectLibrary.isSupportedAudioFileName(sanitizedName) ? sanitizedName : "\(sanitizedName).mp3"
        let existing = Set((try? FileManager.default.contentsOfDirectory(atPath: soundEffectsDir.path)) ?? [])
        let uniqueName = resolveUniqueMusicFileName(finalBaseName, existingNames: existing)
        let destURL = soundEffectsDir.appendingPathComponent(uniqueName)
        do {
            try FileManager.default.copyItem(at: sourceURL, to: destURL)
            return uniqueName
        } catch {
            return nil
        }
    }
}
