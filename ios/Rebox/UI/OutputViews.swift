import QuickLook
import SwiftUI

/// Downloads of tool outputs for one chat, and the file being previewed. Preview is QuickLook:
/// it plays audio and video, shows what it can, and its share button saves to Files or Photos.
@MainActor
final class OutputDownloads: ObservableObject {
    /// Output id → progress 0…1 while downloading
    @Published var progress: [String: Double] = [:]
    @Published var preview: URL?
    @Published var failed: String?

    func open(_ output: OutputRef, chatId: String, remote: Remote) {
        guard progress[output.id] == nil else { return }
        progress[output.id] = 0
        Task {
            defer { progress[output.id] = nil }
            do {
                preview = try await remote.download(chatId, output: output) { value in
                    self.progress[output.id] = value
                }
            } catch let error as RemoteError where error.status == 402 {
                failed = String(localized: "Saving originals over the relay needs a Box Plan subscription")
            } catch {
                failed = String(localized: "Couldn't save")
            }
        }
    }

    /// A link in a reply that points at a file on the computer: match it to this chat's outputs by file name
    func output(for url: URL, in messages: [ChatMessage]) -> OutputRef? {
        let name = (url.path.removingPercentEncoding ?? url.path as String).split(whereSeparator: { $0 == "/" || $0 == "\\" }).last.map(String.init)
        guard let name, !name.isEmpty else { return nil }
        return messages.flatMap(\.outputs).last { $0.name == name }
    }
}

struct OutputList: View {
    let outputs: [OutputRef]
    @ObservedObject var downloads: OutputDownloads
    let onOpen: (OutputRef) -> Void

    var body: some View {
        VStack(spacing: 8) {
            ForEach(outputs, id: \.id) { output in
                Button { onOpen(output) } label: {
                    HStack(spacing: 12) {
                        Image(systemName: icon(output.kind))
                            .font(.system(size: 16))
                            .foregroundStyle(Rb.textSecondary)
                            .frame(width: 36, height: 36)
                            .background(Rb.raised, in: RoundedRectangle(cornerRadius: 10, style: .continuous))
                        VStack(alignment: .leading, spacing: 2) {
                            Text(output.name)
                                .font(.rbLabelLarge)
                                .foregroundStyle(Rb.text)
                                .lineLimit(1)
                                .truncationMode(.middle)
                            Text([kindLabel(output.kind), size(output.size)].compactMap { $0 }.joined(separator: " · "))
                                .font(.rbBodySmall)
                                .foregroundStyle(Rb.textMuted)
                        }
                        Spacer(minLength: 8)
                        if let value = downloads.progress[output.id] {
                            ProgressView(value: max(0.02, value)).progressViewStyle(.circular).tint(Rb.text)
                        } else {
                            Image(systemName: output.kind == "model" ? "arrow.down.circle" : "play.circle")
                                .font(.system(size: 20))
                                .foregroundStyle(Rb.textSecondary)
                        }
                    }
                    .padding(10)
                    .background(Rb.surface, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                }
                .buttonStyle(.plain)
                .accessibilityIdentifier("output")
            }
        }
    }

    private func icon(_ kind: String) -> String {
        switch kind {
        case "audio": "waveform"
        case "video": "film"
        case "model": "cube"
        default: "doc"
        }
    }

    private func kindLabel(_ kind: String) -> String? {
        switch kind {
        case "audio": String(localized: "Audio")
        case "video": String(localized: "Video")
        case "model": String(localized: "3D model")
        default: nil
        }
    }

    private func size(_ bytes: Int64) -> String? {
        bytes > 0 ? ByteCountFormatter.string(fromByteCount: bytes, countStyle: .file) : nil
    }
}
