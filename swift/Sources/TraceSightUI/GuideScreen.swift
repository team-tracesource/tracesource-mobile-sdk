import SwiftUI

/// The camera with the good photo as faint lines, where the item goes, one thing to change, and the button.
struct GuideScreen<Camera: View>: View {
    @Environment(\.look) private var look
    let title: String
    let camera: SightCamera
    let outline: Outline?
    /// Nil while the photo is taken: the same place, so nothing jumps.
    let aiming: CheckState.Aiming?
    let onTake: () -> Void
    let onFocusAgain: (() -> Void)?
    let onClose: (() -> Void)?
    /// Photos that were deleted unsent.
    let expired: Int
    let onExpiredSeen: () -> Void
    let picture: Camera

    var body: some View {
        GeometryReader { whole in
            if whole.size.width > whole.size.height {
                HStack(spacing: 0) {
                    view.frame(maxWidth: .infinity, maxHeight: .infinity)
                    ScrollView {
                        VStack { bar; Spacer(); said; Spacer(); shutter; Spacer(); focus }.frame(minHeight: whole.size.height)
                    }
                    .frame(width: 260)
                }
            } else {
                VStack(spacing: 0) {
                    bar
                    view.frame(maxWidth: .infinity, maxHeight: .infinity)
                    VStack(spacing: 12) { said; shutter; focus }.padding(.vertical, 16)
                }
            }
        }
        .background(look.theme.cameraBackground.ignoresSafeArea())
    }

    private var bar: some View {
        VStack(spacing: 0) {
            TopBar(title: title, ink: look.theme.onCamera, onClose: aiming == nil ? nil : onClose)
            if expired > 0 {
                let text = look.texts.expired(expired, TraceSightClient.daysKept)
                Notice(text: text, action: look.texts.ok, onAction: onExpiredSeen, theme: look.theme)
                    .padding(.horizontal, 16).saysOnAppear(text)
            }
        }
    }

    /// The shape of the photo, so what you see is what is sent.
    private var view: some View {
        Color.black
            .aspectRatio(CGFloat(camera.photoSize.width) / CGFloat(camera.photoSize.height), contentMode: .fit)
            .overlay(picture)
            .overlay(Guide(outline: outline, camera: camera, isReady: aiming?.isReady == true))
            .clipped()
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(look.texts.cameraView)
    }

    // A stack keeps its place when it is empty, so the picture never jumps.
    private var said: some View {
        ZStack {
            if let hint = aiming?.hint {
                let text = look.texts.hint(hint)
                Tag(text: text, ink: look.theme.states.unsure, tint: look.theme.states.unsureTint).saysOnAppear(text)
            } else if aiming?.isReady == true {
                Tag(text: look.texts.takePhoto, ink: look.theme.states.good, tint: look.theme.states.goodTint).saysOnAppear(look.texts.takePhoto)
            }
        }
        .frame(minHeight: 40)
    }

    private var shutter: some View {
        Button(action: onTake) {
            Circle().fill(look.theme.onCamera).frame(width: 62, height: 62)
                .padding(9).overlay(Circle().strokeBorder(look.theme.onCamera, lineWidth: 3)).contentShape(Circle())
        }
        .buttonStyle(.plain)
        .disabled(aiming == nil)
        .opacity(aiming == nil ? 0.4 : 1)
        .accessibilityLabel(look.texts.takePhoto)
    }

    private var focus: some View {
        ZStack {
            if aiming?.isLocked == true {
                if let onFocusAgain {
                    Button(action: onFocusAgain) {
                        Words(text: look.texts.focusAgain, kind: .name, ink: look.theme.onCamera).padding(.horizontal, 20).frame(minHeight: touch).contentShape(Rectangle())
                    }.buttonStyle(.plain)
                } else { Words(text: look.texts.focusHeld, kind: .small, ink: look.theme.onCamera) }
            }
        }
        .frame(minHeight: touch)
    }
}

private struct Guide: View {
    @Environment(\.look) private var look
    let outline: Outline?
    let camera: SightCamera
    let isReady: Bool

    var body: some View {
        Canvas { canvas, size in
            var lines = Path()
            outline?.lines.forEach { lines.addRect($0.on(size)) }
            // Dark under light, so it shows on a white and on a black item.
            canvas.fill(lines.offsetBy(dx: 0, dy: 1), with: .color(.black.opacity(0.25)))
            canvas.fill(lines, with: .color(.white.opacity(0.6)))
            guard let guide = camera.guide?.on(size) else { return }
            let corners = corners(of: guide)
            canvas.stroke(corners, with: .color(.black.opacity(0.4)), style: pen(7))
            canvas.stroke(corners, with: .color(isReady ? Color(rgb: 0x86EFAC) : .white), style: pen(4))
        }
        .accessibilityHidden(true)
    }

    private func pen(_ width: CGFloat) -> StrokeStyle { StrokeStyle(lineWidth: width, lineCap: .round, lineJoin: .round) }

    private func corners(of place: CGRect) -> Path {
        let arm = min(place.width, place.height) * 0.16
        var path = Path()
        for (x, across) in [(place.minX, arm), (place.maxX, -arm)] {
            for (y, down) in [(place.minY, arm), (place.maxY, -arm)] {
                path.addLines([CGPoint(x: x + across, y: y), CGPoint(x: x, y: y), CGPoint(x: x, y: y + down)])
            }
        }
        return path
    }
}
