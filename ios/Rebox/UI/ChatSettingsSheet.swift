import SwiftUI

/// Model, thinking level and approval level for a chat; for a new chat also the project.
struct ChatSettingsSheet: View {
    let options: RemoteOptions
    let model: ModelRef?
    let approvalMode: String
    let thinking: String?
    let thinkingLevels: [String]
    let showProject: Bool
    let project: ProjectRef?
    let context: ContextUsage?
    let compacting: Bool
    let onModel: (ModelRef) -> Void
    let onThinking: (String) -> Void
    let onApproval: (String) -> Void
    let onProject: (ProjectRef?) -> Void
    let onCompact: (() -> Void)?

    @State private var confirmYolo = false

    var body: some View {
        NavigationStack {
            List {
                if let context {
                    Section("Context") {
                        HStack(spacing: 12) {
                            VStack(alignment: .leading, spacing: 6) {
                                ProgressView(value: context.fraction).tint(Rb.text)
                                Text("\(tokens(context.tokens)) / \(tokens(context.contextWindow))")
                                    .font(.rbBodySmall)
                                    .foregroundStyle(Rb.textMuted)
                            }
                            if let onCompact {
                                Button(action: onCompact) {
                                    if compacting { ProgressView() } else { Text("Compact") }
                                }
                                .buttonStyle(.bordered)
                                .disabled(compacting)
                            }
                        }
                    }
                }
                if !options.models.isEmpty {
                    Section("Model") {
                        ForEach(options.models) { option in
                            Row(selected: option.ref == model) {
                                onModel(option.ref)
                            } label: {
                                HStack(spacing: 8) {
                                    Text(option.name).foregroundStyle(Rb.text)
                                    if let badge = option.badge { Pill(text: badge) }
                                    Spacer(minLength: 0)
                                    Text(option.providerName).font(.rbBodySmall).foregroundStyle(Rb.textMuted)
                                }
                            }
                        }
                    }
                }
                if let thinking, thinkingLevels.count > 1 {
                    Section("Thinking level") {
                        ForEach(thinkingLevels, id: \.self) { level in
                            Row(selected: level == thinking) { onThinking(level) } label: {
                                Text(thinkingLabel(level)).foregroundStyle(Rb.text)
                            }
                        }
                    }
                }
                Section("Approval") {
                    ForEach(options.approvalModes, id: \.self) { mode in
                        Row(selected: mode == approvalMode) {
                            if mode == "yolo" && approvalMode != "yolo" { confirmYolo = true } else { onApproval(mode) }
                        } label: {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(approvalLabel(mode).0).foregroundStyle(Rb.text)
                                if let detail = approvalLabel(mode).1 {
                                    Text(detail).font(.rbBodySmall).foregroundStyle(Rb.textMuted)
                                }
                            }
                        }
                    }
                }
                if showProject && !options.projects.isEmpty {
                    Section("Project") {
                        Row(selected: project == nil) { onProject(nil) } label: {
                            Text("No project").foregroundStyle(Rb.text)
                        }
                        ForEach(options.projects) { option in
                            Row(selected: project == option.ref) { onProject(option.ref) } label: {
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(option.name).foregroundStyle(Rb.text)
                                    if let path = option.path {
                                        Text(path).font(.rbBodySmall).foregroundStyle(Rb.textMuted).lineLimit(1).truncationMode(.middle)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            .navigationTitle("Chat settings")
            .navigationBarTitleDisplayMode(.inline)
        }
        .alert("Turn on full access?", isPresented: $confirmYolo) {
            Button("Cancel", role: .cancel) {}
            Button("Turn on", role: .destructive) { onApproval("yolo") }
        } message: {
            Text("The agent on your computer will change projects and local files without asking.")
        }
    }

    private func tokens(_ value: Int64) -> String {
        value >= 1000 ? "\(value / 1000)k" : "\(value)"
    }

    private func thinkingLabel(_ level: String) -> String {
        switch level {
        case "auto": String(localized: "Auto")
        case "off": String(localized: "Off")
        case "minimal": String(localized: "Minimal")
        case "low": String(localized: "Low")
        case "medium": String(localized: "Medium")
        case "high": String(localized: "High")
        case "xhigh": String(localized: "Extra high")
        case "max": String(localized: "Max")
        default: level
        }
    }

    private func approvalLabel(_ mode: String) -> (String, String?) {
        switch mode {
        case "read-only": (String(localized: "Read only"), String(localized: "Looks, never changes anything"))
        case "ask": (String(localized: "Ask first"), String(localized: "Asks before every change"))
        case "auto-edit": (String(localized: "Auto-approve"), String(localized: "Asks only for risky steps"))
        case "yolo": (String(localized: "Full access"), String(localized: "Never asks"))
        default: (mode, nil)
        }
    }
}

private struct Row<Label: View>: View {
    let selected: Bool
    let action: () -> Void
    @ViewBuilder let label: Label

    var body: some View {
        Button(action: action) {
            HStack {
                label
                Spacer(minLength: 8)
                if selected {
                    Image(systemName: "checkmark").font(.system(size: 14, weight: .semibold)).foregroundStyle(Rb.text)
                }
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }
}
