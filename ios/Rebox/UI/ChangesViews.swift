import SwiftUI

/// "3 files changed +12 −2" under a reply; tap to see each file's diff
struct ChangesSummary: View {
    let changes: [FileChangeRef]
    let onOpen: () -> Void

    var body: some View {
        let added = changes.map(\.added).filter { $0 > 0 }.reduce(0, +)
        let removed = changes.map(\.removed).filter { $0 > 0 }.reduce(0, +)
        Button(action: onOpen) {
            HStack(spacing: 8) {
                Image(systemName: "doc").font(.system(size: 13)).foregroundStyle(Rb.textSecondary)
                Text("\(changes.count) files changed").font(.rbLabelLarge).foregroundStyle(Rb.text)
                if added > 0 { Text("+\(added)").font(.rbLabelLarge).foregroundStyle(Rb.success) }
                if removed > 0 { Text("−\(removed)").font(.rbLabelLarge).foregroundStyle(Rb.danger) }
                Image(systemName: "chevron.right").font(.system(size: 11, weight: .semibold)).foregroundStyle(Rb.textMuted)
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 9)
            .background(Rb.surface, in: Capsule())
        }
        .buttonStyle(.plain)
        .accessibilityIdentifier("changes")
    }
}

struct ChangesSheet: View {
    let chatId: String
    let changes: [FileChangeRef]

    var body: some View {
        NavigationStack {
            List(changes, id: \.id) { change in
                NavigationLink {
                    DiffView(chatId: chatId, change: change)
                } label: {
                    HStack(spacing: 10) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(fileName(change.path)).font(.rbTitleMedium).foregroundStyle(Rb.text)
                            Text(change.path)
                                .font(.rbBodySmall)
                                .foregroundStyle(Rb.textMuted)
                                .lineLimit(1)
                                .truncationMode(.head)
                        }
                        Spacer(minLength: 8)
                        if change.created { Pill(text: String(localized: "New")) }
                        if change.added > 0 { Text("+\(change.added)").font(.rbLabel).foregroundStyle(Rb.success) }
                        if change.removed > 0 { Text("−\(change.removed)").font(.rbLabel).foregroundStyle(Rb.danger) }
                    }
                }
            }
            .listStyle(.plain)
            .navigationTitle(Text("\(changes.count) files changed"))
            .navigationBarTitleDisplayMode(.inline)
        }
    }
}

private struct DiffView: View {
    @EnvironmentObject private var remote: Remote
    let chatId: String
    let change: FileChangeRef
    @State private var diff: FileDiff?
    @State private var failed = false

    var body: some View {
        GeometryReader { geometry in
        ScrollView([.vertical, .horizontal]) {
            if let diff {
                LazyVStack(alignment: .leading, spacing: 0) {
                    ForEach(Array(diff.lines.enumerated()), id: \.offset) { _, line in
                        DiffRow(line: line)
                    }
                    if diff.truncated {
                        Text("Too long to show in full")
                            .font(.rbBodySmall)
                            .foregroundStyle(Rb.textMuted)
                            .padding(16)
                    }
                }
                .padding(.vertical, 8)
                // Row tints run the full width even when the lines are short
                .frame(minWidth: geometry.size.width, alignment: .leading)
            } else if failed {
                Text("Can't reach the computer").font(.rbBody).foregroundStyle(Rb.textMuted).padding(24)
            } else {
                ProgressView().padding(48)
            }
        }
        }
        .background(Rb.page)
        .navigationTitle(fileName(change.path))
        .navigationBarTitleDisplayMode(.inline)
        .task {
            do {
                diff = try await remote.diff(chatId, changeId: change.id)
            } catch {
                failed = true
            }
        }
    }
}

private struct DiffRow: View {
    let line: DiffLine

    var body: some View {
        if line.kind == "gap" {
            Text("\(line.count) unchanged lines")
                .font(.rbBodySmall)
                .foregroundStyle(Rb.textMuted)
                .padding(.horizontal, 16)
                .padding(.vertical, 6)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(Rb.raised)
        } else {
            HStack(alignment: .top, spacing: 8) {
                Text(number)
                    .font(.system(size: 11, design: .monospaced))
                    .foregroundStyle(Rb.textMuted)
                    .frame(width: 36, alignment: .trailing)
                Text(sign)
                    .font(.rbCode)
                    .foregroundStyle(tint)
                Text(line.text ?? "")
                    .font(.rbCode)
                    .foregroundStyle(Rb.text)
                    .fixedSize(horizontal: true, vertical: false)
            }
            .padding(.horizontal, 8)
            .padding(.vertical, 1)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(background)
        }
    }

    private var number: String {
        (line.kind == "remove" ? line.oldLine : line.newLine ?? line.oldLine).map(String.init) ?? ""
    }

    private var sign: String {
        switch line.kind {
        case "add": "+"
        case "remove": "−"
        default: " "
        }
    }

    private var tint: Color {
        line.kind == "add" ? Rb.success : line.kind == "remove" ? Rb.danger : Rb.textMuted
    }

    private var background: Color {
        line.kind == "add" ? Rb.successTint : line.kind == "remove" ? Rb.dangerTint : .clear
    }
}

/// `/goal`'s objective under the title, with whether it's met
struct GoalStrip: View {
    let goal: GoalState

    var body: some View {
        HStack(spacing: 10) {
            Image(systemName: "target").font(.system(size: 14)).foregroundStyle(Rb.textSecondary)
            Text(goal.objective)
                .font(.rbBody)
                .foregroundStyle(Rb.text)
                .lineLimit(1)
            Spacer(minLength: 8)
            if goal.settled {
                Pill(text: String(localized: "Done"), tint: Rb.success, background: Rb.successTint)
            } else {
                Pill(text: String(localized: "In progress"), background: Rb.surface)
            }
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 8)
        .background(Rb.raised, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
        .padding(.horizontal, 12)
        .padding(.vertical, 6)
    }
}

/// The last part of a path on the computer, which may use `\` (Windows) or `/`
func fileName(_ path: String) -> String {
    path.split(whereSeparator: { $0 == "/" || $0 == "\\" }).last.map(String.init) ?? path
}
