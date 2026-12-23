import SwiftUI

// The light and dark sides of the phone themes in shared-ui/Themes.kt.
struct Palette {
    struct Colours {
        let accent, paper, raised, ink, muted: UInt32
        init(_ accent: UInt32, _ paper: UInt32, _ raised: UInt32, _ ink: UInt32, _ muted: UInt32) {
            self.accent = accent
            self.paper = paper
            self.raised = raised
            self.ink = ink
            self.muted = muted
        }
    }

    static let names = ["Jade", "Sakura", "Nord", "Paper", "Adwaita", "Breeze", "OLED Black"]
    let light: Colours
    let dark: Colours

    init(_ name: String) {
        switch name {
        case "Sakura":
            light = Colours(0xb5456f, 0xfbf5f7, 0xf2e6eb, 0x2e2226, 0x7a6670)
            dark = Colours(0xf4a6c0, 0x1a1417, 0x2a2025, 0xeee0e6, 0xd6c3cb)
        case "Nord":
            light = Colours(0x5e81ac, 0xeceff4, 0xe2e6ee, 0x2e3440, 0x5b6476)
            dark = Colours(0x88c0d0, 0x2e3440, 0x3b4252, 0xeceff4, 0xc3cad6)
        case "Paper":
            light = Colours(0x3d6bb3, 0xf6f1e7, 0xe9e1d1, 0x2b2620, 0x6b6257)
            dark = Colours(0x8ab4f8, 0x111316, 0x1e2126, 0xe6e1e5, 0xcac4d0)
        case "Adwaita":
            light = Colours(0x1c71d8, 0xfafafb, 0xebebed, 0x333338, 0x707075)
            dark = Colours(0x78aeed, 0x222226, 0x2e2e32, 0xffffff, 0xadadb1)
        case "Breeze":
            light = Colours(0x2980b9, 0xeff0f1, 0xe3e5e7, 0x232629, 0x6e7880)
            dark = Colours(0x3daee9, 0x202326, 0x292c30, 0xfcfcfc, 0xa1a9b1)
        case "OLED Black":
            dark = Colours(0x8ab4f8, 0, 0x141414, 0xe6e1e5, 0xcac4d0)
            light = dark
        default:
            light = Colours(0x507d71, 0xf5f3ee, 0xeae6de, 0x2a2722, 0x6a645a)
            dark = Colours(0xb9dfc8, 0x161513, 0x23211e, 0xe6e2da, 0xada79d)
        }
    }

    private func adaptive(_ key: KeyPath<Colours, UInt32>) -> Color {
        Color(uiColor: UIColor { traits in
            let rgb = (traits.userInterfaceStyle == .dark ? dark : light)[keyPath: key]
            return UIColor(red: CGFloat(rgb >> 16) / 255, green: CGFloat((rgb >> 8) & 255) / 255,
                           blue: CGFloat(rgb & 255) / 255, alpha: 1)
        })
    }
    var accent: Color { adaptive(\.accent) }
    var paper: Color { adaptive(\.paper) }
    var raised: Color { adaptive(\.raised) }
    var ink: Color { adaptive(\.ink) }
    var muted: Color { adaptive(\.muted) }
}

private enum PaletteKey: EnvironmentKey {
    static let defaultValue = Palette("Jade")
}

extension EnvironmentValues {
    var palette: Palette {
        get { self[PaletteKey.self] }
        set { self[PaletteKey.self] = newValue }
    }
}
