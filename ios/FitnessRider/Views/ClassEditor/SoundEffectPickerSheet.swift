import SwiftUI
import UniformTypeIdentifiers

public struct SoundEffectPickerSheet: View {
    @Environment(\.dismiss) private var dismiss

    @State private var editingOffsetMs: Int
    @State private var selectedEffectId: String
    @State private var selectedCustomFileName: String
    @State private var customTitle: String
    @State private var selectedCategory: SoundEffectCategory?
    @State private var customFiles: [String]
    @State private var isShowingFileImporter: Bool = false
    @State private var importErrorMessage: String?

    private let initialEffect: WorkoutSoundEffect
    private let segmentDurationMs: Int
    public let onSave: (WorkoutSoundEffect) -> Void

    public init(
        effect: WorkoutSoundEffect,
        segmentDurationMs: Int,
        onSave: @escaping (WorkoutSoundEffect) -> Void
    ) {
        self.initialEffect = effect
        self.segmentDurationMs = segmentDurationMs
        self.onSave = onSave
        self._editingOffsetMs = State(initialValue: clampedSoundEffectOffsetMs(effect.offsetMs, durationMs: segmentDurationMs))
        self._selectedEffectId = State(initialValue: effect.effectId)
        self._selectedCustomFileName = State(initialValue: effect.customFileName)
        let defaultTitle = effect.title.isEmpty
            ? (SoundEffectLibrary.preset(id: effect.effectId)?.title ?? "")
            : effect.title
        self._customTitle = State(initialValue: defaultTitle)
        self._selectedCategory = State(initialValue: effect.customFileName.isEmpty ? nil : .custom)
        self._customFiles = State(initialValue: SoundEffectPlayer.shared.listCustomFiles())
    }

    private var canSave: Bool {
        !selectedCustomFileName.isEmpty || SoundEffectLibrary.preset(id: selectedEffectId) != nil
    }

    public var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
                ScrollView {
                    VStack(alignment: .leading, spacing: 14) {
                        offsetControlCard

                        VStack(alignment: .leading, spacing: 6) {
                            Text("顯示名稱 (選填)")
                                .font(.system(size: 12, weight: .semibold))
                                .foregroundColor(FitnessRiderTheme.textSecondary)
                            TextField("例如：最後衝刺歡呼", text: $customTitle)
                                .textFieldStyle(.roundedBorder)
                        }

                        categoryFilterRow

                        presetSections

                        if selectedCategory == nil || selectedCategory == .custom {
                            Divider()
                            customAudioSection
                        }
                    }
                    .padding(16)
                }

                Divider()
                HStack(spacing: 12) {
                    Button {
                        previewCurrentSelection()
                    } label: {
                        Label("試聽", systemImage: "play.fill")
                            .font(.system(size: 14, weight: .semibold))
                            .padding(.horizontal, 14)
                            .padding(.vertical, 8)
                            .background(FitnessRiderTheme.cardHeaderBackground)
                            .foregroundColor(FitnessRiderTheme.textPrimary)
                            .cornerRadius(8)
                    }

                    Spacer()

                    Button {
                        SoundEffectPlayer.shared.stopAll()
                        let finalEffectId = selectedCustomFileName.isEmpty ? selectedEffectId : SoundEffectLibrary.customEffectId
                        let saved = WorkoutSoundEffect(
                            id: initialEffect.id,
                            segmentId: initialEffect.segmentId,
                            offsetMs: editingOffsetMs,
                            effectId: finalEffectId,
                            title: customTitle.trimmingCharacters(in: .whitespacesAndNewlines),
                            customFileName: selectedCustomFileName
                        )
                        onSave(saved)
                        dismiss()
                    } label: {
                        Text("儲存音效")
                            .font(.system(size: 14, weight: .bold))
                            .padding(.horizontal, 18)
                            .padding(.vertical, 9)
                            .background(canSave ? FitnessRiderTheme.topBarGreen : FitnessRiderTheme.cardBorder)
                            .foregroundColor(.white)
                            .cornerRadius(8)
                    }
                    .disabled(!canSave)
                }
                .padding(.horizontal, 16)
                .padding(.vertical, 12)
                .background(FitnessRiderTheme.cardBackground)
            }
            .background(FitnessRiderTheme.canvasWhite)
            .navigationTitle("設定課程特殊音效")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") {
                        SoundEffectPlayer.shared.stopAll()
                        dismiss()
                    }
                }
            }
            .onDisappear {
                SoundEffectPlayer.shared.stopAll()
            }
            .fileImporter(
                isPresented: $isShowingFileImporter,
                allowedContentTypes: [.audio],
                allowsMultipleSelection: false
            ) { result in
                switch result {
                case .success(let urls):
                    if let url = urls.first, let imported = SoundEffectPlayer.shared.importCustomFile(from: url) {
                        customFiles = SoundEffectPlayer.shared.listCustomFiles()
                        selectedCategory = .custom
                        selectedEffectId = SoundEffectLibrary.customEffectId
                        selectedCustomFileName = imported
                        customTitle = (imported as NSString).deletingPathExtension
                        SoundEffectPlayer.shared.playCustomFile(imported)
                    } else {
                        importErrorMessage = "無法匯入所選音檔，請確認檔案格式與權限。"
                    }
                case .failure(let error):
                    importErrorMessage = "匯入失敗：\(error.localizedDescription)"
                }
            }
            .alert("匯入提示", isPresented: Binding(
                get: { importErrorMessage != nil },
                set: { if !$0 { importErrorMessage = nil } }
            )) {
                Button("確定", role: .cancel) { importErrorMessage = nil }
            } message: {
                Text(importErrorMessage ?? "")
            }
        }
    }

    private var offsetControlCard: some View {
        let sec = editingOffsetMs / 1000
        return HStack {
            VStack(alignment: .leading, spacing: 2) {
                Text("觸發時間點")
                    .font(.system(size: 12))
                    .foregroundColor(FitnessRiderTheme.textSecondary)
                Text(String(format: "%02d:%02d (%d 秒)", sec / 60, sec % 60, sec))
                    .font(.system(size: 18, weight: .bold, design: .monospaced))
                    .foregroundColor(FitnessRiderTheme.accentOrange)
            }
            Spacer()
            HStack(spacing: 6) {
                ForEach([(-5000, "-5s"), (-1000, "-1s"), (1000, "+1s"), (5000, "+5s")], id: \.0) { delta, label in
                    Button(label) {
                        editingOffsetMs = clampedSoundEffectOffsetMs(editingOffsetMs + delta, durationMs: segmentDurationMs)
                    }
                    .font(.system(size: 12, weight: .bold))
                    .padding(.horizontal, 10)
                    .padding(.vertical, 6)
                    .background(FitnessRiderTheme.cardBackground)
                    .foregroundColor(FitnessRiderTheme.textPrimary)
                    .overlay(
                        RoundedRectangle(cornerRadius: 6)
                            .stroke(FitnessRiderTheme.cardBorder, lineWidth: 1)
                    )
                    .cornerRadius(6)
                }
            }
        }
        .padding(12)
        .background(FitnessRiderTheme.cardHeaderBackground)
        .overlay(
            RoundedRectangle(cornerRadius: 10)
                .stroke(FitnessRiderTheme.cardBorder, lineWidth: 1)
        )
        .cornerRadius(10)
    }

    private var categoryFilterRow: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
                categoryChip(title: "全部音效", category: nil)
                ForEach(SoundEffectCategory.allCases) { category in
                    categoryChip(title: category.localizedTitle, category: category)
                }
            }
        }
    }

    private func categoryChip(title: String, category: SoundEffectCategory?) -> some View {
        let isSelected = selectedCategory == category
        return Button {
            selectedCategory = category
        } label: {
            Text(title)
                .font(.system(size: 12, weight: .bold))
                .padding(.horizontal, 12)
                .padding(.vertical, 6)
                .background(isSelected ? FitnessRiderTheme.topBarGreenDark : FitnessRiderTheme.cardHeaderBackground)
                .foregroundColor(isSelected ? .white : FitnessRiderTheme.textPrimary)
                .overlay(
                    RoundedRectangle(cornerRadius: 16)
                        .stroke(isSelected ? FitnessRiderTheme.topBarGreenDark : FitnessRiderTheme.cardBorder, lineWidth: 1)
                )
                .cornerRadius(16)
        }
    }

    private var presetSections: some View {
        let categories: [SoundEffectCategory] = selectedCategory == nil
            ? [.motivation, .countdown, .fun]
            : [selectedCategory!].filter { $0 != .custom }

        return ForEach(categories) { category in
            VStack(alignment: .leading, spacing: 8) {
                Text(category.localizedTitle)
                    .font(.system(size: 13, weight: .bold))
                    .foregroundColor(FitnessRiderTheme.textSecondary)

                LazyVGrid(columns: [GridItem(.flexible(), spacing: 8), GridItem(.flexible(), spacing: 8)], spacing: 8) {
                    ForEach(SoundEffectLibrary.presets(category: category)) { preset in
                        let isSelected = selectedCustomFileName.isEmpty && selectedEffectId == preset.id
                        HStack(spacing: 8) {
                            Text(preset.emoji)
                                .font(.system(size: 20))
                            VStack(alignment: .leading, spacing: 2) {
                                Text(preset.title)
                                    .font(.system(size: 13, weight: .bold))
                                    .foregroundColor(FitnessRiderTheme.textPrimary)
                                    .lineLimit(1)
                                let durationText = String(format: "%.1fs", Double(preset.durationHintMs) / 1000.0)
                                Text(preset.scenarioHint.isEmpty ? durationText : "\(durationText) • \(preset.scenarioHint)")
                                    .font(.system(size: 11))
                                    .foregroundColor(FitnessRiderTheme.textSecondary)
                                    .lineLimit(1)
                            }
                            Spacer(minLength: 4)
                            if isSelected {
                                Image(systemName: "checkmark.circle.fill")
                                    .foregroundColor(FitnessRiderTheme.accentOrange)
                                    .font(.system(size: 15))
                            }
                            Button {
                                SoundEffectPlayer.shared.playPreset(preset.id)
                            } label: {
                                Image(systemName: "play.fill")
                                    .font(.system(size: 11, weight: .bold))
                                    .foregroundColor(FitnessRiderTheme.topBarGreenDark)
                                    .frame(width: 26, height: 26)
                                    .background(FitnessRiderTheme.cardBackground)
                                    .clipShape(Circle())
                            }
                            .buttonStyle(.borderless)
                        }
                        .padding(.horizontal, 10)
                        .padding(.vertical, 8)
                        .background(isSelected ? FitnessRiderTheme.accentOrange.opacity(0.12) : FitnessRiderTheme.cardHeaderBackground)
                        .overlay(
                            RoundedRectangle(cornerRadius: 10)
                                .stroke(isSelected ? FitnessRiderTheme.accentOrange : FitnessRiderTheme.cardBorder, lineWidth: 1)
                        )
                        .cornerRadius(10)
                        .contentShape(Rectangle())
                        .onTapGesture {
                            selectedEffectId = preset.id
                            selectedCustomFileName = ""
                            customTitle = preset.title
                        }
                    }
                }
            }
        }
    }

    private var customAudioSection: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack {
                Text("自訂匯入音效 (\(customFiles.count))")
                    .font(.system(size: 13, weight: .bold))
                    .foregroundColor(FitnessRiderTheme.textSecondary)
                Spacer()
                Button {
                    isShowingFileImporter = true
                } label: {
                    Label("匯入音檔", systemImage: "plus")
                        .font(.system(size: 12, weight: .bold))
                        .padding(.horizontal, 12)
                        .padding(.vertical, 6)
                        .background(FitnessRiderTheme.topBarGreen)
                        .foregroundColor(.white)
                        .cornerRadius(8)
                }
            }

            if customFiles.isEmpty {
                Text("尚未匯入自訂音檔，可點擊右上角「匯入音檔」選取 MP3、M4A 或 WAV 檔。")
                    .font(.system(size: 12))
                    .foregroundColor(FitnessRiderTheme.textMuted)
            } else {
                ForEach(customFiles, id: \.self) { fileName in
                    let isSelected = selectedCustomFileName == fileName
                    let cleanName = (fileName as NSString).deletingPathExtension
                    HStack(spacing: 8) {
                        Text("🔊").font(.system(size: 18))
                        VStack(alignment: .leading, spacing: 2) {
                            Text(cleanName)
                                .font(.system(size: 14, weight: .semibold))
                                .foregroundColor(FitnessRiderTheme.textPrimary)
                            Text(fileName)
                                .font(.system(size: 11))
                                .foregroundColor(FitnessRiderTheme.textSecondary)
                                .lineLimit(1)
                        }
                        Spacer()
                        Button {
                            SoundEffectPlayer.shared.playCustomFile(fileName)
                        } label: {
                            Image(systemName: "play.fill")
                                .foregroundColor(FitnessRiderTheme.accentOrange)
                                .padding(6)
                        }
                        .buttonStyle(.borderless)
                        Button {
                            SoundEffectPlayer.shared.deleteCustomFile(fileName)
                            customFiles = SoundEffectPlayer.shared.listCustomFiles()
                            if selectedCustomFileName == fileName {
                                selectedCustomFileName = ""
                                selectedEffectId = SoundEffectLibrary.defaultEffectId
                                customTitle = SoundEffectLibrary.preset(id: SoundEffectLibrary.defaultEffectId)?.title ?? ""
                            }
                        } label: {
                            Image(systemName: "trash")
                                .foregroundColor(FitnessRiderTheme.accentRed)
                                .padding(6)
                        }
                        .buttonStyle(.borderless)
                    }
                    .padding(.horizontal, 12)
                    .padding(.vertical, 8)
                    .background(isSelected ? FitnessRiderTheme.topBarGreen.opacity(0.12) : FitnessRiderTheme.cardHeaderBackground)
                    .overlay(
                        RoundedRectangle(cornerRadius: 8)
                            .stroke(isSelected ? FitnessRiderTheme.topBarGreenDark : FitnessRiderTheme.cardBorder, lineWidth: 1)
                    )
                    .cornerRadius(8)
                    .contentShape(Rectangle())
                    .onTapGesture {
                        selectedEffectId = SoundEffectLibrary.customEffectId
                        selectedCustomFileName = fileName
                        customTitle = cleanName
                    }
                }
            }
        }
    }

    private func previewCurrentSelection() {
        if !selectedCustomFileName.isEmpty {
            SoundEffectPlayer.shared.playCustomFile(selectedCustomFileName)
        } else {
            SoundEffectPlayer.shared.playPreset(selectedEffectId)
        }
    }
}
