// Changed for Halo from Mobile Dive (Apache 2.0). See ios/NOTICE.
import XCTest

@MainActor final class UI: XCTestCase {
    func open(_ args: String...) -> XCUIApplication {
        continueAfterFailure = false
        let app = XCUIApplication()
        app.launchArguments = args
        app.launch()
        // Active states intentionally hide Settings. Wait for the relevant
        // view rather than requiring a hidden control in their AX tree.
        if !args.isEmpty, !args.contains("--test-preview") {
            XCTAssertTrue(app.buttons["flight.settings"].firstMatch.waitForExistence(timeout: 12))
        }
        return app
    }
    @discardableResult
    func button(_ app: XCUIApplication, _ name: String) -> XCUIElement {
        let element = app.buttons[name].firstMatch
        XCTAssertTrue(element.waitForExistence(timeout: 6), name)
        if !element.isHittable { app.swipeUp() }
        XCTAssertTrue(element.isHittable && element.isEnabled, name)
        return element
    }
    func visible(_ app: XCUIApplication, _ text: String, _ why: String = "") {
        XCTAssertTrue(app.staticTexts[text].firstMatch.waitForExistence(timeout: 8), why.isEmpty ? text : why)
    }
    func capture(_ app: XCUIApplication, _ name: String) {
        let image = XCTAttachment(data: app.screenshot().pngRepresentation, uniformTypeIdentifier: "public.png")
        image.name = "flight-" + name
        image.lifetime = .keepAlways
        add(image)
    }
    /// Coming back during a call is for answering. Only Stop ends it.
    func testAnsweringDuringCall() {
        let app = open("--test-paired", "--test-signed-in", "--test-preview", "asking")
        visible(app, "Allow this step?")
        XCTAssertTrue(app.staticTexts["flight.ask"].label.contains("Send “Running ten minutes late” to Sam"))
        button(app, "flight.deny")
        button(app, "flight.stop")
        capture(app, "asking")
        button(app, "flight.allow").tap()
        visible(app, "You said yes.")
        button(app, "flight.stop")
        app.terminate()

        let talk = open("--test-paired", "--test-signed-in", "--test-preview", "question")
        defer { talk.terminate() }
        visible(talk, "I’m listening")
        XCTAssertTrue(talk.staticTexts["flight.said"].label.hasSuffix("Which one should I book?"))
        let field = talk.descendants(matching: .any)["flight.reply"].firstMatch
        XCTAssertTrue(field.waitForExistence(timeout: 6))
        XCTAssertFalse(talk.buttons["flight.send"].isEnabled)
        capture(talk, "question")
        field.tap()
        field.typeText("The later one")
        button(talk, "flight.send").tap()
        visible(talk, "You wrote: The later one")
        button(talk, "flight.stop").tap()
        button(talk, "flight.start")
    }

    func testPairingRecovery() {
        let app=open("--test-paired","--test-signed-in","--test-repair","--test-missing")
        defer {app.terminate()}
        // The check runs by itself when setup isn't finished.
        visible(app,"Pair this iPhone again")
        button(app,"flight.repair")
        capture(app,"reconnect")
        button(app,"flight.repair").tap()
        visible(app,"Controls verified")
        button(app,"flight.finish")
        XCTAssertFalse(app.buttons["flight.start"].exists)
    }
    /// A failure names itself, says what to do and offers a private report.
    func testFaultExplainsItself() {
        let app=open("--test-paired","--test-signed-in","--test-not-found")
        defer {app.terminate()}
        button(app,"flight.settings").tap()
        button(app,"flight.guide").tap()
        button(app,"flight.verify").tap()
        visible(app,"Controls aren’t running")
        XCTAssertTrue(app.descendants(matching:.any).matching(NSPredicate(format:"label BEGINSWITH %@","Step 1. Check that Developer Mode is on")).firstMatch.waitForExistence(timeout:6))
        let details=button(app,"flight.fault.details")
        XCTAssertTrue(details.label.contains("MD-31"))
        XCTAssertGreaterThanOrEqual(details.frame.height,44)
        capture(app,"fault")
        details.tap()
        let report=app.staticTexts["flight.fault.report"].firstMatch
        XCTAssertTrue(report.waitForExistence(timeout:6))
        XCTAssertTrue(report.label.contains("greeting no-answer port 49152"))
        XCTAssertTrue(app.buttons["flight.fault.guide"].exists || app.links["flight.fault.guide"].exists)
        button(app,"flight.fault.share")
        button(app,"flight.fault.copy").tap()
        XCTAssertTrue(app.buttons["Copied"].firstMatch.waitForExistence(timeout:4))
        capture(app,"report")
        button(app,"flight.fault.done").tap()
        button(app,"flight.verify").tap()
        visible(app,"Controls verified")
        XCTAssertFalse(app.buttons["flight.fault.details"].exists)
    }
    func testGuestPairingAndAccountEntry() {
        let app = open()
        defer { app.terminate() }
        // The simulator is new, so the first pages come first.
        for page in ["welcome","welcome-work","welcome-share"] {
            button(app,"welcome.next")
            sleep(page == "welcome-work" ? 6 : 2)
            capture(app,page)
            button(app,"welcome.next").tap()
        }
        visible(app,"Pair this iPhone")
        XCTAssertFalse(app.buttons["flight.start"].exists)
        button(app,"flight.pair")
        capture(app,"guest")
        button(app,"flight.help").tap()
        button(app,"flight.done")
        capture(app,"help")
        button(app,"flight.done").tap()
        button(app,"flight.pair").tap()
        visible(app,"Controls verified")
        button(app,"flight.connect")
        visible(app,"Connect ChatGPT to use Halo.")
        visible(app,"Independent app. Sign-in may say Codex.")
        XCTAssertFalse(app.buttons["test.closeLogin"].exists)
        capture(app,"connect")
        // The other account explains itself before anything opens.
        button(app,"flight.connect.other").tap()
        button(app,"router.connect")
        capture(app,"openrouter")
        button(app,"router.done").tap()
        button(app,"flight.connect").tap()
        button(app,"test.closeLogin").tap()
        button(app,"flight.connect")
        XCTAssertFalse(app.buttons["flight.start"].exists)
    }
    func testKeyboardChoice() {
        let app = open("--test-paired", "--test-signed-in")
        button(app, "flight.settings").tap()
        button(app, "flight.keyboard").tap()
        let search = app.searchFields.firstMatch
        XCTAssertTrue(search.waitForExistence(timeout: 5))
        search.tap()
        search.typeText("Turkish")
        button(app, "Turkish Q (PC)")
        capture(app, "keyboard-search")
        button(app, "Turkish Q (PC)").tap()
        XCTAssertTrue(button(app, "flight.keyboard").label.contains("Turkish Q (PC)"))
        button(app, "flight.keyboard").tap()
        button(app, "On-screen keyboard").tap()
        XCTAssertTrue(button(app, "flight.keyboard").label.contains("On-screen keyboard"))
    }

    /// The choice, what it means and the model behind it have to agree.
    func testChoosingYourAI() {
        let app = open("--test-paired", "--test-signed-in")
        button(app, "flight.settings").tap()
        button(app, "settings.brain").tap()
        visible(app, "OpenAI hears you and sees your screen.")
        capture(app, "ai-skydive")
        button(app, "ai.mix").tap()
        visible(app, "Balanced")
        capture(app, "ai-mix")
        app.sliders["ai.tradeoff"].adjust(toNormalizedSliderPosition: 0)
        visible(app, "Fastest")
        app.sliders["ai.tradeoff"].adjust(toNormalizedSliderPosition: 1)
        visible(app, "Most careful")
        app.swipeUp()
        capture(app, "ai-mix-lower")
        button(app, "ai.hands").tap()
        visible(app, "Tested on an iPhone screen")
        capture(app, "ai-models")
        app.navigationBars["Sees and taps"].buttons.firstMatch.tap()
        button(app, "ai.advanced").tap()
        button(app, "ai.model.test").tap()
        let elapsed = 1.2.formatted(.number.precision(.fractionLength(1)))
        visible(app, "Hit the target in \(elapsed) s.")
        capture(app, "ai-advanced")
        // Half a sentence of JSON is left out rather than sent.
        let json = app.descendants(matching: .any)["ai.json"].firstMatch
        for _ in 0..<3 where !json.isHittable { app.swipeUp() }
        json.tap()
        json.typeText("{\"top_p\":")
        visible(app, "Not valid JSON yet, so it’s left out.")
        json.typeText("0.9}")
        XCTAssertTrue(app.staticTexts["Not valid JSON yet, so it’s left out."].waitForNonExistence(timeout: 4))
        app.swipeDown()
        app.swipeUp()
        capture(app, "ai-advanced-lower")
        app.navigationBars["Advanced"].buttons.firstMatch.tap()
        visible(app, "1 changed")
        button(app, "ai.done").tap()
        visible(app, "Your own mix with Claude Opus 5.6")
        capture(app, "ai-settings")
    }
    func testForegroundTouch() {
        let app = open("--test-paired")
        defer { app.terminate() }
        button(app,"flight.settings").tap()
        button(app,"flight.test")
        capture(app,"settings")
        button(app,"flight.test").tap()
        button(app,"Test one tap")
        capture(app,"tap")
        button(app,"Test one tap").tap()
        visible(app,"No verified tap","A positive transport response is not an actual tap")
        button(app,"Test one tap").tap()
        visible(app,"Testing")
        app.buttons["Cancel"].firstMatch.tap()
        visible(app,"Test stopped")
        // The app waits six seconds for a touch. A slow Mac can need more, so it gets three tries.
        let target = app.images["Local touch target"].firstMatch.frame, whole = app.frame
        let middle = app.coordinate(withNormalizedOffset: CGVector(dx: target.midX / whole.width, dy: target.midY / whole.height))
        for _ in 0..<3 where !app.staticTexts["Touch verified"].exists {
            button(app,"Test one tap").tap()
            visible(app,"Testing")
            middle.tap()
            _ = app.staticTexts["Touch verified"].waitForExistence(timeout: 9)
        }
        visible(app,"Touch verified","Only the actual event can confirm")
        capture(app,"target")
        app.navigationBars["Test one tap"].buttons.firstMatch.tap()
        // Setup checked the controls by itself when the app opened.
        button(app,"flight.connect")
    }
    func testCheckCannotStartSharing() {
        let app = open("--test-paired","--test-signed-in")
        defer { app.terminate() }
        if app.buttons["flight.skip"].exists { button(app,"flight.skip").tap() }
        button(app,"flight.settings").tap()
        button(app,"flight.check").tap()
        visible(app,"Controls verified")
        button(app,"flight.start")
        XCTAssertFalse(app.buttons["flight.stop"].exists)
        XCTAssertFalse(app.staticTexts["Share your screen"].exists)
    }
    func testErrorRecoveryAndSharingCancel() {
        let app = open("--test-paired","--test-signed-in","--test-error")
        defer { app.terminate() }
        if app.buttons["flight.skip"].exists { button(app,"flight.skip").tap() }
        if app.buttons["flight.dismiss"].exists {button(app,"flight.dismiss").tap()}
        visible(app,"Ready when you are")
        button(app,"flight.start")
        capture(app,"ready")
        button(app,"flight.start").tap()
        visible(app,"Share your screen")
        capture(app,"sharing")
        let settings = app.buttons["flight.settings"].firstMatch
        XCTAssertTrue(!settings.exists || !settings.isHittable)
        button(app,"flight.stop").tap()
        button(app,"flight.start")
    }
}
