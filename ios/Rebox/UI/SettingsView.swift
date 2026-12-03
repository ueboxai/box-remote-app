import SwiftUI

struct SettingsView: View {
    @EnvironmentObject private var remote: Remote
    @EnvironmentObject private var store: HostStore
    @Binding var path: [Screen]
    @State private var forgetting: Host?

    private var version: String {
        Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? ""
    }

    var body: some View {
        List {
            Section("Computers") {
                ForEach(store.hosts) { host in
                    Button { remote.switchHost(host.id) } label: {
                        HStack(spacing: 14) {
                            Image(systemName: host.viaRelay ? "cloud" : "desktopcomputer")
                                .font(.system(size: 18))
                                .foregroundStyle(Rb.textSecondary)
                                .frame(width: 24)
                            VStack(alignment: .leading, spacing: 2) {
                                Text(host.name).font(.rbTitleMedium).foregroundStyle(Rb.text)
                                Text(detail(host)).font(.rbBodySmall).foregroundStyle(Rb.textMuted)
                            }
                            Spacer(minLength: 8)
                            if host.id == remote.host?.id {
                                Image(systemName: "checkmark").font(.system(size: 15, weight: .semibold)).foregroundStyle(Rb.success)
                            }
                        }
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .swipeActions {
                        Button("Remove", role: .destructive) { forgetting = host }
                    }
                }
                Button { path.append(.pair) } label: {
                    Label("Add computer", systemImage: "plus")
                }
            }
            Section {
            } footer: {
                Text("Rebox \(version)").frame(maxWidth: .infinity)
            }
        }
        .navigationTitle("Settings")
        .alert(
            Text("Remove \(forgetting?.name ?? "")?"),
            isPresented: Binding(get: { forgetting != nil }, set: { if !$0 { forgetting = nil } })
        ) {
            Button("Cancel", role: .cancel) { forgetting = nil }
            Button("Remove", role: .destructive) {
                if let host = forgetting { remote.forget(host.id) }
                forgetting = nil
            }
        }
    }

    private func detail(_ host: Host) -> String {
        [
            host.product,
            String(localized: host.viaRelay ? "Relay" : "Local network"),
            String(localized: host.canOperate ? "Full control" : "View only"),
        ].compactMap { $0 }.joined(separator: " · ")
    }
}
