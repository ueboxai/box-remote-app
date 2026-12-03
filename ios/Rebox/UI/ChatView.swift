import PhotosUI
import SwiftUI
import UIKit
import UniformTypeIdentifiers

/// One chat. With a nil [chatId] it's a new chat that becomes a real one when the first message is sent.
struct ChatView: View {
    @EnvironmentObject private var remote: Remote
    let chatId: String?
    @Binding var path: [Screen]
    @StateObject private var blank = ChatModel(loaded: true)

    var body: some View {
        ChatContent(chatId: chatId, model: chatId.map(remote.model) ?? blank, path: $path)
    }
}

private struct ChatContent: View {
    @EnvironmentObject private var remote: Remote
    let chatId: String?
    @ObservedObject var model: ChatModel
    @Binding var path: [Screen]

    @State private var draft = ""
    /// Picked `/goal`, `/team` and `$skill` tokens, shown above the input and put in front of the text on send
    @State private var modes: [String] = []
    @State private var draftModel: ModelRef?
    @State private var draftApproval: String?
    @State private var draftProject: ProjectRef?
    @State private var sending = false
    @State private var toast: String?
    @State private var link: LinkState = .idle
    @State private var atBottom = true
    @State private var settingsOpen = false
    @State private var insertOpen = false
    @State private var editing: ChatMessage?
    @State private var confirmRegenerate: ChatMessage?
    @State private var viewing: ViewedImage?
    @State private var compacting = false
    @State private var attachments: [Attachment] = []
    /// What the "+" sheet asked for; opened once the sheet is gone
    @State private var picker: ChatContentPicker?
    @State private var photosOpen = false
    @State private var photoItems: [PhotosPickerItem] = []
    @State private var filesOpen = false
    @State private var cameraOpen = false
    @State private var teamOpen = false
    @State private var changesOpen: [FileChangeRef]?
    @StateObject private var downloads = OutputDownloads()
    @StateObject private var voice = VoiceInput()
    @FocusState private var composerFocused: Bool


    private var state: ChatState { model.state }
    private var canOperate: Bool { remote.host?.canOperate == true }
    private var canRewind: Bool { canOperate && chatId != nil && remote.features.contains("rewind") && !state.running }
    private var title: String {
        chatId.flatMap(remote.title(of:)) ?? String(localized: "New chat")
    }

    var body: some View {
        ScrollViewReader { proxy in
            ScrollView {
                // Not lazy: a lazy stack mis-estimates heights when a turn's live block becomes a message, and the
                // bottom-anchored scroll position ends up below the content
                VStack(alignment: .leading, spacing: 18) {
                    if !state.loaded {
                        BrandMark(size: 28, breathe: true)
                            .frame(maxWidth: .infinity)
                            .padding(48)
                    }
                    ForEach(state.messages) { message in
                        MessageView(message: message, chatId: chatId, actions: actions)
                    }
                    if state.running {
                        LiveBlock(parts: state.liveParts, team: state.team, feed: state.teamFeed)
                    }
                    ForEach(state.pending, id: \.toolCallId) { pending in
                        if pending.type == "approval" {
                            ApprovalCard(event: pending, canOperate: canOperate) { verdict in
                                guard let chatId, let id = pending.toolCallId else { return }
                                UINotificationFeedbackGenerator().notificationOccurred(.success)
                                Task { toast = describeError(await remote.approve(chatId, toolCallId: id, verdict: verdict)) }
                            }
                        } else {
                            QuestionCard(event: pending, canOperate: canOperate) { action, answers in
                                guard let chatId, let id = pending.toolCallId else { return }
                                Task {
                                    toast = describeError(await remote.answer(chatId, toolCallId: id, action: action, answers: answers))
                                }
                            }
                        }
                    }
                    Color.clear.frame(height: 1).id("bottom")
                        .onAppear { atBottom = true }
                        .onDisappear { atBottom = false }
                }
                .padding(.horizontal, 16)
                .padding(.top, 12)
                .padding(.bottom, 8)
            }
            .defaultScrollAnchor(.bottom)
            .scrollDismissesKeyboard(.interactively)
            .overlay {
                if chatId == nil && state.messages.isEmpty {
                    BrandMark(size: 44).opacity(0.12).allowsHitTesting(false)
                }
            }
            .overlay(alignment: .bottom) {
                if !atBottom {
                    Button {
                        withAnimation { proxy.scrollTo("bottom", anchor: .bottom) }
                    } label: {
                        Image(systemName: "arrow.down")
                            .font(.system(size: 15, weight: .semibold))
                            .foregroundStyle(Rb.text)
                            .frame(width: 40, height: 40)
                            .background(Rb.surface, in: Circle())
                            .overlay(Circle().strokeBorder(Rb.border))
                            .shadow(color: .black.opacity(0.15), radius: 8, y: 2)
                    }
                    .accessibilityLabel(Text("Jump to latest"))
                    .padding(.bottom, 12)
                    .transition(.scale.combined(with: .opacity))
                }
            }
            .animation(.snappy, value: atBottom)
            .onChange(of: TurnShape(state)) {
                if atBottom { withAnimation { proxy.scrollTo("bottom", anchor: .bottom) } }
            }
            .onChange(of: state.liveParts) {
                if atBottom { proxy.scrollTo("bottom", anchor: .bottom) }
            }
        }
        .background(Rb.page)
        .toast($toast)
        .safeAreaInset(edge: .top, spacing: 0) {
            if let team = state.team, !team.members.isEmpty || !team.objective.isEmpty {
                TeamStrip(team: team) { teamOpen = true }.background(Rb.page)
            } else if let goal = state.goal, !goal.objective.isEmpty {
                // With a team the strip above already says what the goal is
                GoalStrip(goal: goal).background(Rb.page)
            }
        }
        .safeAreaInset(edge: .bottom, spacing: 0) {
            if canOperate {
                composer
            } else {
                Text("This device is view-only")
                    .font(.rbBodySmall)
                    .foregroundStyle(Rb.textMuted)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(16)
                    .background(Rb.page)
            }
        }
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .principal) {
                VStack(spacing: 1) {
                    Text(title).font(.rbTitleMedium).foregroundStyle(Rb.text).lineLimit(1)
                    if link != .online && link != .idle {
                        LinkBadge(state: link)
                    }
                }
            }
            ToolbarItem(placement: .topBarTrailing) {
                if showSettingsButton {
                    Button { settingsOpen = true } label: { Image(systemName: "slider.horizontal.3") }
                        .accessibilityLabel(Text("Chat settings"))
                }
            }
        }
        .toolbarBackground(Rb.page, for: .navigationBar)
        .modifier(SettledLink(link: remote.link, shown: $link))
        .task(id: chatId) {
            guard let chatId else {
                // New chat: refresh options so a model or project just added on the computer can be picked
                remote.reloadOptions()
                composerFocused = true
                return
            }
            remote.loadChat(chatId)
            remote.loadSettings(chatId)
            remote.loadTeam(chatId)
            remote.loadGoal(chatId)
            // A chat just created may not have settings on the host yet; keep asking for a while
            for _ in 0..<20 {
                try? await Task.sleep(for: .seconds(1.5))
                if Task.isCancelled || model.state.settings != nil { return }
                remote.loadSettings(chatId)
            }
        }
        .task(id: state.team?.busy == true) {
            // While a team runs, reread now and then so a lost event doesn't leave it stale
            guard let chatId, state.team?.busy == true else { return }
            while !Task.isCancelled {
                try? await Task.sleep(for: .seconds(15))
                if Task.isCancelled { return }
                remote.loadTeam(chatId)
            }
        }
        .onChange(of: state.running) {
            // Settings may have changed on the desktop during the run
            if !state.running, let chatId { remote.loadSettings(chatId) }
        }
        .sheet(isPresented: $settingsOpen) { settingsSheet }
        .sheet(isPresented: $insertOpen, onDismiss: openPicker) {
            InsertSheet(
                skills: remote.options?.skills ?? [],
                canAttach: remote.features.contains("upload"),
                onPick: { kind in
                    picker = kind
                    insertOpen = false
                },
                onInsert: { token in
                    insertOpen = false
                    if !modes.contains(token) { modes.append(token) }
                    composerFocused = true
                }
            )
            .presentationDetents([.medium, .large])
        }
        .photosPicker(isPresented: $photosOpen, selection: $photoItems, maxSelectionCount: 9, matching: .images)
        .onChange(of: photoItems) {
            let items = photoItems
            photoItems = []
            Task {
                for item in items {
                    guard let data = try? await item.loadTransferable(type: Data.self) else { continue }
                    if let attachment = Attachment.photo(data, name: nil, type: item.supportedContentTypes.first) { attach(attachment) }
                }
            }
        }
        .fileImporter(isPresented: $filesOpen, allowedContentTypes: [.item], allowsMultipleSelection: true) { result in
            for url in (try? result.get()) ?? [] {
                do {
                    attach(try Attachment.file(url))
                } catch let error as RemoteError where error.code == "tooLarge" {
                    toast = String(localized: "Files must be under 50 MB")
                } catch {
                    toast = String(localized: "Upload failed")
                }
            }
        }
        .fullScreenCover(isPresented: $cameraOpen) {
            CameraPicker { data in
                if let attachment = Attachment.photo(data, name: nil, type: .jpeg) { attach(attachment) }
            }
            .ignoresSafeArea()
        }
        .sheet(isPresented: $teamOpen) {
            if let chatId, let team = state.team { TeamSheet(chatId: chatId, team: team) }
        }
        .sheet(item: Binding(get: { changesOpen.map(ChangesTarget.init) }, set: { changesOpen = $0?.changes })) { target in
            if let chatId { ChangesSheet(chatId: chatId, changes: target.changes).presentationDetents([.medium, .large]) }
        }
        .quickLookPreview($downloads.preview)
        .onChange(of: downloads.failed) {
            if let failed = downloads.failed {
                toast = failed
                downloads.failed = nil
            }
        }
        .onDisappear { voice.stop() }
        .sheet(item: $editing) { message in
            EditSheet(initial: message.text) { text in
                editing = nil
                guard let chatId else { return }
                Task { toast = describeError(await remote.edit(chatId, messageId: message.id, text: text)) }
            }
        }
        .alert("Regenerate this reply?", isPresented: Binding(get: { confirmRegenerate != nil }, set: { if !$0 { confirmRegenerate = nil } })) {
            Button("Cancel", role: .cancel) { confirmRegenerate = nil }
            Button("Regenerate") {
                if let message = confirmRegenerate { regenerate(message) }
                confirmRegenerate = nil
            }
        } message: {
            Text("Later messages in this chat will be removed.")
        }
        .fullScreenCover(item: $viewing) { image in
            ImageViewer(chatId: image.chatId, mediaId: image.mediaId) { viewing = nil }
        }
        .environment(\.openURL, OpenURLAction { url in
            if url.scheme == "http" || url.scheme == "https" { return .systemAction }
            // Replies link outputs by their path on the computer; match them by file name
            if let chatId, remote.features.contains("outputs"), let output = downloads.output(for: url, in: state.messages) {
                downloads.open(output, chatId: chatId, remote: remote)
            }
            return .handled
        })
    }

    private var showSettingsButton: Bool {
        canOperate && remote.options != nil && (chatId == nil || state.settings != nil)
    }

    private var actions: MessageActions {
        MessageActions(
            copy: { text in
                UIPasteboard.general.string = text
                toast = String(localized: "Copied")
            },
            regenerate: canRewind ? { message in
                // Not the last reply: everything after it goes too, so ask first
                if state.messages.last?.id == message.id { regenerate(message) } else { confirmRegenerate = message }
            } : nil,
            edit: canRewind ? { editing = $0 } : nil,
            openImage: { chatId, mediaId in viewing = ViewedImage(chatId: chatId, mediaId: mediaId) },
            openChanges: { changesOpen = $0 },
            downloads: remote.features.contains("outputs") ? downloads : nil,
            openOutput: { output in
                if let chatId { downloads.open(output, chatId: chatId, remote: remote) }
            }
        )
    }

    private func openPicker() {
        guard let kind = picker else { return }
        picker = nil
        switch kind {
        case .camera:
            if UIImagePickerController.isSourceTypeAvailable(.camera) { cameraOpen = true }
        case .photos: photosOpen = true
        case .files: filesOpen = true
        }
    }

    private func attach(_ item: Attachment) {
        if item.data.count > maxUploadBytes {
            toast = String(localized: "Files must be under 50 MB")
            return
        }
        attachments.append(item)
        startUpload(item)
    }

    /// Uploads start as soon as a file is picked; sending waits until they're done
    private func startUpload(_ item: Attachment) {
        func patch(_ change: (inout Attachment) -> Void) {
            guard let index = attachments.firstIndex(where: { $0.id == item.id }) else { return }
            change(&attachments[index])
        }
        patch {
            $0.failed = false
            $0.progress = 0
        }
        Task {
            do {
                let id = try await remote.upload(item) { value in patch { $0.progress = value } }
                patch {
                    $0.uploadId = id
                    $0.progress = 1
                }
            } catch let error as RemoteError where error.code == "tooLarge" {
                attachments.removeAll { $0.id == item.id }
                toast = String(localized: "Files must be under 50 MB")
            } catch {
                patch { $0.failed = true }
            }
        }
    }

    private func regenerate(_ message: ChatMessage) {
        guard let chatId else { return }
        Task { toast = describeError(await remote.regenerate(chatId, messageId: message.id)) }
    }

    private func send() {
        let body = draft.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !body.isEmpty || !modes.isEmpty || !attachments.isEmpty, !sending else { return }
        if attachments.contains(where: { !$0.ready }) {
            toast = String(localized: "Still uploading")
            return
        }
        let text = (modes + [body]).filter { !$0.isEmpty }.joined(separator: " ")
        let files = attachments
        voice.stop()
        UIImpactFeedbackGenerator(style: .light).impactOccurred()
        sending = true
        Task {
            defer { sending = false }
            if let chatId {
                if let error = await remote.send(chatId, text: text, attachments: files) {
                    toast = describeError(error)
                } else {
                    draft = ""
                    modes = []
                    attachments = []
                }
            } else {
                switch await remote.newChat(text: text, model: draftModel, approvalMode: draftApproval, project: draftProject,
                                            attachments: files) {
                case .success(let id):
                    draft = ""
                    modes = []
                    attachments = []
                    path.removeLast()
                    path.append(.chat(id))
                case .failure:
                    toast = describeError("offline")
                }
            }
        }
    }

    private var composer: some View {
        let running = state.running && chatId != nil
        let empty = draft.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && modes.isEmpty && attachments.isEmpty
        let showStop = running && empty && !voice.listening
        return VStack(alignment: .leading, spacing: 0) {
            if !attachments.isEmpty {
                AttachmentTray(
                    items: attachments,
                    onRemove: { item in attachments.removeAll { $0.id == item.id } },
                    onRetry: startUpload
                )
            }
            if !modes.isEmpty {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 6) {
                        ForEach(modes, id: \.self) { token in
                            Button {
                                modes.removeAll { $0 == token }
                            } label: {
                                HStack(spacing: 4) {
                                    Text(modeLabel(token)).font(.rbLabel)
                                    Image(systemName: "xmark").font(.system(size: 9, weight: .bold))
                                }
                                .foregroundStyle(Rb.text)
                                .padding(.horizontal, 10)
                                .padding(.vertical, 6)
                                .background(Rb.raised, in: Capsule())
                            }
                        }
                    }
                    .padding(.horizontal, 14)
                    .padding(.top, 10)
                }
            }
            HStack(alignment: .bottom, spacing: 6) {
                Button { insertOpen = true } label: {
                    Image(systemName: "plus")
                        .font(.system(size: 19))
                        .foregroundStyle(Rb.textSecondary)
                        .frame(width: 44, height: 44)
                }
                .accessibilityLabel(Text("Attach"))
                .accessibilityIdentifier("attach")
                TextField("Message", text: $draft, axis: .vertical)
                    .font(.rbBodyLarge)
                    .foregroundStyle(Rb.text)
                    .lineLimit(1...6)
                    .focused($composerFocused)
                    .accessibilityIdentifier("composer")
                    .padding(.vertical, 11)
                // While listening the text fills in as you speak, so the mic stays to tap stop
                if voice.supported && (voice.listening || empty) {
                    Button(action: toggleVoice) {
                        Image(systemName: "mic")
                            .font(.system(size: 18))
                            .foregroundStyle(voice.listening ? Rb.danger : Rb.textSecondary)
                            .frame(width: 44, height: 44)
                            .background(voice.listening ? Rb.dangerTint : .clear, in: Circle())
                            .symbolEffect(.pulse, isActive: voice.listening)
                    }
                    .accessibilityLabel(Text(voice.listening ? "Stop voice input" : "Voice input"))
                }
                Button(action: showStop ? stop : send) {
                    Image(systemName: showStop ? "stop.fill" : "arrow.up")
                        .font(.system(size: showStop ? 14 : 17, weight: .semibold))
                        .foregroundStyle(showStop ? Rb.danger : (empty || sending ? Rb.textMuted : Rb.onInverse))
                        .frame(width: 44, height: 44)
                        .background(showStop ? Rb.dangerTint : (empty || sending ? Rb.raised : Rb.inverse), in: Circle())
                        .contentTransition(.symbolEffect(.replace))
                }
                .disabled(!showStop && (empty || sending))
                .accessibilityLabel(Text(showStop ? "Stop" : "Send"))
                .accessibilityIdentifier(showStop ? "stop" : "send")
            }
            .padding(6)
        }
        .background(Rb.surface, in: RoundedRectangle(cornerRadius: 26, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 26, style: .continuous).strokeBorder(Rb.border))
        .padding(.horizontal, 12)
        .padding(.top, 6)
        .padding(.bottom, 8)
        .background(Rb.page)
        .animation(.snappy, value: showStop)
    }

    private func toggleVoice() {
        if voice.listening {
            voice.stop()
            return
        }
        Task {
            if let error = await voice.start(base: draft, onText: { draft = $0 }) { toast = error }
        }
    }

    private func stop() {
        guard let chatId else { return }
        UIImpactFeedbackGenerator(style: .medium).impactOccurred()
        Task { toast = describeError(await remote.stop(chatId)) }
    }

    private func modeLabel(_ token: String) -> String {
        switch token {
        case "/goal": String(localized: "Goal mode")
        case "/team": String(localized: "Team mode")
        default:
            remote.options?.skills.first { "$" + $0.name == token }?.title ?? token
        }
    }

    @ViewBuilder
    private var settingsSheet: some View {
        if let options = remote.options {
            ChatSettingsSheet(
                options: options,
                model: chatId == nil ? (draftModel ?? options.defaultModel) : state.settings?.model,
                approvalMode: chatId == nil ? (draftApproval ?? options.defaultApprovalMode) : (state.settings?.approvalMode ?? "auto-edit"),
                thinking: state.settings?.thinkingLevel,
                thinkingLevels: state.settings?.thinkingLevels ?? [],
                showProject: chatId == nil,
                project: draftProject,
                context: state.settings?.contextUsage,
                compacting: compacting,
                onModel: { model in
                    guard let chatId else {
                        draftModel = model
                        return
                    }
                    Task {
                        let error = await remote.setSettings(chatId, model: model)
                        toast = error == "busy" ? String(localized: "Running. Switch the model when it finishes") : describeError(error)
                    }
                },
                onThinking: { level in
                    guard let chatId else { return }
                    Task { toast = describeError(await remote.setSettings(chatId, thinkingLevel: level)) }
                },
                onApproval: { mode in
                    guard let chatId else {
                        draftApproval = mode
                        return
                    }
                    Task { toast = describeError(await remote.setSettings(chatId, approvalMode: mode)) }
                },
                onProject: { draftProject = $0 },
                onCompact: chatId != nil && remote.features.contains("compact") && !state.running ? {
                    guard let chatId else { return }
                    compacting = true
                    Task {
                        let error = await remote.compact(chatId)
                        compacting = false
                        toast = switch error {
                        case nil: String(localized: "Compacted")
                        case "too-short", "empty": String(localized: "Too short to compact")
                        case "already-compact": String(localized: "Already compacted")
                        default: describeError(error)
                        }
                    }
                } : nil
            )
            .presentationDetents([.medium, .large])
        }
    }
}

/// Changes whenever a message, a pending card or the live block comes or goes
private struct TurnShape: Equatable {
    var lastMessage: String?
    var messages: Int
    var pending: Int
    var running: Bool

    init(_ state: ChatState) {
        lastMessage = state.messages.last?.id
        messages = state.messages.count
        pending = state.pending.count
        running = state.running
    }
}

enum ChatContentPicker {
    case camera, photos, files
}

struct ViewedImage: Identifiable {
    var chatId: String
    var mediaId: String
    var id: String { chatId + "|" + mediaId }
}

/// What can be done on a message. Nil ones are hidden (host doesn't support it, or the chat is running)
struct MessageActions {
    var copy: (String) -> Void = { _ in }
    var regenerate: ((ChatMessage) -> Void)?
    var edit: ((ChatMessage) -> Void)?
    var openImage: (String, String) -> Void = { _, _ in }
    var openChanges: ([FileChangeRef]) -> Void = { _ in }
    /// Nil when the host doesn't offer outputs (or withholds them on the relay's free tier)
    var downloads: OutputDownloads?
    var openOutput: (OutputRef) -> Void = { _ in }
}

private struct ChangesTarget: Identifiable {
    var changes: [FileChangeRef]
    var id: String { changes.map(\.id).joined(separator: ",") }
}

private struct MessageView: View {
    let message: ChatMessage
    let chatId: String?
    let actions: MessageActions

    var body: some View {
        if message.isUser {
            VStack(alignment: .trailing, spacing: 8) {
                if let chatId, !message.media.isEmpty {
                    MediaStrip(chatId: chatId, media: message.media, onOpen: actions.openImage)
                } else if !message.localImages.isEmpty {
                    LocalImages(images: message.localImages)
                }
                if !message.files.isEmpty {
                    FlowLayout(spacing: 6) {
                        ForEach(Array(message.files.enumerated()), id: \.offset) { _, file in
                            Pill(text: file.name, icon: fileIcon(file.name))
                        }
                    }
                }
                if !message.text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                    Text(message.text)
                        .font(.rbBodyLarge)
                        .foregroundStyle(Rb.text)
                        .lineSpacing(3)
                        .padding(.horizontal, 16)
                        .padding(.vertical, 11)
                        .background(Rb.raised, in: UnevenRoundedRectangle(
                            topLeadingRadius: 20, bottomLeadingRadius: 20, bottomTrailingRadius: 6, topTrailingRadius: 20,
                            style: .continuous
                        ))
                        .contextMenu {
                            Button { actions.copy(message.text) } label: { Label("Copy", systemImage: "doc.on.doc") }
                            if let edit = actions.edit {
                                Button { edit(message) } label: { Label("Edit and resend", systemImage: "pencil") }
                            }
                        }
                }
            }
            .frame(maxWidth: 320, alignment: .trailing)
            .frame(maxWidth: .infinity, alignment: .trailing)
        } else {
            VStack(alignment: .leading, spacing: 0) {
                if !message.timeline.isEmpty {
                    ReplyTimeline(items: message.timeline)
                } else {
                    ToolRow(tools: message.tools).padding(.bottom, message.tools.isEmpty ? 0 : 10)
                    if !message.text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                        MarkdownView(message.text)
                    }
                }
                if let chatId, !message.media.isEmpty {
                    MediaStrip(chatId: chatId, media: message.media, onOpen: actions.openImage).padding(.top, 12)
                }
                if chatId != nil, !message.changes.isEmpty {
                    ChangesSummary(changes: message.changes) { actions.openChanges(message.changes) }.padding(.top, 12)
                }
                if let downloads = actions.downloads, !message.outputs.isEmpty {
                    OutputList(outputs: message.outputs, downloads: downloads, onOpen: actions.openOutput).padding(.top, 12)
                }
                switch message.outcome {
                case "stopped": Pill(text: String(localized: "Stopped")).padding(.top, 8)
                case "error": Pill(text: String(localized: "Failed"), tint: Rb.danger, background: Rb.dangerTint).padding(.top, 8)
                default: EmptyView()
                }
                if !message.text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                    HStack(spacing: 0) {
                        SmallAction(icon: "doc.on.doc", label: "Copy") { actions.copy(message.text) }
                        if let regenerate = actions.regenerate, !message.id.hasPrefix(livePrefix) {
                            SmallAction(icon: "arrow.clockwise", label: "Regenerate") { regenerate(message) }
                        }
                    }
                    .padding(.top, 4)
                    .padding(.leading, -8)
                }
            }
        }
    }
}

private struct SmallAction: View {
    let icon: String
    let label: LocalizedStringKey
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Image(systemName: icon)
                .font(.system(size: 14))
                .foregroundStyle(Rb.textMuted)
                .frame(width: 36, height: 36)
        }
        .accessibilityLabel(Text(label))
    }
}

/// Tool pills; the same tool called several times in a row becomes "name ×3"
private struct ToolRow: View {
    let tools: [String]

    var body: some View {
        if !tools.isEmpty {
            FlowLayout(spacing: 6) {
                ForEach(Array(grouped.enumerated()), id: \.offset) { _, entry in
                    Pill(text: entry.1 > 1 ? "\(entry.0) ×\(entry.1)" : entry.0, icon: "bolt")
                }
            }
        }
    }

    private var grouped: [(String, Int)] {
        var out: [(String, Int)] = []
        for name in tools {
            if let last = out.last, last.0 == name {
                out[out.count - 1].1 += 1
            } else {
                out.append((name, 1))
            }
        }
        return out
    }
}

/// A reply drawn in order: adjacent tools share a row, text is Markdown, steers are outlined bubbles on the right
private struct ReplyTimeline: View {
    let items: [TimelineItem]

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            ForEach(Array(groups.enumerated()), id: \.offset) { _, group in
                switch group.first?.kind {
                case "tool":
                    ToolRow(tools: group.map { $0.name ?? "" })
                case "steer":
                    Text(group.first?.text ?? "")
                        .font(.rbBody)
                        .foregroundStyle(Rb.textSecondary)
                        .padding(.horizontal, 14)
                        .padding(.vertical, 9)
                        .overlay(UnevenRoundedRectangle(
                            topLeadingRadius: 18, bottomLeadingRadius: 18, bottomTrailingRadius: 6, topTrailingRadius: 18,
                            style: .continuous
                        ).strokeBorder(Rb.border))
                        .frame(maxWidth: 300, alignment: .trailing)
                        .frame(maxWidth: .infinity, alignment: .trailing)
                default:
                    MarkdownView(group.first?.text ?? "")
                }
            }
        }
    }

    private var groups: [[TimelineItem]] {
        var out: [[TimelineItem]] = []
        for item in items {
            if item.kind == "tool", let last = out.last, last.first?.kind == "tool" {
                out[out.count - 1].append(item)
            } else {
                out.append([item])
            }
        }
        return out
    }
}

private struct LiveBlock: View {
    let parts: [TimelineItem]
    var team: RemoteTeam?
    var feed: [TeamLine] = []

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            if !parts.isEmpty {
                ReplyTimeline(items: parts)
            }
            // A team at work: what each member is doing says more than "Thinking"
            if let team, !feed.isEmpty || team.members.contains(where: { $0.status == "working" }) {
                TeamLiveFeed(team: team, feed: feed)
            } else if parts.last?.kind != "text" {
                HStack(spacing: 10) {
                    BrandMark(size: 16, breathe: true)
                    if parts.last?.kind == "tool", let name = parts.last?.name {
                        Text("Running \(name)").font(.rbBody).foregroundStyle(Rb.textMuted)
                    } else {
                        Text("Thinking").font(.rbBody).foregroundStyle(Rb.textMuted)
                    }
                }
            }
        }
    }
}

private struct CardFrame<Content: View>: View {
    var accent: Color
    @ViewBuilder var content: Content

    var body: some View {
        VStack(alignment: .leading, spacing: 0) { content }
            .padding(18)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(Rb.surface, in: RoundedRectangle(cornerRadius: 20, style: .continuous))
            .overlay(RoundedRectangle(cornerRadius: 20, style: .continuous).strokeBorder(accent.opacity(0.45)))
    }
}

private struct ApprovalCard: View {
    let event: RunEvent
    let canOperate: Bool
    let onVerdict: (String) -> Void
    @State private var busy = false

    var body: some View {
        CardFrame(accent: Rb.warning) {
            HStack(spacing: 8) {
                Pill(text: String(localized: "Approval needed"), tint: Rb.warning, background: Rb.warningTint)
                if let risk = event.risk, !risk.isEmpty { Pill(text: risk) }
            }
            Text(event.toolName ?? "")
                .font(.rbTitleMedium)
                .foregroundStyle(Rb.text)
                .padding(.top, 12)
            if canOperate {
                HStack(spacing: 10) {
                    Button {
                        busy = true
                        onVerdict("approve")
                    } label: { Label("Approve", systemImage: "checkmark") }
                        .buttonStyle(RbButtonStyle(kind: .primary))
                    Button("Reject") {
                        busy = true
                        onVerdict("reject")
                    }
                    .buttonStyle(RbButtonStyle(kind: .danger))
                }
                .disabled(busy)
                .padding(.top, 16)
                if event.allowAlways {
                    Button("Approve for this chat") {
                        busy = true
                        onVerdict("always")
                    }
                    .buttonStyle(RbButtonStyle(kind: .ghost))
                    .disabled(busy)
                    .padding(.top, 4)
                }
            }
        }
    }
}

private struct QuestionCard: View {
    let event: RunEvent
    let canOperate: Bool
    let onAnswer: (String, [String]?) -> Void
    @State private var picked: [Set<String>] = []
    @State private var busy = false

    var body: some View {
        CardFrame(accent: Rb.text) {
            Pill(text: String(localized: "Question"))
            ForEach(Array(event.questions.enumerated()), id: \.offset) { index, question in
                Text(question.question)
                    .font(.rbTitleMedium)
                    .foregroundStyle(Rb.text)
                    .padding(.top, 14)
                FlowLayout(spacing: 8) {
                    ForEach(question.options, id: \.self) { option in
                        let selected = chosen(index).contains(option.label)
                        Button { toggle(index, option.label, multi: question.multiSelect) } label: {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(option.label)
                                    .font(.rbLabelLarge)
                                    .foregroundStyle(selected ? Rb.onInverse : Rb.text)
                                if !option.description.isEmpty {
                                    Text(option.description)
                                        .font(.rbBodySmall)
                                        .foregroundStyle(selected ? Rb.onInverse.opacity(0.7) : Rb.textMuted)
                                        .lineLimit(2)
                                        .multilineTextAlignment(.leading)
                                }
                            }
                            .padding(.horizontal, 14)
                            .padding(.vertical, 10)
                            .background(selected ? Rb.inverse : Rb.raised, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                            .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).strokeBorder(selected ? Rb.inverse : Rb.border))
                        }
                        .buttonStyle(.plain)
                        .disabled(!canOperate || busy)
                    }
                }
                .padding(.top, 10)
            }
            if canOperate {
                HStack(spacing: 10) {
                    Button("Submit") {
                        busy = true
                        onAnswer("accept", event.questions.indices.map { chosen($0).sorted().joined(separator: "、") })
                    }
                    .buttonStyle(RbButtonStyle(kind: .primary))
                    .disabled(busy || !picked.contains { !$0.isEmpty })
                    Button("Skip") {
                        busy = true
                        onAnswer("decline", nil)
                    }
                    .buttonStyle(RbButtonStyle(kind: .secondary))
                    .disabled(busy)
                }
                .padding(.top, 16)
            }
        }
        .onAppear {
            if picked.count != event.questions.count { picked = Array(repeating: [], count: event.questions.count) }
        }
    }

    private func chosen(_ index: Int) -> Set<String> {
        index < picked.count ? picked[index] : []
    }

    private func toggle(_ index: Int, _ label: String, multi: Bool) {
        guard index < picked.count else { return }
        if multi {
            if picked[index].contains(label) { picked[index].remove(label) } else { picked[index].insert(label) }
        } else {
            picked[index] = picked[index].contains(label) ? [] : [label]
        }
    }
}

private struct MediaStrip: View {
    let chatId: String
    let media: [MediaRef]
    let onOpen: (String, String) -> Void

    var body: some View {
        // One or two fit without scrolling, and then line up with the bubble on a user message
        if media.count <= 2 {
            row
        } else {
            ScrollView(.horizontal, showsIndicators: false) { row }
        }
    }

    private var row: some View {
        HStack(spacing: 8) {
            ForEach(media, id: \.id) { item in
                Thumbnail(chatId: chatId, mediaId: item.id)
                    .onTapGesture { onOpen(chatId, item.id) }
            }
        }
    }
}

private struct Thumbnail: View {
    @EnvironmentObject private var remote: Remote
    let chatId: String
    let mediaId: String
    @State private var image: UIImage?

    var body: some View {
        ZStack {
            Rb.raised
            if let image {
                Image(uiImage: image).resizable().scaledToFill()
            } else {
                Image(systemName: "photo").foregroundStyle(Rb.textMuted)
            }
        }
        .frame(width: 140, height: 140)
        .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
        .accessibilityLabel(Text("Image"))
        .task(id: mediaId) { image = await remote.image(chatId, mediaId: mediaId, full: false) }
    }
}

private struct ImageViewer: View {
    @EnvironmentObject private var remote: Remote
    let chatId: String
    let mediaId: String
    let onClose: () -> Void
    @State private var image: UIImage?
    @State private var scale: CGFloat = 1
    @State private var lastScale: CGFloat = 1
    @State private var sharing: SharedFile?
    @State private var preparing = false
    @State private var error: String?

    var body: some View {
        ZStack(alignment: .topTrailing) {
            Color.black.ignoresSafeArea()
            if let image {
                Image(uiImage: image)
                    .resizable()
                    .scaledToFit()
                    .scaleEffect(scale)
                    .gesture(MagnifyGesture()
                        .onChanged { scale = max(1, lastScale * $0.magnification) }
                        .onEnded { _ in lastScale = scale })
                    .onTapGesture(count: 2) {
                        withAnimation(.snappy) { scale = scale > 1 ? 1 : 2.5 }
                        lastScale = scale
                    }
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else {
                ProgressView().tint(.white).frame(maxWidth: .infinity, maxHeight: .infinity)
            }
            HStack(spacing: 12) {
                if image != nil {
                    Button(action: share) {
                        Group {
                            if preparing {
                                ProgressView().tint(.white)
                            } else {
                                Image(systemName: "square.and.arrow.up").font(.system(size: 16, weight: .semibold))
                            }
                        }
                        .foregroundStyle(.white)
                        .frame(width: 44, height: 44)
                        .background(.white.opacity(0.15), in: Circle())
                    }
                    .disabled(preparing)
                    .accessibilityLabel(Text("Share"))
                }
                Button(action: onClose) {
                    Image(systemName: "xmark")
                        .font(.system(size: 16, weight: .semibold))
                        .foregroundStyle(.white)
                        .frame(width: 44, height: 44)
                        .background(.white.opacity(0.15), in: Circle())
                }
                .accessibilityLabel(Text("Close"))
            }
            .padding(16)
        }
        .toast($error)
        .sheet(item: $sharing) { file in ActivityView(items: [file.url]).ignoresSafeArea() }
        .task {
            image = await remote.image(chatId, mediaId: mediaId, full: false)
            if let full = await remote.image(chatId, mediaId: mediaId, full: true) { image = full }
        }
    }

    /// Shares the original file from the computer (Save Image puts it in Photos)
    private func share() {
        preparing = true
        Task {
            defer { preparing = false }
            do {
                sharing = SharedFile(url: try await remote.originalImage(chatId, mediaId: mediaId))
            } catch let failure as RemoteError where failure.status == 402 {
                error = String(localized: "Saving originals over the relay needs a Box Plan subscription")
            } catch {
                self.error = String(localized: "Couldn't save")
            }
        }
    }
}

private struct SharedFile: Identifiable {
    var url: URL
    var id: URL { url }
}

struct ActivityView: UIViewControllerRepresentable {
    let items: [Any]

    func makeUIViewController(context: Context) -> UIActivityViewController {
        UIActivityViewController(activityItems: items, applicationActivities: nil)
    }

    func updateUIViewController(_ controller: UIActivityViewController, context: Context) {}
}

/// Goal mode, team mode and skills; picking one adds it in front of the message
private struct InsertSheet: View {
    let skills: [SkillRef]
    let canAttach: Bool
    let onPick: (ChatContentPicker) -> Void
    let onInsert: (String) -> Void
    @State private var query = ""

    private var shown: [SkillRef] {
        let q = query.trimmingCharacters(in: .whitespaces)
        guard !q.isEmpty else { return skills }
        return skills.filter { $0.title.localizedCaseInsensitiveContains(q) || $0.name.localizedCaseInsensitiveContains(q) }
    }

    var body: some View {
        NavigationStack {
            List {
                if canAttach {
                    Section {
                        HStack(spacing: 10) {
                            AttachTile(icon: "camera", label: "Camera") { onPick(.camera) }
                            AttachTile(icon: "photo.on.rectangle", label: "Photos") { onPick(.photos) }
                            AttachTile(icon: "folder", label: "Files") { onPick(.files) }
                        }
                        .listRowInsets(EdgeInsets())
                        .listRowBackground(Color.clear)
                    }
                }
                Section {
                    Button { onInsert("/goal") } label: { Label("Goal mode", systemImage: "target") }
                    Button { onInsert("/team") } label: { Label("Team mode", systemImage: "person.3") }
                }
                if !skills.isEmpty {
                    Section("Skills") {
                        ForEach(shown) { skill in
                            Button { onInsert("$" + skill.name) } label: {
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(skill.title).font(.rbBodyLarge).foregroundStyle(Rb.text)
                                    if !skill.description.isEmpty {
                                        Text(skill.description).font(.rbBodySmall).foregroundStyle(Rb.textMuted).lineLimit(2)
                                    }
                                }
                            }
                        }
                        if shown.isEmpty {
                            Text("No matching skills").foregroundStyle(Rb.textMuted)
                        }
                    }
                }
            }
            .foregroundStyle(Rb.text)
            .searchable(text: $query, placement: .navigationBarDrawer(displayMode: .always), prompt: Text("Search skills"))
            .navigationBarTitleDisplayMode(.inline)
        }
    }
}

private struct EditSheet: View {
    let initial: String
    let onSend: (String) -> Void
    @State private var text = ""
    @Environment(\.dismiss) private var dismiss
    @FocusState private var focused: Bool

    var body: some View {
        NavigationStack {
            TextEditor(text: $text)
                .font(.rbBodyLarge)
                .focused($focused)
                .scrollContentBackground(.hidden)
                .padding(12)
                .background(Rb.page)
                .navigationTitle("Edit message")
                .navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) {
                        Button("Cancel") { dismiss() }
                    }
                    ToolbarItem(placement: .confirmationAction) {
                        Button("Send") { onSend(text.trimmingCharacters(in: .whitespacesAndNewlines)) }
                            .disabled(text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                    }
                }
        }
        .onAppear {
            text = initial
            focused = true
        }
        .presentationDetents([.medium, .large])
    }
}

private struct AttachTile: View {
    let icon: String
    let label: LocalizedStringKey
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            VStack(spacing: 8) {
                Image(systemName: icon).font(.system(size: 20))
                Text(label).font(.rbLabel)
            }
            .foregroundStyle(Rb.text)
            .frame(maxWidth: .infinity, minHeight: 76)
            .background(Rb.raised, in: RoundedRectangle(cornerRadius: 18, style: .continuous))
        }
        .buttonStyle(.plain)
    }
}
