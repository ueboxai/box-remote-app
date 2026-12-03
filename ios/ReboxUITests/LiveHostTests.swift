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

    /// Looks around without sending anything: a project chat, its file changes, the "+" sheet
    func testFeatureTour() throws {
        XCTAssertTrue(app.buttons.matching(identifier: "chatRow").firstMatch.waitForExistence(timeout: 20))
        let project = app.buttons.matching(identifier: "projectRow").firstMatch
        XCTAssertTrue(project.waitForExistence(timeout: 5))
        project.tap()
        sleep(1)
        let rows = app.buttons.matching(identifier: "chatRow")
        let row = try XCTUnwrap((0..<rows.count).map { rows.element(boundBy: $0) }.first { $0.isHittable })
        row.tap()
        sleep(5)
        shot("t1-project-chat")
        let team = app.buttons["teamStrip"]
        if team.exists {
            team.tap()
            sleep(2)
            shot("t2-team")
            app.swipeDown(velocity: .fast)
            sleep(1)
        }
        let changes = app.buttons.matching(identifier: "changes")
        if changes.count > 0, let last = (0..<changes.count).map({ changes.element(boundBy: $0) }).last(where: { $0.isHittable }) {
            last.tap()
            sleep(2)
            shot("t3-changes")
            let file = app.cells.firstMatch
            if file.waitForExistence(timeout: 3) {
                file.tap()
                sleep(3)
                shot("t4-diff")
            }
            app.swipeDown(velocity: .fast)
            sleep(1)
        }
        let plus = app.buttons["attach"]
        if plus.waitForExistence(timeout: 3) {
            plus.tap()
            sleep(2)
            shot("t5-insert")
        }
    }

    /// Sends a photo from the simulator's library in a new chat
    func testSendPhoto() throws {
        let newChat = app.buttons["newChat"]
        XCTAssertTrue(newChat.waitForExistence(timeout: 20))
        newChat.tap()
        let plus = app.buttons["attach"]
        XCTAssertTrue(plus.waitForExistence(timeout: 10))
        plus.tap()
        let photos = app.buttons.matching(NSPredicate(format: "label == '照片' OR label == 'Photos'")).firstMatch
        XCTAssertTrue(photos.waitForExistence(timeout: 5))
        photos.tap()
        sleep(4)
        shot("p1-picker")
        // The picker runs out of process; tap the first photo, then the check mark at the top right
        app.coordinate(withNormalizedOffset: CGVector(dx: 0.16, dy: 0.44)).tap()
        sleep(1)
        app.coordinate(withNormalizedOffset: CGVector(dx: 0.89, dy: 0.153)).tap()
        sleep(4)
        shot("p2-attached")
        let composer = app.descendants(matching: .any).matching(identifier: "composer").firstMatch
        XCTAssertTrue(composer.waitForExistence(timeout: 10))
        composer.tap()
        sleep(1)
        composer.typeText("这张图主要是什么颜色？只用两个字回答")
        let send = app.buttons["send"]
        // Sending waits for the upload; tap until it goes
        for _ in 0..<20 where send.exists && send.isEnabled {
            send.tap()
            sleep(2)
            if !app.descendants(matching: .any).matching(identifier: "composer").firstMatch.value.debugDescription.contains("颜色") { break }
        }
        sleep(25)
        shot("p3-reply")
    }

    /// Opens chat `REBOX_CHAT` directly, finds a generated file and previews it. Downloads only
    func testOpenOutput() throws {
        let chatId = try XCTUnwrap(ProcessInfo.processInfo.environment["REBOX_CHAT"], "set TEST_RUNNER_REBOX_CHAT")
        app.terminate()
        app.launchEnvironment["REBOX_OPEN"] = "rebox://chat/\(chatId)"
        app.launch()
        let composer = app.descendants(matching: .any).matching(identifier: "composer").firstMatch
        XCTAssertTrue(composer.waitForExistence(timeout: 20))
        sleep(4)
        shot("o1-chat")
        let output = app.buttons.matching(identifier: "output")
        var found: XCUIElement?
        for _ in 0..<40 {
            found = (0..<output.count).map { output.element(boundBy: $0) }.last { $0.isHittable }
            if found != nil { break }
            app.swipeDown()
        }
        let row = try XCTUnwrap(found, "no output in this chat")
        shot("o2-outputs")
        row.tap()
        sleep(12)
        shot("o3-preview")
        app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).tap()
        sleep(4)
        shot("o4-controls")
    }

    /// Mic in a new chat: permissions, listening, stop. Sends nothing
    func testVoiceInput() throws {
        let newChat = app.buttons["newChat"]
        XCTAssertTrue(newChat.waitForExistence(timeout: 20))
        newChat.tap()
        let mic = app.buttons.matching(NSPredicate(format: "label == '语音输入' OR label == 'Voice input'")).firstMatch
        XCTAssertTrue(mic.waitForExistence(timeout: 10), "no mic button")
        mic.tap()
        // Speech recognition, then microphone: allow both
        let springboard = XCUIApplication(bundleIdentifier: "com.apple.springboard")
        for _ in 0..<2 {
            let allow = springboard.buttons.matching(NSPredicate(format: "label IN {'好', '允许', 'OK', 'Allow'}")).firstMatch
            if allow.waitForExistence(timeout: 5) {
                shot("v1-permission")
                allow.tap()
            }
        }
        sleep(3)
        shot("v2-listening")
        XCTAssertEqual(app.state, .runningForeground, "the app quit")
        // With a microphone it listens and the button turns into stop; without one (Mac simulator) it says so
        let stop = app.buttons.matching(NSPredicate(format: "label == '停止语音输入' OR label == 'Stop voice input'")).firstMatch
        if stop.exists {
            stop.tap()
            sleep(1)
        }
        XCTAssertTrue(mic.waitForExistence(timeout: 5))
        shot("v3-stopped")
    }
}

