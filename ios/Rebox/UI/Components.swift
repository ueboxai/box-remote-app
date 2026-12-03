import SwiftUI

/// The app mark: a rounded square with a solid square inside. [breathe] pulses the inner square.
struct BrandMark: View {
    var size: CGFloat
    var breathe = false
    @State private var dim = false

    var body: some View {
        let u = size / 100
        ZStack {
            RoundedRectangle(cornerRadius: 22 * u)
                .strokeBorder(Rb.text, lineWidth: 11 * u)
                .frame(width: 100 * u, height: 100 * u)
            RoundedRectangle(cornerRadius: 8 * u)
                .fill(Rb.text)
                .frame(width: 36 * u, height: 36 * u)
                .opacity(breathe && dim ? 0.35 : 1)
        }
        .frame(width: size, height: size)
        .onAppear { startBreathing() }
        .onChange(of: breathe) { startBreathing() }
    }

    private func startBreathing() {
        guard breathe else {
            dim = false
            return
        }
        withAnimation(.linear(duration: 1.4).repeatForever(autoreverses: true)) { dim = true }
    }
}

struct PulseDot: View {
    var color: Color
    var pulsing: Bool
    var size: CGFloat = 7
    @State private var faded = false

    var body: some View {
        Circle()
            .fill(color)
            .frame(width: size, height: size)
            .opacity(pulsing && faded ? 0.3 : 1)
            .onAppear { start() }
            .onChange(of: pulsing) { start() }
    }

    private func start() {
        guard pulsing else {
            faded = false
            return
        }
        withAnimation(.easeInOut(duration: 0.7).repeatForever(autoreverses: true)) { faded = true }
    }
}

extension LinkState {
    var label: LocalizedStringKey? {
        switch self {
        case .online: "Connected"
        case .connecting: "Connecting"
        case .offline: "Disconnected"
        case .noNetwork: "No network"
        case .hostOffline: "Computer offline"
        case .quota: "Relay data used up this month"
        case .full: "Device limit reached"
        case .unauthorized: "Not authorized"
        case .idle: nil
        }
    }

    var color: Color {
        switch self {
        case .online: Rb.success
        case .connecting: Rb.warning
        case .unauthorized: Rb.danger
        default: Rb.textMuted
        }
    }
}

struct LinkDot: View {
    var state: LinkState

    var body: some View {
        PulseDot(color: state.color, pulsing: state == .connecting)
    }
}

struct LinkBadge: View {
    var state: LinkState
    var showDot = true

    var body: some View {
        if let label = state.label {
            HStack(spacing: 6) {
                if showDot { LinkDot(state: state) }
                Text(label).font(.rbLabel).foregroundStyle(Rb.textMuted)
            }
        }
    }
}

/// Holds a brief drop from online to connecting back for a moment, so a quick reconnect doesn't flash
struct SettledLink: ViewModifier {
    var link: LinkState
    @Binding var shown: LinkState

    func body(content: Content) -> some View {
        content.task(id: link) {
            if link == .connecting && shown == .online {
                try? await Task.sleep(for: .seconds(1.2))
                if Task.isCancelled { return }
            }
            shown = link
        }
    }
}

struct Pill: View {
    var text: String
    var icon: String?
    var tint: Color = Rb.textSecondary
    var background: Color = Rb.raised

    var body: some View {
        HStack(spacing: 5) {
            if let icon {
                Image(systemName: icon).font(.system(size: 10, weight: .semibold))
            }
            Text(text).font(.rbLabel).lineLimit(1)
        }
        .foregroundStyle(tint)
        .padding(.horizontal, 10)
        .padding(.vertical, 5)
        .background(background, in: Capsule())
    }
}

enum ButtonKind {
    case primary, secondary, danger, ghost
}

struct RbButtonStyle: ButtonStyle {
    var kind: ButtonKind = .primary
    @Environment(\.isEnabled) private var enabled

    func makeBody(configuration: Configuration) -> some View {
        let (fg, bg): (Color, Color) = switch kind {
        case .primary: (Rb.onInverse, Rb.inverse)
        case .secondary: (Rb.text, Rb.raised)
        case .danger: (Rb.danger, Rb.dangerTint)
        case .ghost: (Rb.textSecondary, .clear)
        }
        configuration.label
            .font(.rbLabelLarge)
            .foregroundStyle(fg)
            .frame(maxWidth: .infinity, minHeight: 48)
            .padding(.horizontal, 16)
            .background(bg, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
            .opacity(enabled ? 1 : 0.45)
            .scaleEffect(configuration.isPressed ? 0.97 : 1)
            .animation(.spring(response: 0.25), value: configuration.isPressed)
    }
}

/// A short message at the bottom of the screen that goes away by itself
struct Toast: ViewModifier {
    @Binding var message: String?

    func body(content: Content) -> some View {
        content.overlay(alignment: .bottom) {
            if let message {
                Text(message)
                    .font(.rbBodySmall)
                    .foregroundStyle(Rb.onInverse)
                    .padding(.horizontal, 14)
                    .padding(.vertical, 10)
                    .background(Rb.inverse, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                    .padding(12)
                    .transition(.opacity.combined(with: .move(edge: .bottom)))
                    .task(id: message) {
                        try? await Task.sleep(for: .seconds(2.6))
                        withAnimation { self.message = nil }
                    }
            }
        }
        .animation(.easeOut(duration: 0.2), value: message)
    }
}

extension View {
    func toast(_ message: Binding<String?>) -> some View {
        modifier(Toast(message: message))
    }
}

/// Lays children out left to right and wraps to new lines
struct FlowLayout: Layout {
    var spacing: CGFloat = 6

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let width = proposal.width ?? .infinity
        var x: CGFloat = 0, y: CGFloat = 0, row: CGFloat = 0, widest: CGFloat = 0
        for view in subviews {
            let size = view.sizeThatFits(.unspecified)
            if x > 0, x + size.width > width {
                y += row + spacing
                x = 0
                row = 0
            }
            x += size.width + spacing
            row = max(row, size.height)
            widest = max(widest, x - spacing)
        }
        return CGSize(width: min(widest, width), height: y + row)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        var x = bounds.minX, y = bounds.minY, row: CGFloat = 0
        for view in subviews {
            let size = view.sizeThatFits(.unspecified)
            if x > bounds.minX, x + size.width > bounds.maxX {
                y += row + spacing
                x = bounds.minX
                row = 0
            }
            view.place(at: CGPoint(x: x, y: y), proposal: ProposedViewSize(size))
            x += size.width + spacing
            row = max(row, size.height)
        }
    }
}

func relativeTime(_ ms: Double) -> String {
    guard ms > 0 else { return "" }
    let diff = max(0, Date().timeIntervalSince1970 - ms / 1000)
    switch diff {
    case ..<60: return String(localized: "Just now")
    case ..<3600: return String(localized: "\(Int(diff / 60)) min ago")
    case ..<86400: return String(localized: "\(Int(diff / 3600)) h ago")
    case ..<(86400 * 7): return String(localized: "\(Int(diff / 86400)) d ago")
    default:
        return Date(timeIntervalSince1970: ms / 1000).formatted(date: .abbreviated, time: .omitted)
    }
}

/// What to tell the user for an error code from the host
func describeError(_ code: String?) -> String? {
    switch code {
    case nil: nil
    case "busy": String(localized: "Still running. Wait for it to finish or stop it")
    case "offline", "noWindow", "timeout": String(localized: "Can't reach the computer")
    default: String(localized: "Action failed")
    }
}
