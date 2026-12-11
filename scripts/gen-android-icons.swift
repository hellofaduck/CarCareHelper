#!/usr/bin/env swift
// gen-android-icons.swift — renders the CarCareHelper launcher icon foreground
// layers for the Android adaptive icon (minSdk 26).
//
// Output (written into app/src/main/res/, the res root is resolved relative to
// this script, no arguments needed):
//   mipmap-mdpi/ic_launcher_foreground.png     (108 px)
//   mipmap-hdpi/ic_launcher_foreground.png     (162 px)
//   mipmap-xhdpi/ic_launcher_foreground.png    (216 px)
//   mipmap-xxhdpi/ic_launcher_foreground.png   (324 px)
//   mipmap-xxxhdpi/ic_launcher_foreground.png  (432 px)
//
// Design: matches the iOS brand icon (scripts/gen-app-icon.swift) — the white
// SF Symbol "wrench.and.screwdriver" (medium weight) on transparency. The
// background color lives in values/ic_launcher_background.xml (Petrol40
// #00697B) and is composited by the launcher; the PNG layers here are
// glyph-only. Also used as the themed-icon (android:monochrome) source, which
// reads only the alpha channel — white ink keeps that working.
//
// Geometry (adaptive-icon dp, 108x108 layer):
// - The launcher masks away the outer sixth on each side; the visible circle
//   is ~72 dp across.
// - "Ink footprint" follows the gen-app-icon.swift convention: the LINEAR
//   extent of the ink bounding box relative to the canvas (the iOS icon's
//   ~57.5% is bbox/canvas, not painted-area fraction — thin SF Symbol strokes
//   paint only ~a tenth of the canvas in area).
// - The glyph is auto-fit (measured, then scaled) under two constraints, and
//   the tighter one wins:
//     1. hard: every ink pixel stays within the 32 dp radius around the layer
//        center — inside the 66 dp safe-zone circle (1 dp margin), so no mask
//        can crop the glyph;
//     2. brand: the ink bbox spans at most 55% of the full 108 dp layer (the
//        45-55% band from the icon spec).
//   For this glyph the safe zone binds and the footprint lands at ~47-48%.
//   (Matching the iOS icon's relative weight exactly is impossible on
//   Android: the mask consumes a third of the layer, so foreground art must
//   be larger in layer terms than on iOS to look equal on screen.)
//   The ink is centered optically, by its centroid.
//
// Determinism: pure geometry + a fixed symbol/weight; no timestamps or other
// volatile data end up in the pixels. Re-running on the same macOS version
// reproduces byte-identical PNGs (a newer OS may ship tweaked SF Symbol
// outlines — regenerate and re-commit in that case).
//
// Generation route (AppKit + CoreGraphics, host `swift scripts/...` — same
// precedent as gen-app-icon.swift; the Android build itself stays in Docker):
// 1. Render the symbol once into an offscreen white-glyph NSImage
//    (vector-backed: draw + sourceAtop white fill, so the tint lands only on
//    the glyph's alpha).
// 2. Measure that rendering's ink (alpha threshold 0.5) at a reference scale.
// 3. Draw it vector-fresh into each density's transparent NSBitmapImageRep at
//    the measured scale/offset (no raster upscaling), and save as PNG.
//
// Usage: swift scripts/gen-android-icons.swift [resRoot]

import AppKit

// --- brand constants (keep in sync with scripts/gen-app-icon.swift) -----------
let glyphName = "wrench.and.screwdriver"

// --- adaptive-icon geometry in dp ---------------------------------------------
let layerDp: CGFloat = 108          // adaptive-icon canvas (foreground layer)
let safeRadiusDp: CGFloat = 33      // safe-zone circle radius (66 dp diameter)
let fitRadiusDp: CGFloat = 32       // ink fit radius (1 dp margin inside safe zone)
let linearFootprint: CGFloat = 0.55 // brand target: ink bbox / full layer
let visibleDiameterDp: CGFloat = 72 // typical launcher mask circle
let referencePxPerDp: CGFloat = 20  // measurement resolution
let alphaThreshold: CGFloat = 0.5   // ink if alpha > 0.5

let densities: [(folder: String, pxPerDp: CGFloat)] = [
    ("mipmap-mdpi", 1),    // 108 px
    ("mipmap-hdpi", 1.5),  // 162 px
    ("mipmap-xhdpi", 2),   // 216 px
    ("mipmap-xxhdpi", 3),  // 324 px
    ("mipmap-xxxhdpi", 4), // 432 px
]

// --- resolve output root -------------------------------------------------------
let scriptURL = URL(fileURLWithPath: #filePath)
let defaultResRoot = scriptURL
    .deletingLastPathComponent()          // scripts/
    .appendingPathComponent("../app/src/main/res")
let resRoot = URL(fileURLWithPath: CommandLine.arguments.count > 1
    ? CommandLine.arguments[1]
    : defaultResRoot.path).standardizedFileURL

// --- render the white glyph once (vector-backed, like gen-app-icon.swift) -----
guard let symbol = NSImage(systemSymbolName: glyphName, accessibilityDescription: nil) else {
    fatalError("gen-android-icons: system symbol '\(glyphName)' unavailable")
}
// Aspect-fit reference box: the safe-zone square at reference resolution.
let referenceBoxSide = safeRadiusDp * 2 * referencePxPerDp // 1320 px
let configured = symbol.withSymbolConfiguration(
    NSImage.SymbolConfiguration(pointSize: referenceBoxSide, weight: .medium)
)!
let fitted = NSSize(
    width: referenceBoxSide * min(1, referenceBoxSide / configured.size.width),
    height: referenceBoxSide * min(1, referenceBoxSide / configured.size.height)
)
// White tint lands only where the glyph's alpha is (sourceAtop), so the image
// carries the exact ink/alpha this script measures and re-draws per density.
let whiteGlyph = NSImage(size: fitted, flipped: false) { rect in
    configured.draw(in: rect)
    NSColor.white.setFill()
    rect.fill(using: .sourceAtop)
    return true
}

// --- measure the ink at reference scale ----------------------------------------
let measureW = Int(fitted.width.rounded(.up))
let measureH = Int(fitted.height.rounded(.up))
guard let rep = NSBitmapImageRep(
    bitmapDataPlanes: nil,
    pixelsWide: measureW,
    pixelsHigh: measureH,
    bitsPerSample: 8,
    samplesPerPixel: 4,
    hasAlpha: true,
    isPlanar: false,
    colorSpaceName: .deviceRGB,
    bytesPerRow: 0,
    bitsPerPixel: 0
) else {
    fatalError("gen-android-icons: could not allocate the measurement bitmap")
}
NSGraphicsContext.saveGraphicsState()
let measureContext = NSGraphicsContext(bitmapImageRep: rep)!
NSGraphicsContext.current = measureContext
whiteGlyph.draw(in: NSRect(origin: .zero, size: fitted))
NSGraphicsContext.restoreGraphicsState()

var inkPixels = 0
var sumX = 0.0, sumY = 0.0
var minX = measureW, maxX = -1, minY = measureH, maxY = -1
for y in 0..<measureH {
    for x in 0..<measureW {
        guard let color = rep.colorAt(x: x, y: y), color.alphaComponent > alphaThreshold else { continue }
        inkPixels += 1
        sumX += Double(x); sumY += Double(y)
        minX = min(minX, x); maxX = max(maxX, x)
        minY = min(minY, y); maxY = max(maxY, y)
    }
}
guard inkPixels > 0 else {
    fatalError("gen-android-icons: '\(glyphName)' rendered no ink")
}
let inkCount = CGFloat(inkPixels)
// Optical center = ink centroid; all radial limits are measured from it, so
// the placed glyph honors them exactly (top-left scan coords throughout).
let inkCenter = CGPoint(x: CGFloat(sumX) / inkCount, y: CGFloat(sumY) / inkCount)
var maxSqDist = 0.0
for y in 0..<measureH {
    for x in 0..<measureW {
        guard let color = rep.colorAt(x: x, y: y), color.alphaComponent > alphaThreshold else { continue }
        let dx = Double(x) - inkCenter.x, dy = Double(y) - inkCenter.y
        maxSqDist = max(maxSqDist, dx * dx + dy * dy)
    }
}
let maxDist = CGFloat(maxSqDist.squareRoot())

// Scale: hard safe-zone bound AND the brand linear-footprint target.
let referenceToDp = 1 / referencePxPerDp
let inkRadiusDp = maxDist * referenceToDp
let bboxWRefDp = CGFloat(maxX - minX + 1) * referenceToDp
let bboxHRefDp = CGFloat(maxY - minY + 1) * referenceToDp
let radiusScale = fitRadiusDp / inkRadiusDp
let footprintScale = linearFootprint * layerDp / max(bboxWRefDp, bboxHRefDp)
let inkScale = min(radiusScale, footprintScale)

// --- report (dp units) ----------------------------------------------------------
let dpPerRefPx = referenceToDp
let inkAreaDp2 = inkCount * dpPerRefPx * dpPerRefPx
let visibleAreaDp2 = CGFloat.pi * visibleDiameterDp * visibleDiameterDp / 4
let layerAreaDp2 = layerDp * layerDp
let bboxWdp = bboxWRefDp * inkScale
let bboxHdp = bboxHRefDp * inkScale
let inkRadiusFinalDp = inkRadiusDp * inkScale
print("gen-android-icons: ink bbox \(String(format: "%.1f", bboxWdp))x\(String(format: "%.1f", bboxHdp)) dp on the 108 dp layer (linear footprint \(String(format: "%.1f", max(bboxWdp, bboxHdp) / layerDp * 100))%), ink radius \(String(format: "%.1f", inkRadiusFinalDp)) dp (safe radius \(Int(safeRadiusDp)) dp) -> scale \(String(format: "%.3f", inkScale))")
print(String(format: "gen-android-icons: painted ink covers %.1f%% of the visible %.0f dp circle, %.1f%% of the full 108 dp layer (thin strokes: area is informational, footprint is linear)",
             inkAreaDp2 / visibleAreaDp2 * 100, visibleDiameterDp, inkAreaDp2 / layerAreaDp2 * 100))

// --- render each density ---------------------------------------------------------
// Coordinate care: the bitmap scan above is top-left-origin; NSGraphicsContext
// drawing is bottom-left-origin. inkCenter/offsets are converted per axis.
for density in densities {
    let layerPx = Int(layerDp * density.pxPerDp) // 108 dp canvas
    let pxPerDp = density.pxPerDp

    guard let layerRep = NSBitmapImageRep(
        bitmapDataPlanes: nil,
        pixelsWide: layerPx,
        pixelsHigh: layerPx,
        bitsPerSample: 8,
        samplesPerPixel: 4,
        hasAlpha: true,
        isPlanar: false,
        colorSpaceName: .deviceRGB,
        bytesPerRow: 0,
        bitsPerPixel: 0
    ) else {
        fatalError("gen-android-icons: could not allocate the \(layerPx)x\(layerPx) layer bitmap")
    }
    NSGraphicsContext.saveGraphicsState()
    let layerContext = NSGraphicsContext(bitmapImageRep: layerRep)!
    NSGraphicsContext.current = layerContext
    // Transparent background by design — the launcher composites the color.

    // Glyph rect: ink center at the layer center, ink scaled by inkScale.
    let glyphW = fitted.width * inkScale * pxPerDp * dpPerRefPx
    let glyphH = fitted.height * inkScale * pxPerDp * dpPerRefPx
    let centerRefToLayerPx = inkScale * pxPerDp * dpPerRefPx
    // inkCenter in glyph-image coords (top-left origin):
    let inkCX = inkCenter.x * centerRefToLayerPx
    let inkCYTop = inkCenter.y * centerRefToLayerPx     // measured from glyph top
    let originX = CGFloat(layerPx) / 2 - inkCX
    let originY = CGFloat(layerPx) / 2 - glyphH + inkCYTop // convert to bottom-left origin
    whiteGlyph.draw(
        in: NSRect(x: originX, y: originY, width: glyphW, height: glyphH),
        from: .zero,
        operation: .sourceOver,
        fraction: 1.0
    )
    NSGraphicsContext.restoreGraphicsState()

    let folder = resRoot.appendingPathComponent(density.folder, isDirectory: true)
    do {
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        let out = folder.appendingPathComponent("ic_launcher_foreground.png")
        guard let png = layerRep.representation(using: .png, properties: [:]) else {
            fatalError("gen-android-icons: PNG encoding failed for \(density.folder)")
        }
        try png.write(to: out)
        print("gen-android-icons: wrote \(out.path) (\(layerPx)x\(layerPx))")
    } catch {
        fatalError("gen-android-icons: could not write \(density.folder): \(error)")
    }
}
print("gen-android-icons: done")
