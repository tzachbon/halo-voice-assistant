import CoreGraphics
import CoreML
import Foundation
import Vision

extension ScreenText {
    enum Words { case none, near(CGPoint), all }
    /// Finds text in a picture. The places need no language, so they include Hebrew. Words are only read where `words` says, because that is slow.
    /// Runs on the processor, because iOS takes the graphics chip away from an app that isn't in front.
    static func read(_ image: CGImage, screen: CGSize, words: Words) async -> ScreenText? {
        await Task.detached(priority: .userInitiated) {
            let find = VNDetectTextRectanglesRequest(), say = VNRecognizeTextRequest()
            say.recognitionLevel = .accurate
            say.usesLanguageCorrection = false
            for request in [find, say] as [VNRequest] { onProcessor(request) }
            guard (try? VNImageRequestHandler(cgImage: image).perform([find])) != nil else { return nil }
            let whole = CGRect(origin: .zero, size: screen)
            var part = whole
            if case let .near(p) = words { part = CGRect(x: 0, y: p.y - 70, width: screen.width, height: 140).intersection(whole) }
            // Vision counts from the bottom left, in fractions.
            func place(_ box: CGRect, in part: CGRect) -> CGRect {
                CGRect(x: part.minX + box.minX * part.width, y: part.minY + (1 - box.maxY) * part.height, width: box.width * part.width, height: box.height * part.height)
            }
            var places = (find.results ?? []).map { (frame: place($0.boundingBox, in: whole), words: String?.none) }
            if case .none = words { return ScreenText(places: places) }
            let scale = CGFloat(image.width) / screen.width, down = CGFloat(image.height) / screen.height
            let cut = CGRect(x: part.minX * scale, y: part.minY * down, width: part.width * scale, height: part.height * down)
            guard let piece = image.cropping(to: cut), (try? VNImageRequestHandler(cgImage: piece).perform([say])) != nil else { return ScreenText(places: places) }
            for found in say.results ?? [] {
                guard let best = found.topCandidates(1).first else { continue }
                let frame = place(found.boundingBox, in: part)
                places.removeAll { frame.insetBy(dx: -2, dy: -2).contains(CGPoint(x: $0.frame.midX, y: $0.frame.midY)) }
                places.append((frame, best.confidence >= 0.9 ? best.string : nil))
            }
            return ScreenText(places: places)
        }.value
    }
    private static func onProcessor(_ request: VNRequest) {
        guard let stages = try? request.supportedComputeStageDevices else { return }
        for (stage, devices) in stages {
            if let cpu = devices.first(where: { if case .cpu = $0 { return true }; return false }) { request.setComputeDevice(cpu, for: stage) }
        }
    }
}

extension ScreenSame.Gray {
    init?(_ image: CGImage) {
        let width = 100, height = max(1, Int((Double(image.height) / Double(image.width) * 100).rounded()))
        var pixels = [UInt8](repeating: 0, count: width * height)
        let drawn = pixels.withUnsafeMutableBytes { bytes -> Bool in
            guard let context = CGContext(data: bytes.baseAddress, width: width, height: height, bitsPerComponent: 8, bytesPerRow: width,
                                          space: CGColorSpaceCreateDeviceGray(), bitmapInfo: 0) else { return false }
            context.interpolationQuality = .low
            context.draw(image, in: CGRect(x: 0, y: 0, width: width, height: height))
            return true
        }
        guard drawn else { return nil }
        self.init(width: width, height: height, pixels: pixels)
    }
}
