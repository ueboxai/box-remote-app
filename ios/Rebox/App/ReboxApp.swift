import SwiftUI

@main
struct ReboxApp: App {
    @StateObject private var store: HostStore
    @StateObject private var remote: Remote
    @Environment(\.scenePhase) private var phase

    init() {
        let store = HostStore()
        _store = StateObject(wrappedValue: store)
        _remote = StateObject(wrappedValue: Remote(store: store))
    }

    var body: some Scene {
        WindowGroup {
            RootView()
                .environmentObject(store)
                .environmentObject(remote)
                .onChange(of: phase, initial: true) { remote.setForeground(phase == .active) }
        }
    }
}

enum Screen: Hashable {
    case chat(String)
    case newChat
    case settings
    case pair
}

struct RootView: View {
    @EnvironmentObject private var store: HostStore
    @EnvironmentObject private var remote: Remote
    @State private var path: [Screen] = []
    /// A pairing link that came from outside the app (URL scheme, shared text)
    @State private var incomingLink: String?

    var body: some View {
        Group {
            if store.hosts.isEmpty {
                PairView(incomingLink: $incomingLink, canGoBack: false, onPaired: {})
            } else {
                NavigationStack(path: $path) {
                    ChatListView(path: $path)
                        .navigationDestination(for: Screen.self) { screen in
                            switch screen {
                            case .chat(let id):
                                ChatView(chatId: id, path: $path)
                            case .newChat:
                                ChatView(chatId: nil, path: $path)
                            case .settings:
                                SettingsView(path: $path)
                            case .pair:
                                PairView(incomingLink: $incomingLink, canGoBack: true) { path = [] }
                            }
                        }
                }
            }
        }
        .tint(Rb.text)
        .background(Rb.page.ignoresSafeArea())
        .onOpenURL(perform: open)
        #if DEBUG
        // For driving the simulator from the command line: `SIMCTL_CHILD_REBOX_OPEN=<url> xcrun simctl launch …`
        .task {
            if let raw = ProcessInfo.processInfo.environment["REBOX_OPEN"], let url = URL(string: raw) { open(url) }
        }
        #endif
        .onChange(of: store.hosts.isEmpty) { if store.hosts.isEmpty { path = [] } }
    }

    /// `rebox://pair?link=<pairing link>`, `rebox://chat/<id>`, or a pairing link itself
    private func open(_ url: URL) {
        let parts = URLComponents(url: url, resolvingAgainstBaseURL: false)
        if url.scheme == "rebox", url.host == "chat", let id = url.pathComponents.dropFirst().first {
            path = [.chat(id)]
            return
        }
        let text = parts?.queryItems?.first { $0.name == "link" }?.value ?? url.absoluteString
        guard PairingLink.find(text) != nil else { return }
        incomingLink = text
        if !store.hosts.isEmpty, path.last != .pair { path.append(.pair) }
    }
}
