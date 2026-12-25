import SwiftUI

struct LibrarySettingsAppearance: View {
    @AppStorage("theme") private var theme = "Jade"
    @AppStorage("appearance") private var appearance = "System"
    @Environment(\.palette) private var palette
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        VStack(spacing: 14) {
            LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 12),
                                     count: typeSize.isAccessibilitySize ? 2 : 3), spacing: 12) {
                ForEach(Palette.names, id: \.self) { name in
                    swatch(name)
                }
            }
            // Remember the previous mode when temporarily using a dark-only theme.
            HStack(spacing: 2) {
                ForEach(["System", "Light", "Dark"], id: \.self) { mode in
                    let darkOnly = theme == "OLED Black"
                    let selected = mode == (darkOnly ? "Dark" : appearance)
                    let enabled = !darkOnly || mode == "Dark"
                    Button {
                        appearance = mode
                    } label: {
                        Text(mode == "System" ? "Auto" : mode)
                            .font(.caption.weight(selected ? .semibold : .regular))
                            .foregroundStyle(selected ? palette.ink : palette.muted)
                            .opacity(enabled ? 1 : 0.35)
                            .frame(maxWidth: .infinity, minHeight: 30)
                            .background(selected ? palette.paper : Color.clear, in: RoundedRectangle(cornerRadius: 7))
                            .contentShape(Rectangle())
                    }
                    .disabled(!enabled)
                    .accessibilityAddTraits(selected ? .isSelected : [])
                }
            }
            .padding(3)
            .frame(maxWidth: 182)
            .background(palette.ink.opacity(0.06), in: RoundedRectangle(cornerRadius: 10))
        }
        .buttonStyle(.plain)
        .padding(12)
    }

    private func swatch(_ name: String) -> some View {
        let colours = Palette(name)
        let selected = name == theme
        return Button {
            theme = name
        } label: {
            VStack(spacing: 5) {
                HStack(spacing: 0) {
                    if name != "OLED Black" { sample(colours.light) }
                    sample(colours.dark)
                }
                .aspectRatio(2.1, contentMode: .fit)
                .clipShape(RoundedRectangle(cornerRadius: 7))
                .overlay {
                    RoundedRectangle(cornerRadius: 7).strokeBorder(palette.ink.opacity(0.11))
                }
                .padding(3)
                .overlay {
                    RoundedRectangle(cornerRadius: 10)
                        .strokeBorder(selected ? palette.accent : Color.clear, lineWidth: 2)
                }
                Text(name)
                    .font(.caption2.weight(selected ? .medium : .regular))
                    .foregroundStyle(selected ? palette.accent : palette.muted)
                    .lineLimit(1).minimumScaleFactor(0.8)
            }.contentShape(Rectangle())
        }
        .accessibilityLabel(name)
        .accessibilityAddTraits(selected ? .isSelected : [])
    }

    private func sample(_ colours: Palette.Colours) -> some View {
        func colour(_ value: UInt32) -> Color {
            Color(red: Double(value >> 16) / 255, green: Double((value >> 8) & 255) / 255,
                  blue: Double(value & 255) / 255)
        }
        return colour(colours.paper)
            .overlay(alignment: .topLeading) {
                Capsule().fill(colour(colours.accent)).frame(width: 11, height: 4).padding(7)
            }
            .overlay(alignment: .bottom) {
                Text("あ").font(.system(size: 12, weight: .medium))
                    .foregroundStyle(colour(colours.ink)).padding(.bottom, 6)
            }
    }
}
