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
        for _ in 0..<5 where !element.isHittable { app.swipeUp() }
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
        // The other provider is the user's own server.
        button(app,"flight.connect.other").tap()
        button(app,"server.save").tap()
        visible(app,"Enter an https address and a model name.")
        capture(app,"server")
        button(app,"server.done").tap()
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

    /// The same settings as on Android: who powers Halo, and what goes where.
    func testProviders() {
        let app = open("--test-paired", "--test-signed-in")
        button(app, "flight.settings").tap()
        button(app, "settings.providers")
        capture(app, "settings-top")
        button(app, "settings.providers").tap()
        visible(app, "Who should power Halo?")
        XCTAssertTrue(app.staticTexts["providers.shared"].label.contains("with ChatGPT"))
        capture(app, "providers")
        // Nothing is chosen before there is a server that works.
        button(app, "providers.self").tap()
        let address = app.textFields["server.address"].firstMatch
        XCTAssertTrue(address.waitForExistence(timeout: 6))
        address.tap()
        address.typeText("https://example.com/v1")
        button(app, "server.check").tap()
        visible(app, "Connected. 2 models.")
        let model = app.textFields["server.model"].firstMatch
        model.tap()
        model.typeText("blind")
        button(app, "server.save").tap()
        visible(app, "The model missed the key it should tap. It may not suit Halo.")
        // Behind the last letter
        model.coordinate(withNormalizedOffset: CGVector(dx: 0.95, dy: 0.5)).tap()
        model.typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: 5) + "example-model")
        button(app, "server.save").tap()
        button(app, "providers.server")
        XCTAssertTrue(app.staticTexts["providers.shared"].label.hasPrefix("Your server gets"))
        capture(app, "providers-self")
        button(app, "providers.done").tap()
        visible(app, "Self-hosted")
        visible(app, "The one you speak")
        capture(app, "settings-self")
    }
    func testMemoryAndWorkflows() {
        let app = open("--test-paired", "--test-signed-in")
        button(app, "flight.settings").tap()
        button(app, "settings.memory").tap()
        let notes = app.descendants(matching: .any)["memory.notes"].firstMatch
        XCTAssertTrue(notes.waitForExistence(timeout: 6))
        notes.tap()
        notes.typeText("Allergic to peanuts")
        capture(app, "memory")
        button(app, "memory.save").tap()
        visible(app, "1 note")
        button(app, "settings.workflows").tap()
        button(app, "workflows.add").tap()
        let title = app.textFields["workflow.title"].firstMatch
        XCTAssertTrue(title.waitForExistence(timeout: 6))
        title.tap()
        title.typeText("Lunch")
        let steps = app.descendants(matching: .any)["workflow.steps"].firstMatch
        steps.tap()
        steps.typeText("Open the food app and order my usual")
        button(app, "workflow.save").tap()
        visible(app, "Lunch")
        capture(app, "workflows")
        button(app, "workflows.done").tap()
        button(app, "settings.workflows")
        button(app, "settings.reset").tap()
        button(app, "Run setup again").tap()
        button(app, "welcome.skip").tap()
        button(app, "flight.verify").tap()
        button(app, "flight.finish")
        button(app, "flight.connect.other")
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
