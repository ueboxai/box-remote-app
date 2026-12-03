import XCTest

/// Drives the app against a real paired computer. Skipped unless `REBOX_LIVE=1` reaches the test runner
/// (`TEST_RUNNER_REBOX_LIVE=1 xcodebuild test …`), because it creates a chat on that computer.
final class LiveHostTests: XCTestCase {
    private let app = XCUIApplication()

    override func setUpWithError() throws {
        try XCTSkipUnless(ProcessInfo.processInfo.environment["REBOX_LIVE"] == "1", "Needs a paired computer")
        continueAfterFailure = false
        app.launch()
    }

    private func shot(_ name: String) {
        let attachment = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
        attachment.name = name
        attachment.lifetime = .keepAlways
        add(attachment)
    }

    func testBrowseAndSend() throws {
        XCTAssertTrue(app.buttons.matching(identifier: "chatRow").firstMatch.waitForExistence(timeout: 20), "chat list didn't load")
        shot("1-list")
        let composer = app.descendants(matching: .any).matching(identifier: "composer").firstMatch

        let newChat = app.buttons["newChat"]
        XCTAssertTrue(newChat.waitForExistence(timeout: 10))
        newChat.tap()
        XCTAssertTrue(composer.waitForExistence(timeout: 10))
        composer.tap()
        composer.typeText("只回复两个字：收到")
        shot("3-draft")
        app.buttons["send"].tap()

        // The run streams in; the reply starts with 收到 (the question itself doesn't)
        let reply = app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH '收到'")).firstMatch
        XCTAssertTrue(reply.waitForExistence(timeout: 120), "no reply")
        sleep(5)
        shot("4-reply")
        let tree = XCTAttachment(string: app.debugDescription)
        tree.name = "tree"
        tree.lifetime = .keepAlways
        add(tree)
    }
}
