import SwiftUI

/// The host's raw activity line (`调用 write_local_file scripts/player.gd`) in words
func activityText(_ raw: String) -> String {
    guard raw.hasPrefix("调用 ") else {
        return String(raw.split(separator: "\n").first { !$0.trimmingCharacters(in: .whitespaces).isEmpty }?
            .trimmingCharacters(in: .whitespaces).prefix(80) ?? "")
    }
    let call = raw.dropFirst(3).trimmingCharacters(in: .whitespaces)
    let tool = String(call.split(separator: " ", maxSplits: 1).first ?? "")
    let target = call.split(separator: " ", maxSplits: 1).dropFirst().first.map(String.init) ?? ""
    let last = target.split(whereSeparator: { $0 == "/" || $0 == "\\" }).last.map(String.init)
    let file = last.flatMap { $0.isEmpty || $0.contains(" ") ? nil : $0 }
    if (tool.hasPrefix("write_") || tool.hasPrefix("edit_")), let file { return String(localized: "Editing \(file)") }
    if ["read_", "list_", "find_", "grep_"].contains(where: tool.hasPrefix), let file { return String(localized: "Reading \(file)") }
    if tool.contains("screenshot") { return String(localized: "Taking a screenshot") }
    if tool.hasSuffix("_run") || tool.contains("playtest") { return String(localized: "Running the game") }
    if tool.hasSuffix("_check") { return String(localized: "Checking the project") }
    if tool == "team_message" || tool == "team_send" { return String(localized: "Messaging the team") }
    if tool == "team_board" || tool == "team_status" { return String(localized: "Checking the board") }
    if tool.hasPrefix("generate_") { return String(localized: "Generating assets") }
    return String(localized: "Using \(tool)")
}

private func memberLine(_ member: TeamMember) -> String {
    switch member.status {
    case "working": member.activity.map(activityText) ?? String(localized: "Working")
    case "waiting": String(localized: "Waiting for a reply")
    case "assigned": member.assignment.map { String(localized: "Assigned: \($0)") } ?? String(localized: "Working")
    case "delivered": String(localized: "Delivered")
    case "stopped": member.reason.map { String(localized: "Stopped: \($0)") } ?? String(localized: "Stopped")
    default: String(localized: "Idle")
    }
}

func teamPhase(_ team: RemoteTeam) -> String {
    let working = team.members.filter { $0.status == "working" }.count
    if !team.awaiting.isEmpty { return String(localized: "Waiting for \(team.awaiting.joined(separator: "、"))") }
    if working > 0 { return String(localized: "\(working) working") }
    if team.producer == "working" { return String(localized: "Planning") }
    switch team.verdict {
    case "pass": return team.verdictStale ? String(localized: "Changed since check") : String(localized: "Passed check")
    case "fail": return String(localized: "Failed check")
    case "blocked": return String(localized: "Check blocked")
    default: return String(localized: "Idle")
    }
}

private func statusColor(_ status: String) -> Color? {
    switch status {
    case "working": Rb.success
    case "waiting", "assigned": Rb.warning
    case "stopped": Rb.danger
    default: nil
    }
}

struct MemberAvatar: View {
    let name: String
    let status: String
    var size: CGFloat = 32

    var body: some View {
        Text(String(name.prefix(1)).uppercased())
            .font(.system(size: size * 0.42, weight: .semibold))
            .foregroundStyle(Rb.text)
            .frame(width: size, height: size)
            .background(Rb.elevated, in: Circle())
            .overlay(Circle().strokeBorder(Rb.page, lineWidth: 2))
            .overlay(alignment: .bottomTrailing) {
                if let color = statusColor(status) {
                    Circle().fill(color).frame(width: size * 0.3, height: size * 0.3)
                        .overlay(Circle().strokeBorder(Rb.page, lineWidth: 1.5))
                }
            }
    }
}

/// Under the title: how many people, what they're doing, board progress. Tap for details
struct TeamStrip: View {
    let team: RemoteTeam
    let onOpen: () -> Void

    var body: some View {
        let done = team.board.filter { $0.status == "done" }.count
        Button(action: onOpen) {
            HStack(spacing: 10) {
                ZStack(alignment: .leading) {
                    ForEach(Array(team.members.prefix(4).enumerated()), id: \.offset) { index, member in
                        MemberAvatar(name: member.name, status: member.status, size: 26)
                            .offset(x: CGFloat(index) * 18)
                    }
                }
                .frame(width: 26 + CGFloat(max(0, min(team.members.count, 4) - 1)) * 18, alignment: .leading)
                VStack(alignment: .leading, spacing: 1) {
                    Text("\(String(localized: "\(team.members.count) people")) · \(teamPhase(team))")
                        .font(.rbBody)
                        .foregroundStyle(Rb.text)
                        .lineLimit(1)
                    if !team.objective.isEmpty {
                        Text(team.objective).font(.rbBodySmall).foregroundStyle(Rb.textMuted).lineLimit(1)
                    }
                }
                Spacer(minLength: 8)
                if !team.board.isEmpty {
                    Text("\(done)/\(team.board.count)").font(.rbLabelLarge).foregroundStyle(Rb.textSecondary)
                }
                Image(systemName: "chevron.right").font(.system(size: 11, weight: .semibold)).foregroundStyle(Rb.textMuted)
            }
            .padding(.horizontal, 10)
            .padding(.vertical, 8)
            .background(Rb.raised, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
        }
        .buttonStyle(.plain)
        .accessibilityIdentifier("teamStrip")
        .padding(.horizontal, 12)
        .padding(.vertical, 6)
    }
}

/// While a team runs, in place of "Thinking": one line per member at work, newest step each
struct TeamLiveFeed: View {
    let team: RemoteTeam?
    let feed: [TeamLine]

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            ForEach(Array(rows.enumerated()), id: \.offset) { _, row in
                let member = team?.members.first { $0.name.lowercased() == row.0.lowercased() }
                HStack(spacing: 10) {
                    MemberAvatar(name: member?.name ?? row.0, status: member?.status ?? "working", size: 22)
                    Text("\(member?.name ?? row.0) · \(row.1.map(activityText) ?? String(localized: "Working"))")
                        .font(.rbBody)
                        .foregroundStyle(Rb.textSecondary)
                        .lineLimit(1)
                }
            }
            if let team {
                HStack(spacing: 10) {
                    BrandMark(size: 16, breathe: true)
                    Text(teamPhase(team)).font(.rbBody).foregroundStyle(Rb.textMuted)
                }
            }
        }
    }

    private var rows: [(String, String?)] {
        var seen = Set<String>()
        var latest: [TeamLine] = []
        for line in feed.reversed() where seen.insert(line.member.lowercased()).inserted {
            latest.append(line)
            if latest.count == 4 { break }
        }
        if !latest.isEmpty { return latest.reversed().map { ($0.member, $0.text) } }
        return (team?.members ?? []).filter { $0.status == "working" }.map { ($0.name, $0.activity) }
    }
}

struct TeamSheet: View {
    let chatId: String
    let team: RemoteTeam

    var body: some View {
        NavigationStack {
            List {
                if !team.objective.isEmpty {
                    Section {
                        Text(team.objective).font(.rbBodyLarge).foregroundStyle(Rb.text)
                        Text(teamPhase(team)).font(.rbBodySmall).foregroundStyle(Rb.textMuted)
                    }
                }
                if !team.members.isEmpty {
                    Section("Members") {
                        ForEach(team.members, id: \.name) { member in
                            HStack(spacing: 12) {
                                MemberAvatar(name: member.name, status: member.status)
                                VStack(alignment: .leading, spacing: 2) {
                                    Text([member.name, member.role.isEmpty ? nil : member.role].compactMap { $0 }.joined(separator: " · "))
                                        .font(.rbTitleMedium)
                                        .foregroundStyle(Rb.text)
                                    Text(memberLine(member))
                                        .font(.rbBodySmall)
                                        .foregroundStyle(member.status == "stopped" ? Rb.danger : Rb.textMuted)
                                        .lineLimit(2)
                                }
                            }
                        }
                    }
                }
                if !team.board.isEmpty {
                    Section {
                        ForEach(sortedBoard, id: \.id) { task in
                            HStack(spacing: 10) {
                                Image(systemName: taskIcon(task.status))
                                    .font(.system(size: 13, weight: .semibold))
                                    .foregroundStyle(taskTint(task.status))
                                    .frame(width: 18)
                                Text(task.title)
                                    .font(.rbBody)
                                    .foregroundStyle(task.status == "done" ? Rb.textMuted : Rb.text)
                                Spacer(minLength: 8)
                                if let owner = task.owner { Text(owner).font(.rbBodySmall).foregroundStyle(Rb.textMuted) }
                            }
                        }
                    } header: {
                        Text("Board")
                    }
                }
                if !team.jobs.isEmpty {
                    Section("Work") {
                        ForEach(team.jobs) { job in
                            if job.hasReport {
                                NavigationLink {
                                    ReportView(chatId: chatId, job: job)
                                } label: { JobRow(job: job, team: team) }
                            } else {
                                JobRow(job: job, team: team)
                            }
                        }
                    }
                }
            }
            .navigationTitle("Team mode")
            .navigationBarTitleDisplayMode(.inline)
        }
    }

    private var sortedBoard: [TeamTask] {
        let order = ["doing", "blocked", "todo", "done"]
        return team.board.sorted { (order.firstIndex(of: $0.status) ?? 9) < (order.firstIndex(of: $1.status) ?? 9) }
    }

    private func taskIcon(_ status: String) -> String {
        switch status {
        case "done": "checkmark"
        case "doing": "bolt"
        case "blocked": "xmark"
        default: "circle"
        }
    }

    private func taskTint(_ status: String) -> Color {
        switch status {
        case "done": Rb.success
        case "doing": Rb.text
        case "blocked": Rb.danger
        default: Rb.textMuted
        }
    }
}

private struct JobRow: View {
    let job: TeamJob
    let team: RemoteTeam

    var body: some View {
        let working = team.members.contains { $0.name == job.member && $0.status == "working" }
        HStack(spacing: 12) {
            MemberAvatar(name: job.member, status: job.outcome == nil && working ? "working" : "idle", size: 28)
            VStack(alignment: .leading, spacing: 2) {
                Text(job.title).font(.rbBody).foregroundStyle(Rb.text).lineLimit(1)
                Text([job.member, outcome(working), relativeTime(job.endedAt ?? job.startedAt)].joined(separator: " · "))
                    .font(.rbBodySmall)
                    .foregroundStyle(job.outcome == "stopped" ? Rb.danger : Rb.textMuted)
                    .lineLimit(1)
            }
        }
    }

    private func outcome(_ working: Bool) -> String {
        switch job.outcome {
        case "done": String(localized: "Delivered")
        case "stopped": job.reason.map { String(localized: "Stopped: \($0)") } ?? String(localized: "Stopped")
        default: working ? String(localized: "Working") : String(localized: "Not returned yet")
        }
    }
}

private struct ReportView: View {
    @EnvironmentObject private var remote: Remote
    let chatId: String
    let job: TeamJob
    @State private var report: String?

    var body: some View {
        ScrollView {
            if let report {
                MarkdownView(report).padding(16)
            } else {
                ProgressView().padding(48)
            }
        }
        .background(Rb.page)
        .navigationTitle(job.title)
        .navigationBarTitleDisplayMode(.inline)
        .task { report = await remote.teamReport(chatId, jobId: job.id) ?? "" }
    }
}
