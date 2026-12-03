import AVFoundation
import Foundation
import Speech

/// Dictation into the message box with the system speech recognizer. Text fills in as you speak, after
/// whatever was already typed.
@MainActor
final class VoiceInput: ObservableObject {
    @Published private(set) var listening = false

    private let engine = AVAudioEngine()
    private var request: SFSpeechAudioBufferRecognitionRequest?
    private var task: SFSpeechRecognitionTask?
    private let recognizer: SFSpeechRecognizer? = {
        let language = Locale.preferredLanguages.first.map(Locale.init(identifier:)) ?? .current
        return SFSpeechRecognizer(locale: language) ?? SFSpeechRecognizer()
    }()

    /// False on devices without a recognizer for the language; the mic button is hidden then
    var supported: Bool { recognizer != nil }

    /// Starts listening. [base] is the text already in the box; [onText] gets base + what was heard.
    /// Returns an error message when it can't start
    func start(base: String, onText: @escaping (String) -> Void) async -> String? {
        guard let recognizer, recognizer.isAvailable else { return String(localized: "Voice input failed") }
        guard await Self.authorized() else {
            return String(localized: "Allow Rebox to use the microphone and speech recognition in Settings")
        }
        stop()
        do {
            let session = AVAudioSession.sharedInstance()
            try session.setCategory(.record, mode: .measurement, options: .duckOthers)
            try session.setActive(true, options: .notifyOthersOnDeactivation)

            let request = SFSpeechAudioBufferRecognitionRequest()
            request.shouldReportPartialResults = true
            request.addsPunctuation = true
            self.request = request

            // No usable input (no microphone, or another app holds it): installing a tap would raise an
            // Objective-C exception that ends the app
            let input = engine.inputNode
            let format = input.outputFormat(forBus: 0)
            guard session.isInputAvailable, format.sampleRate > 0, format.channelCount > 0 else {
                stop()
                return String(localized: "Voice input failed")
            }
            input.removeTap(onBus: 0)
            input.installTap(onBus: 0, bufferSize: 1024, format: format) { buffer, _ in
                request.append(buffer)
            }
            engine.prepare()
            try engine.start()

            let prefix = base.isEmpty || base.hasSuffix(" ") || base.hasSuffix("\n") ? base : base + " "
            task = recognizer.recognitionTask(with: request) { [weak self] result, error in
                let text = result?.bestTranscription.formattedString
                let final = result?.isFinal == true || error != nil
                Task { @MainActor in
                    guard let self, self.request === request else { return }
                    if let text { onText(prefix + text) }
                    if final { self.stop() }
                }
            }
            listening = true
            return nil
        } catch {
            stop()
            return String(localized: "Voice input failed")
        }
    }

    func stop() {
        if engine.isRunning {
            engine.stop()
            engine.inputNode.removeTap(onBus: 0)
        }
        request?.endAudio()
        request = nil
        task?.cancel()
        task = nil
        if listening {
            try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
        }
        listening = false
    }

    private static func authorized() async -> Bool {
        let speech: Bool = await withCheckedContinuation { cont in
            SFSpeechRecognizer.requestAuthorization { cont.resume(returning: $0 == .authorized) }
        }
        guard speech else { return false }
        return await AVAudioApplication.requestRecordPermission()
    }
}
