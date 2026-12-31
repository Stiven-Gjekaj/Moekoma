// Makes all the brand files of Moekoma from one vector, logo-full.svg.
// Change logo-full.svg only. Then run this script in this folder: swift render.swift
import AppKit

let root = URL(fileURLWithPath: FileManager.default.currentDirectoryPath)
let res = root.appendingPathComponent("../../app/src/main/res").standardized
let logo = try! String(contentsOf: root.appendingPathComponent("logo-full.svg"), encoding: .utf8)

/// Replaces the one part of the text that agrees with the pattern. It stops when there is not one part only.
func replace(_ pattern: String, in text: String, with new: String) -> String {
    let regex = try! NSRegularExpression(pattern: pattern, options: [.anchorsMatchLines])
    let range = NSRange(text.startIndex..., in: text)
    precondition(regex.numberOfMatches(in: text, range: range) == 1, "Not one match for \(pattern)")
    return regex.stringByReplacingMatches(in: text, range: range, withTemplate: NSRegularExpression.escapedTemplate(for: new))
}

/// The logo for a light page: the word is black, and a thin black line closes the pale edges of the mark.
/// The background stays transparent. The line is on the clip, so one half of its width shows.
let light: String = {
    let outline = logo.components(separatedBy: "<clipPath id=\"squircle\">")[1].components(separatedBy: "\"")[1]
    let svg = replace("^ *#wordmark \\{.*\\n", in: logo,
                      with: "    #edge { fill: none; stroke: #000000; stroke-width: 12; }\n    #wordmark { fill: #000000; }\n")
    return replace("^  </g>\\n  <g id=\"wordmark\">", in: svg,
                   with: "    <path id=\"edge\" d=\"\(outline)\"/>\n  </g>\n  <g id=\"wordmark\">")
}()

/// The mark with no word. The squircle fills the image.
let mark: String = {
    var svg = replace("viewBox=\"[^\"]*\"", in: logo, with: "viewBox=\"307 163 640 640\"")
    for name in ["background", "wordmark", "spark"] { svg = replace("^ *#\(name) \\{.*\\n", in: svg, with: "") }
    svg = replace("^ *<rect id=\"background\"[^>]*/>\\n", in: svg, with: "")
    svg = replace("^ *<g id=\"wordmark\">[\\s\\S]*?</g>\\n", in: svg, with: "")
    svg = replace("^ *<path id=\"spark\"[^>]*/>\\n", in: svg, with: "")
    return svg
}()

func context(_ size: Int) -> CGContext {
    CGContext(data: nil, width: size, height: size, bitsPerComponent: 8, bytesPerRow: size * 4,
              space: CGColorSpace(name: CGColorSpace.sRGB)!, bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)!
}

/// The vector in a square of `size` pixels. `fill` is the part of the square that the vector takes.
func square(_ svg: String, _ size: Int, fill: CGFloat = 1, background: CGColor? = nil) -> CGImage {
    let ctx = context(size)
    if let background {
        ctx.setFillColor(background)
        ctx.fill(CGRect(x: 0, y: 0, width: size, height: size))
    }
    let side = CGFloat(size) * fill, edge = (CGFloat(size) - side) / 2
    NSGraphicsContext.current = NSGraphicsContext(cgContext: ctx, flipped: false)
    NSImage(data: Data(svg.utf8))!.draw(in: CGRect(x: edge, y: edge, width: side, height: side))
    return ctx.makeImage()!
}

/// A white mark on a transparent background, for the themed icon of Android 13.
/// The light of a pixel becomes its alpha: cream is solid, green is softer, and black is transparent.
func monochrome(_ size: Int, fill: CGFloat) -> CGImage {
    let ctx = context(size)
    ctx.draw(square(mark, size, fill: fill), in: CGRect(x: 0, y: 0, width: size, height: size))
    let data = ctx.data!.bindMemory(to: UInt8.self, capacity: size * size * 4)
    let cream = 0xFB + 0xF4 + 0xED
    for i in 0..<(size * size) {
        let p = i * 4
        let light = Int(data[p]) + Int(data[p + 1]) + Int(data[p + 2])
        let a = UInt8(min(255, light * 255 / cream))
        for c in 0..<4 { data[p + c] = a }
    }
    return ctx.makeImage()!
}

func write(_ image: CGImage, _ path: URL) {
    try! NSBitmapImageRep(cgImage: image).representation(using: .png, properties: [:])!.write(to: path)
}

try! light.write(to: root.appendingPathComponent("logo-full-light.svg"), atomically: true, encoding: .utf8)
try! mark.write(to: root.appendingPathComponent("mark.svg"), atomically: true, encoding: .utf8)

let black = CGColor(srgbRed: 0, green: 0, blue: 0, alpha: 1)
write(square(logo, 1254), root.appendingPathComponent("logo-full.png"))
write(square(mark, 1024, background: black), root.appendingPathComponent("icon-1024.png"))
write(square(mark, 512, background: black), root.appendingPathComponent("icon-512.png"))
write(square(mark, 600, background: black), root.appendingPathComponent("mark.png"))
// The mark has dark lines, so it keeps the black of the icon on the paper look too.
write(square(mark, 600, background: black), res.appendingPathComponent("drawable-nodpi/mark.png"))

// An adaptive icon is 108 dp. The launcher shows the middle 72 dp, and a mask can cut to 66 dp.
let densities = [("mdpi", 1.0), ("hdpi", 1.5), ("xhdpi", 2.0), ("xxhdpi", 3.0), ("xxxhdpi", 4.0)]
for (name, scale) in densities {
    let folder = res.appendingPathComponent("mipmap-\(name)")
    let layer = Int(108 * scale)
    write(square(mark, layer, fill: 0.6), folder.appendingPathComponent("ic_launcher_foreground.png"))
    write(monochrome(layer, fill: 0.6), folder.appendingPathComponent("ic_launcher_monochrome.png"))
    // The icon for a launcher that does not take adaptive icons: the mark fills the square.
    write(square(mark, Int(48 * scale), background: black), folder.appendingPathComponent("ic_launcher.png"))
}
