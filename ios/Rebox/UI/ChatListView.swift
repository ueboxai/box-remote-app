import SwiftUI

struct ProjectGroup: Equatable {
    var name: String
    var chats: [ChatSummary]
    var running: Bool { chats.contains { $0.running } }
}

/// Grouped like the desktop sidebar: pinned, by project, then chats without a project.
/// Projects are ordered by their newest chat.
struct ChatGroups {
    var pinned: [ChatSummary]
    var projects: [ProjectGroup]
    var rest: [ChatSummary]

    init(_ chats: [ChatSummary]) {
        pinned = chats.filter(\.pinned)
        let unpinned = chats.filter { !$0.pinned }
        var order: [String] = []
        var byName: [String: [ChatSummary]] = [:]
        for chat in unpinned {
            guard let name = chat.project?.trimmingCharacters(in: .whitespaces), !name.isEmpty else { continue }
            if byName[name] == nil { order.append(name) }
            byName[name, default: []].append(chat)
        }
        projects = order
            .map { ProjectGroup(name: $0, chats: byName[$0]!.sorted { $0.updatedAt > $1.updatedAt }) }
            .sorted { ($0.chats.first?.updatedAt ?? 0) > ($1.chats.first?.updatedAt ?? 0) }
        rest = unpinned.filter { ($0.project ?? "").trimmingCharacters(in: .whitespaces).isEmpty }
    }
}

struct ChatListView: View {
    @EnvironmentObject private var remote: Remote
    @EnvironmentObject private var store: HostStore
    @Binding var path: [Screen]

    @State private var query = ""
    @State private var link: LinkState = .idle
    @State private var expanded: Set<String> = []
    @State private var allProjects = false
    @State private var renaming: ChatSummary?
    @State private var renameText = ""
    @State private var deleting: ChatSummary?
    @State private var archived: ChatSummary?

    /// Projects shown before "Show more"
    private let projectsShown = 5

    private var canManage: Bool { remote.host?.canOperate == true && remote.features.contains("manage") }

    private var visible: [ChatSummary] {
        let q = query.trimmingCharacters(in: .whitespaces)
        guard !q.isEmpty else { return remote.chats }
        return remote.chats.filter { chat in
            [chat.title, chat.preview, chat.project].compactMap { $0 }.contains { $0.localizedCaseInsensitiveContains(q) }
        }
    }

    var body: some View {
        List {
            Section {
                HostSwitcher(link: link)
                    .listRowInsets(EdgeInsets(top: 0, leading: 20, bottom: 0, trailing: 20))
                    .listRowSeparator(.hidden)
                    .listRowBackground(Rb.page)
                if link == .unauthorized {
                    Button { path.append(.pair) } label: {
                        HStack {
                            Text("This device was removed on the computer. Pair again")
                                .font(.rbBody)
                                .foregroundStyle(Rb.danger)
                            Spacer()
                            Image(systemName: "chevron.right").foregroundStyle(Rb.danger)
                        }
                        .padding(16)
                        .background(Rb.dangerTint, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                    }
                    .buttonStyle(.plain)
                    .listRowInsets(EdgeInsets(top: 0, leading: 20, bottom: 0, trailing: 20))
                    .listRowSeparator(.hidden)
                    .listRowBackground(Rb.page)
                }
            }
            if visible.isEmpty && !remote.chatsLoading {
                Text(query.isEmpty ? "No chats yet" : "No matching chats")
                    .font(.rbBody)
                    .foregroundStyle(Rb.textMuted)
                    .listRowInsets(EdgeInsets(top: 0, leading: 20, bottom: 0, trailing: 20))
                    .listRowSeparator(.hidden)
                    .listRowBackground(Rb.page)
            }
            let groups = query.isEmpty ? ChatGroups(visible) : nil
            if let groups, !groups.projects.isEmpty {
                rows(groups.pinned, showProject: true)
                Section {
                    let shown = allProjects ? groups.projects : Array(groups.projects.prefix(projectsShown))
                    ForEach(shown, id: \.name) { group in
                        let open = expanded.contains(group.name)
                        ProjectHeader(group: group, open: open) {
                            withAnimation(.snappy) {
                                if open { expanded.remove(group.name) } else { expanded.insert(group.name) }
                            }
                        }
                        if open {
                            rows(group.chats, showProject: false, indent: true)
                        }
                    }
                    if shown.count < groups.projects.count {
                        Button("Show more") { withAnimation { allProjects = true } }
                            .font(.rbLabelLarge)
                            .foregroundStyle(Rb.textSecondary)
                            .padding(.leading, 28)
                            .padding(.vertical, 12)
                            .listRowInsets(EdgeInsets(top: 0, leading: 20, bottom: 0, trailing: 20))
                    .listRowSeparator(.hidden)
                            .listRowBackground(Rb.page)
                    }
                } header: {
                    SectionLabel("Project")
                }
                if !groups.rest.isEmpty {
                    Section {
                        rows(groups.rest, showProject: true)
                    } header: {
                        SectionLabel("Chats")
                    }
                }
            } else {
                rows(visible, showProject: true)
            }
            Color.clear.frame(height: 80)
                .listRowInsets(EdgeInsets(top: 0, leading: 20, bottom: 0, trailing: 20))
                    .listRowSeparator(.hidden)
                .listRowBackground(Rb.page)
        }
        .listStyle(.plain)
        .scrollContentBackground(.hidden)
        .background(Rb.page)
        .environment(\.defaultMinListRowHeight, 0)
        .navigationTitle("Chats")
        .searchable(text: $query, prompt: Text("Search chats"))
        .refreshable { remote.refreshChats() }
        .toolbar {
            ToolbarItem(placement: .topBarLeading) {
                BrandMark(size: 20)
            }
            ToolbarItem(placement: .topBarTrailing) {
                Button { path.append(.settings) } label: {
                    Image(systemName: "slider.horizontal.3")
                }
                .accessibilityLabel(Text("Settings"))
            }
        }
        .overlay(alignment: .bottomTrailing) {
            if remote.host?.canOperate == true && link != .unauthorized {
                Button { path.append(.newChat) } label: {
                    Label("New chat", systemImage: "plus")
                        .font(.rbLabelLarge)
                        .foregroundStyle(Rb.onInverse)
                        .padding(.horizontal, 20)
                        .padding(.vertical, 16)
                        .background(Rb.inverse, in: RoundedRectangle(cornerRadius: 20, style: .continuous))
                        .shadow(color: .black.opacity(0.2), radius: 16, y: 6)
                }
                .accessibilityIdentifier("newChat")
                .padding(20)
            }
        }
        .overlay(alignment: .bottomLeading) {
            if let chat = archived {
                HStack(spacing: 8) {
                    Text("Archived").font(.rbBody).foregroundStyle(Rb.onInverse)
                    Button("Undo") {
                        archived = nil
                        Task { _ = await remote.unarchive(chat) }
                    }
                    .font(.rbLabelLarge)
                    .foregroundStyle(Rb.onInverse)
                }
                .padding(.leading, 16)
                .padding(.trailing, 12)
                .padding(.vertical, 12)
                .background(Rb.inverse, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                .padding(.leading, 16)
                .padding(.bottom, 24)
                .transition(.move(edge: .bottom).combined(with: .opacity))
                .task(id: chat.id) {
                    try? await Task.sleep(for: .seconds(4))
                    withAnimation { archived = nil }
                }
            }
        }
        .animation(.snappy, value: archived?.id)
        .modifier(SettledLink(link: remote.link, shown: $link))
        .onAppear { remote.refreshChats() }
        .alert("Rename", isPresented: Binding(get: { renaming != nil }, set: { if !$0 { renaming = nil } })) {
            TextField("", text: $renameText)
            Button("Cancel", role: .cancel) { renaming = nil }
            Button("Save") {
                let title = renameText.trimmingCharacters(in: .whitespaces)
                if let chat = renaming, !title.isEmpty { Task { _ = await remote.rename(chat.id, title: title) } }
                renaming = nil
            }
        }
        .alert("Delete this chat?", isPresented: Binding(get: { deleting != nil }, set: { if !$0 { deleting = nil } })) {
            Button("Cancel", role: .cancel) { deleting = nil }
            Button("Delete", role: .destructive) {
                if let chat = deleting { Task { _ = await remote.delete(chat.id) } }
                deleting = nil
            }
        } message: {
            Text(deleting?.title ?? "")
        }
    }

    @ViewBuilder
    private func rows(_ list: [ChatSummary], showProject: Bool, indent: Bool = false) -> some View {
        ForEach(list) { chat in
            Button { path.append(.chat(chat.id)) } label: {
                ChatRow(chat: chat, showProject: showProject)
                    .padding(.leading, indent ? 28 : 0)
            }
            .buttonStyle(.plain)
            .accessibilityIdentifier("chatRow")
            .listRowInsets(EdgeInsets(top: 0, leading: 20, bottom: 0, trailing: 20))
                    .listRowSeparator(.hidden)
            .listRowBackground(Rb.page)
            .swipeActions(edge: .trailing, allowsFullSwipe: true) {
                if canManage {
                    Button { archive(chat) } label: { Label("Archive", systemImage: "archivebox") }
                        .tint(Rb.textMuted)
                }
            }
            .contextMenu {
                if canManage {
                    Button {
                        renameText = chat.title
                        renaming = chat
                    } label: { Label("Rename", systemImage: "pencil") }
                    Button {
                        Task { _ = await remote.pin(chat.id, pinned: !chat.pinned) }
                    } label: {
                        Label(chat.pinned ? "Unpin" : "Pin", systemImage: chat.pinned ? "pin.slash" : "pin")
                    }
                    Button { archive(chat) } label: { Label("Archive", systemImage: "archivebox") }
                    Button(role: .destructive) { deleting = chat } label: { Label("Delete", systemImage: "trash") }
                }
            }
        }
    }

    private func archive(_ chat: ChatSummary) {
        UINotificationFeedbackGenerator().notificationOccurred(.success)
        archived = chat
        remote.archive(chat.id)
    }
}

private struct SectionLabel: View {
    let text: LocalizedStringKey

    init(_ text: LocalizedStringKey) {
        self.text = text
    }

    var body: some View {
        Text(text)
            .font(.rbLabel)
            .foregroundStyle(Rb.textMuted)
            .textCase(nil)
    }
}

private struct ProjectHeader: View {
    let group: ProjectGroup
    let open: Bool
    let toggle: () -> Void

    var body: some View {
        Button(action: toggle) {
            HStack(spacing: 10) {
                Image(systemName: "folder")
                    .font(.system(size: 15))
                    .foregroundStyle(Rb.textSecondary)
                    .frame(width: 18)
                Text(group.name)
                    .font(.rbTitleMedium)
                    .foregroundStyle(Rb.text)
                    .lineLimit(1)
                if group.running && !open {
                    PulseDot(color: Rb.success, pulsing: true)
                }
                Spacer(minLength: 8)
                Image(systemName: "chevron.down")
                    .font(.system(size: 13, weight: .semibold))
                    .foregroundStyle(Rb.textMuted)
                    .rotationEffect(.degrees(open ? 0 : -90))
            }
            .padding(.vertical, 12)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityIdentifier("projectRow")
        .listRowInsets(EdgeInsets(top: 0, leading: 20, bottom: 0, trailing: 20))
                    .listRowSeparator(.hidden)
        .listRowBackground(Rb.page)
    }
}

private struct ChatRow: View {
    let chat: ChatSummary
    let showProject: Bool

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack(spacing: 8) {
                if chat.running {
                    PulseDot(color: Rb.success, pulsing: true)
                } else if chat.pinned {
                    Image(systemName: "pin.fill").font(.system(size: 11)).foregroundStyle(Rb.textMuted)
                }
                Text(chat.title)
                    .font(.rbTitleMedium)
                    .foregroundStyle(Rb.text)
                    .lineLimit(1)
            }
            if let preview = chat.preview, !preview.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                Text(String(preview.prefix(160)))
                    .font(.rbBody)
                    .foregroundStyle(Rb.textMuted)
                    .lineLimit(2)
            }
            HStack(spacing: 8) {
                if showProject, let project = chat.project, !project.isEmpty {
                    Text(project).font(.rbLabelSmall).foregroundStyle(Rb.textSecondary).lineLimit(1)
                }
                if chat.running {
                    Text("Running").font(.rbLabelSmall).foregroundStyle(Rb.success)
                } else {
                    Text(relativeTime(chat.updatedAt)).font(.rbLabelSmall).foregroundStyle(Rb.textMuted)
                }
            }
            .padding(.top, 2)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.vertical, 12)
        .contentShape(Rectangle())
    }
}

/// The current computer: status dot and name; with more than one paired, tap to switch
private struct HostSwitcher: View {
    @EnvironmentObject private var remote: Remote
    @EnvironmentObject private var store: HostStore
    let link: LinkState

    var body: some View {
        let label = HStack(spacing: 8) {
            LinkDot(state: link)
            Text([remote.host?.product, remote.host?.name].compactMap { $0 }.joined(separator: " · "))
                .font(.rbLabel)
                .foregroundStyle(Rb.textSecondary)
            if store.hosts.count > 1 {
                Image(systemName: "chevron.down").font(.system(size: 11, weight: .semibold)).foregroundStyle(Rb.textMuted)
            }
            if link != .online {
                LinkBadge(state: link, showDot: false).padding(.leading, 2)
            }
        }
        if store.hosts.count > 1 {
            Menu {
                ForEach(store.hosts) { host in
                    Button {
                        if host.id != remote.host?.id { remote.switchHost(host.id) }
                    } label: {
                        Label {
                            Text(host.name)
                            Text([host.product, String(localized: host.viaRelay ? "Relay" : "Local network")]
                                .compactMap { $0 }.joined(separator: " · "))
                        } icon: {
                            Image(systemName: host.id == remote.host?.id ? "checkmark" : (host.viaRelay ? "cloud" : "desktopcomputer"))
                        }
                    }
                }
            } label: { label }
        } else {
            label
        }
    }
}
