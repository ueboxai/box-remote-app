import SwiftUI
import UIKit

/// The desktop app's neutral grays (same values as the Android theme): no brand color, the primary button is
/// inverted near-white / near-black, and only success, warning and danger carry color.
enum Rb {
    static let page = dynamic(0xF7F7F7, 0x111111)
    static let surface = dynamic(0xFFFFFF, 0x1C1C1C)
    static let raised = dynamic(0xF2F2F2, 0x272727)
    static let elevated = dynamic(0xEDEDED, 0x2F2F2F)
    static let separator = dynamic(0xEDEDED, 0x2A2A2A)
    static let border = dynamic(0xDCDCDC, 0x343434)
    static let borderStrong = dynamic(0xBEBEBE, 0x505050)
    static let text = dynamic(0x111111, 0xFCFCFC)
    static let textSecondary = dynamic(0x505050, 0xBEBEBE)
    static let textMuted = dynamic(0x7A7A7A, 0x949494)
    static let inverse = dynamic(0x111111, 0xF2F2F2)
    static let onInverse = dynamic(0xFCFCFC, 0x111111)
    static let success = dynamic(0x1E8A45, 0x27A854)
    static let successTint = dynamic(0xE6F4EA, 0x192A1D)
    static let warning = dynamic(0xB7791F, 0xF7AD30)
    static let warningTint = dynamic(0xFBF1DE, 0x2D2417)
    static let danger = dynamic(0xD93A32, 0xF8554C)
    static let dangerTint = dynamic(0xFBE7E5, 0x3A1B18)

    private static func dynamic(_ light: UInt32, _ dark: UInt32) -> Color {
        Color(uiColor: UIColor { traits in
            uiColor(traits.userInterfaceStyle == .dark ? dark : light)
        })
    }

    static func uiColor(_ hex: UInt32) -> UIColor {
        UIColor(
            red: CGFloat((hex >> 16) & 0xFF) / 255,
            green: CGFloat((hex >> 8) & 0xFF) / 255,
            blue: CGFloat(hex & 0xFF) / 255,
            alpha: 1
        )
    }
}

extension Font {
    static let rbDisplay = Font.system(size: 30, weight: .semibold)
    static let rbTitle = Font.system(size: 17, weight: .semibold)
    static let rbTitleMedium = Font.system(size: 16, weight: .medium)
    static let rbBodyLarge = Font.system(size: 16)
    static let rbBody = Font.system(size: 15)
    static let rbBodySmall = Font.system(size: 13)
    static let rbLabelLarge = Font.system(size: 15, weight: .medium)
    static let rbLabel = Font.system(size: 13, weight: .medium)
    static let rbLabelSmall = Font.system(size: 11, weight: .medium)
    static let rbCode = Font.system(size: 13, design: .monospaced)
}
