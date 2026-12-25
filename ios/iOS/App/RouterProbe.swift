// Changed for Halo from Mobile Dive (Apache 2.0). See ios/NOTICE.
import Foundation
import UIKit

extension OwnServer {
    /// A whole request, the same for a call and for the test below.
    func body(_ messages: [[String: Any]], plain: Bool = false, folds: Bool = false, memory: String = "") -> [String: Any] {
        var body = options(plain: plain)
        body["messages"] = [["role": "system", "content": PhoneMove.manual(pixels: pixels, folds: folds) + memory]] + messages
        body["tools"] = PhoneMove.tools(pixels: pixels, chains: chains).map { tool -> [String: Any] in
            ["type": "function", "function": tool.filter { $0.key != "type" }]
        }
        return body
    }
}

/// One tap on a drawn keypad, asked for the way a call does. It shows whether a
/// model sees, uses tools and counts as expected before a call depends on it.
enum RouterProbe {
    enum Outcome: Equatable {
        case hit(seconds: Double)
        /// Right, once its numbers are read the other way.
        case turned(pixels: Bool)
        case missed
        case failed(String)
    }
    private static let target = (column: 2, row: 1), columns = 3, rows = 4

    static func run(_ server: OwnServer, key: String) async -> Outcome {
        guard let image = keypad().cgImage, let photo = ScreenPatch.photo(image, tall: 1024) else { return .missed }
        let size = (Double(photo.width), Double(photo.height))
        let ask: [[String: Any]] = [["role": "user", "content": [
            ["type": "text", "text": "Tap the 6." + (server.pixels ? " The screen now, \(photo.width) by \(photo.height) pixels:" : " The screen now:")],
            ["type": "image_url", "image_url": ["url": "data:image/jpeg;base64," + photo.data.base64EncodedString()]],
        ] as [[String: Any]]]]
        var answer: [String: Any]?, spent = 0.0
        for plain in [false, true] {
            var body = server.body(ask, plain: plain)
            body["stream"] = false
            guard let request = try? ServerLink.request(server.address, "/chat/completions", key: key, body: body, timeout: 30) else { return .failed("Enter an https address first.") }
            let start = ContinuousClock.now
            guard let (data, response) = try? await ServerLink.http.data(for: request) else { return .failed("Your server didn’t answer.") }
            spent = (ContinuousClock.now - start) / .seconds(1)
            answer = try? JSONSerialization.jsonObject(with: data) as? [String: Any]
            let status = (response as? HTTPURLResponse)?.statusCode ?? 0
            if status == 200, answer?["error"] == nil, plain || (answer?["choices"] as? [[String: Any]])?.first?["finish_reason"] as? String != "length" { break }
            if !plain, [200, 400, 422].contains(status) { continue }
            return .failed(RouterCall.Refusal(status: status == 200 ? 500 : status).fault.message + " HTTP \(status).")
        }
        let message = (answer?["choices"] as? [[String: Any]])?.first?["message"] as? [String: Any]
        guard let call = (message?["tool_calls"] as? [[String: Any]])?.first?["function"] as? [String: Any],
              let name = call["name"] as? String, let arguments = call["arguments"] as? String else { return .missed }
        func right(_ pixels: Bool) -> Bool {
            guard case .tap(let x, let y) = PhoneMove.read(name, arguments, size: pixels ? size : (1000, 1000)) else { return false }
            return spot(target.column, target.row).contains(CGPoint(x: x, y: y))
        }
        return right(server.pixels) ? .hit(seconds: spent) : right(!server.pixels) ? .turned(pixels: !server.pixels) : .missed
    }

    /// Where a key is, as fractions of the screen. The six is off center, so
    /// pixels and thousandths land in different places.
    private static func spot(_ column: Int, _ row: Int) -> CGRect {
        CGRect(x: 0.08 + 0.3 * Double(column), y: 0.4 + 0.12 * Double(row), width: 0.24, height: 0.1)
    }
    private static func keypad() -> UIImage {
        let size = CGSize(width: 603, height: 1311), format = UIGraphicsImageRendererFormat()
        format.scale = 2
        return UIGraphicsImageRenderer(size: size, format: format).image { context in
            UIColor.white.setFill()
            context.fill(CGRect(origin: .zero, size: size))
            for row in 0..<rows {
                for column in 0..<columns {
                    let part = spot(column, row)
                    let box = CGRect(x: part.minX * size.width, y: part.minY * size.height, width: part.width * size.width, height: part.height * size.height)
                    UIColor(white: 0.9, alpha: 1).setFill()
                    UIBezierPath(roundedRect: box, cornerRadius: 28).fill()
                    let sign = NSAttributedString(string: ["1", "2", "3", "4", "5", "6", "7", "8", "9", "*", "0", "#"][row * columns + column],
                                                  attributes: [.font: UIFont.systemFont(ofSize: 58), .foregroundColor: UIColor.black])
                    let bounds = sign.size()
                    sign.draw(at: CGPoint(x: box.midX - bounds.width / 2, y: box.midY - bounds.height / 2))
                }
            }
        }
    }
}
