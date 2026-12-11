#!/usr/bin/env swift
// gen-app-icon.swift — renders the CarCareHelper app icon for the iOS target.
//
// Output: 1024×1024 full-bleed PNG WITHOUT an alpha channel (the App Store
// rejects alpha in app icons, and iOS rounds the corners itself, so the
// background stays square).
//
// Design: flat — solid Petrol40 #00697B background (the app's light-theme
// primary, app/src/main/java/com/carcarehelper/app/ui/theme/Color.kt) with
// the white SF Symbol "wrench.and.screwdriver" (the Parts-tab icon in
// RootView.swift) centered, ink footprint ~57.5% of the canvas. No
// gradients, no shadows.
//
// Generation route (AppKit + CoreGraphics, host `swift scripts/...`):
// 1. Draw everything onto an NSBitmapImageRep-backed NSGraphicsContext.
//    NOTE: that initializer returns nil for alpha-less reps, so the draw
//    phase uses a standard 4-sample rep.
// 2. Flatten through an opaque CoreGraphics bitmap context
//    (CGImageAlphaInfo.noneSkipLast => the saved PNG has no alpha channel).
//
// Usage: swift scripts/gen-app-icon.swift <output.png>

import AppKit

let canvas = 1024
let glyphName = "wrench.and.screwdriver"
// Petrol40 — the brand teal-blue the iOS UI tints its cards with.
let background = NSColor(srgbRed: 0x00 / 255.0, green: 0x69 / 255.0, blue: 0x7B / 255.0, alpha: 1.0)

guard CommandLine.arguments.count == 2, !CommandLine.arguments[1].isEmpty else {
    FileHandle.standardError.write(Data("usage: swift gen-app-icon.swift <output.png>\n".utf8))
    exit(2)
}
let outputPath = CommandLine.arguments[1]

// --- draw phase: standard alpha-backed bitmap rep ------------------------------
guard let rep = NSBitmapImageRep(
    bitmapDataPlanes: nil,
    pixelsWide: canvas,
    pixelsHigh: canvas,
    bitsPerSample: 8,
    samplesPerPixel: 4,
    hasAlpha: true,
    isPlanar: false,
    colorSpaceName: .deviceRGB,
    bytesPerRow: 0,
    bitsPerPixel: 0
) else {
    fatalError("gen-app-icon: could not allocate the 1024x1024 bitmap")
}
let graphics = NSGraphicsContext(bitmapImageRep: rep)!
NSGraphicsContext.saveGraphicsState()
NSGraphicsContext.current = graphics
defer { NSGraphicsContext.restoreGraphicsState() }

// Full-bleed solid background (iOS rounds the corners itself).
background.setFill()
NSRect(x: 0, y: 0, width: canvas, height: canvas).fill()

// --- white glyph (SF Symbol) ---------------------------------------------------
// SF Symbols are template images (black shapes + alpha), so first render the
// symbol into an offscreen image and recolor it white with a sourceAtop fill
// (white lands only where the glyph's alpha is), then composite the result
// onto the background. Doing the tint offscreen keeps the background intact.
guard let symbol = NSImage(systemSymbolName: glyphName, accessibilityDescription: nil) else {
    fatalError("gen-app-icon: system symbol '\(glyphName)' unavailable")
}
// SF Symbols draw their ink smaller than the configured point size (~82%
// of it for this glyph after the aspect-fit clamp); 0.70 here was
// calibrated so the glyph's ink footprint measures ~57.5% of the canvas
// (target 55–60%).
let glyphSide = CGFloat(canvas) * 0.70
let configured = symbol.withSymbolConfiguration(
    NSImage.SymbolConfiguration(pointSize: glyphSide, weight: .medium)
)!

// Aspect-fit the symbol into a centered square of glyphSide.
let box = NSSize(width: glyphSide, height: glyphSide)
let scale = min(box.width / configured.size.width, box.height / configured.size.height)
let fitted = NSSize(width: configured.size.width * scale, height: configured.size.height * scale)

let white = NSImage(size: fitted, flipped: false) { rect in
    configured.draw(in: rect)
    NSColor.white.setFill()
    rect.fill(using: .sourceAtop)
    return true
}
white.draw(
    at: NSPoint(x: (CGFloat(canvas) - fitted.width) / 2, y: (CGFloat(canvas) - fitted.height) / 2),
    from: .zero,
    operation: .sourceOver,
    fraction: 1.0
)
NSGraphicsContext.current = nil

// --- flatten phase: opaque CoreGraphics bitmap (no alpha in the PNG) -----------
guard let drawn = rep.cgImage else {
    fatalError("gen-app-icon: could not read back the drawn bitmap")
}
let sRGB = CGColorSpace(name: CGColorSpace.sRGB)!
// Bitmap contexts need 4 bytes/pixel, but .noneSkipLast marks the alpha as
// unused, so the CGImage — and therefore the PNG — comes out opaque.
guard let flatten = CGContext(
    data: nil,
    width: canvas,
    height: canvas,
    bitsPerComponent: 8,
    bytesPerRow: canvas * 4,
    space: sRGB,
    bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue
) else {
    fatalError("gen-app-icon: could not allocate the opaque flatten context")
}
flatten.draw(drawn, in: CGRect(x: 0, y: 0, width: canvas, height: canvas))
guard let opaque = flatten.makeImage() else {
    fatalError("gen-app-icon: flatten produced no image")
}
let finalRep = NSBitmapImageRep(cgImage: opaque)
guard let png = finalRep.representation(using: .png, properties: [:]) else {
    fatalError("gen-app-icon: PNG encoding failed")
}
do {
    try png.write(to: URL(fileURLWithPath: outputPath))
} catch {
    fatalError("gen-app-icon: could not write \(outputPath): \(error)")
}
print("gen-app-icon: wrote \(outputPath) (\(canvas)x\(canvas), opaque PNG)")
