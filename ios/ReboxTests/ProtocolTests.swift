import UIKit
import XCTest
@testable import Rebox

final class PairingLinkTests: XCTestCase {
    func testLanLink() throws {
        let link = try XCTUnwrap(PairingLink.parse("http://192.168.1.5:17880/?code=abcd2345"))
        XCTAssertEqual(link.baseUrl, "http://192.168.1.5:17880")
        XCTAssertEqual(link.code, "ABCD2345")
        XCTAssertNil(link.relayHostId)
    }

    func testRelayLink() throws {
        let link = try XCTUnwrap(PairingLink.parse("https://token.example.com/relay/h/host_abcdefghijklmnopqrstuvwxyz/#k=BwcHBwcH&code=ZXCV5678"))
        XCTAssertEqual(link.baseUrl, "https://token.example.com")
        XCTAssertEqual(link.relayHostId, "host_abcdefghijklmnopqrstuvwxyz")
        XCTAssertEqual(link.relayKey, "BwcHBwcH")
        XCTAssertEqual(link.code, "ZXCV5678")
    }

    func testLanLinkCarriesOtherAddresses() throws {
        let link = try XCTUnwrap(PairingLink.parse("http://192.168.31.88:17880/?code=ABCD2345&lan=10.0.0.5:17880,bad,172.19.32.1:17880"))
        XCTAssertEqual(link.lan, ["http://192.168.31.88:17880", "http://10.0.0.5:17880", "http://172.19.32.1:17880"])
    }

    func testRelayLinkCarriesLanAddresses() throws {
        let link = try XCTUnwrap(PairingLink.parse(
            "https://relay.example.com/relay/h/host_abcdefghijklmnopqrstuvwxyz/#k=KEY&code=ZXCV5678&lan=192.168.31.88:17880"
        ))
        XCTAssertEqual(link.relayHostId, "host_abcdefghijklmnopqrstuvwxyz")
        XCTAssertEqual(link.lan, ["http://192.168.31.88:17880"])
    }

    func testFindsLinkInsideText() {
        XCTAssertEqual(PairingLink.find("打开这个：http://10.0.0.2:17880/?code=QWER2345 谢谢")?.code, "QWER2345")
    }

    func testRejectsOtherLinks() {
        XCTAssertNil(PairingLink.parse("https://example.com/"))
        XCTAssertNil(PairingLink.parse("https://x.com/relay/h/host_abcdefghijklmnopqrstuvwxyz/#code=ABCD2345"))
        XCTAssertNil(PairingLink.parse("ftp://1.2.3.4/?code=ABCD2345"))
    }

    func testRelayLinkCarriesOtherRelays() throws {
        let link = try XCTUnwrap(PairingLink.parse(
            "https://token.uebox.ai/relay/h/host_abcdefghijklmnopqrstuvwxyz/#k=KEY&code=ZXCV5678" +
                "&relays=https://relay.ue5box.com,javascript:alert(1),https://token.uebox.ai/"
        ))
        XCTAssertEqual(link.baseUrl, "https://token.uebox.ai")
        XCTAssertEqual(link.relays, ["https://relay.ue5box.com"])
    }
}

final class RelayCryptoTests: XCTestCase {
    private let key = "BwcHBwcHBwcHBwcHBwcHBwcHBwcHBwcHBwcHBwcHBwc"
    private let hostId = "host_abcdefghijklmnopqrstuvwxyz"
    /// A frame sealed by the desktop app (Node's aes-256-gcm)
    private let fromDesktop = "djWQ-9wBW0k44AEI0NVIA6nWP2yPOqpgWhckMZKom6xNvKpi_cn4FH3biPboeO6Lz0bGs-SXh7f215Z8rdQ8o1I"

    func testOpensDesktopFrame() throws {
        let crypto = try XCTUnwrap(RelayCrypto(key: key, hostId: hostId))
        XCTAssertEqual(crypto.open(fromDesktop), #"{"kind":"hello","nonce":"n1","seq":1}"#)
    }

    func testRoundTrip() throws {
        let crypto = try XCTUnwrap(RelayCrypto(key: key, hostId: hostId))
        XCTAssertEqual(crypto.open(try XCTUnwrap(crypto.seal("hi"))), "hi")
    }

    func testRejectsOtherHostOrTampering() throws {
        XCTAssertNil(try XCTUnwrap(RelayCrypto(key: key, hostId: "host_zzzzzzzzzzzzzzzzzzzzzzzz")).open(fromDesktop))
        let tampered = String(fromDesktop.dropLast(2)) + "AA"
        XCTAssertNil(try XCTUnwrap(RelayCrypto(key: key, hostId: hostId)).open(tampered))
    }
}

final class ChatStateTests: XCTestCase {
    private func event(_ json: String) throws -> RunEvent {
        try JSONDecoder().decode(RunEvent.self, from: Data(json.utf8))
    }

    func testLiveEventsSkipSeenSequenceNumbers() throws {
        var state = ChatState()
        state = state.applyLive(try event(#"{"type":"text","chatId":"c","text":"Hel","seq":1}"#))
        state = state.applyLive(try event(#"{"type":"text","chatId":"c","text":"lo","seq":2}"#))
        state = state.applyLive(try event(#"{"type":"text","chatId":"c","text":"lo","seq":2}"#))
        state = state.applyLive(try event(#"{"type":"tool","chatId":"c","toolName":"read_file","seq":3}"#))
        XCTAssertEqual(state.liveParts, [TimelineItem(kind: "text", text: "Hello"), TimelineItem(kind: "tool", name: "read_file")])
        XCTAssertEqual(state.liveSeq, 3)
    }

    func testSettledKeepsTheTurnAsTemporaryReply() throws {
        var state = ChatState()
        state.running = true
        state = state.applyLive(try event(#"{"type":"text","chatId":"c","text":"Done","seq":1}"#)).settled()
        XCTAssertFalse(state.running)
        XCTAssertEqual(state.messages.last?.text, "Done")
        XCTAssertTrue(state.messages.last?.id.hasPrefix(livePrefix) == true)
        XCTAssertTrue(state.liveParts.isEmpty)
    }

    func testDecodesUnknownAndMissingFieldsLeniently() throws {
        let detail = try JSONDecoder().decode(ChatDetailResponse.self, from: Data(#"""
        {"messages":[{"id":"m1","role":"assistant","text":"hi","tools":"oops","extra":1}],"live":{"seq":4,"parts":[{"kind":"text","text":"x"}]}}
        """#.utf8))
        XCTAssertEqual(detail.messages.first?.text, "hi")
        XCTAssertEqual(detail.messages.first?.tools, [])
        XCTAssertEqual(detail.live?.seq, 4)
    }
}

final class MarkdownTests: XCTestCase {
    func testParsesBlocks() {
        let blocks = MarkdownParser.parse("# Title\n\nSome text\n\n- one\n- two\n\n```swift\nlet x = 1\n```\n\n| a | b |\n|---|---|\n| 1 | 2 |")
        XCTAssertEqual(blocks, [
            .heading(1, "Title"),
            .paragraph("Some text"),
            .list([MdItem(marker: "•", depth: 0, text: "one"), MdItem(marker: "•", depth: 0, text: "two")]),
            .code("swift", "let x = 1"),
            .table([["a", "b"], ["1", "2"]]),
        ])
    }
}

final class KeychainTests: XCTestCase {
    func testRoundTrip() {
        let keychain = Keychain(service: "ai.uebox.rebox.tests")
        keychain.set("secret-1", for: "probe")
        keychain.set("secret-2", for: "probe")
        XCTAssertEqual(keychain.get("probe"), "secret-2")
        keychain.remove("probe")
        XCTAssertNil(keychain.get("probe"))
    }
}

final class FeatureModelTests: XCTestCase {
    func testDecodesTeam() throws {
        let team = try JSONDecoder().decode(RemoteTeam.self, from: Data(#"""
        {"objective":"A neon shooter","producer":"waiting","awaiting":["Axing"],"verdict":null,"members":[{"name":"Axing","role":"Gameplay","status":"working","activity":"调用 write_local_file scripts/player.gd"}],
         "board":[{"id":"t1","title":"Player movement","owner":"Axing","status":"doing"}],"jobs":[{"id":"j1","member":"Mo","title":"Sprites","outcome":"done","startedAt":1,"endedAt":2,"hasReport":true}]}
        """#.utf8))
        XCTAssertEqual(team.members.first?.activity, "调用 write_local_file scripts/player.gd")
        XCTAssertEqual(team.board.first?.status, "doing")
        XCTAssertTrue(team.jobs.first?.hasReport == true)
        XCTAssertTrue(team.busy)
    }

    func testDecodesDiff() throws {
        let diff = try JSONDecoder().decode(FileDiff.self, from: Data(#"""
        {"path":"a/b.gd","created":false,"lines":[{"kind":"gap","count":12},{"kind":"add","text":"x","newLine":13},{"kind":"remove","text":"y","oldLine":13}]}
        """#.utf8))
        XCTAssertEqual(diff.lines.map(\.kind), ["gap", "add", "remove"])
        XCTAssertEqual(diff.lines.first?.count, 12)
        XCTAssertEqual(diff.lines[1].newLine, 13)
    }

    func testFileKindsAndImageTypes() {
        XCTAssertEqual(fileKind("song.MP3"), "audio")
        XCTAssertEqual(fileKind("clip.mov"), "video")
        XCTAssertEqual(fileKind("sheet.xlsx"), "excel")
        XCTAssertEqual(fileKind("notes.pdf"), "document")
        XCTAssertEqual(imageExtension(Data([0x89, 0x50, 0x4E, 0x47, 0, 0])), "png")
        XCTAssertEqual(imageExtension(Data([0xFF, 0xD8, 0xFF])), "jpg")
        XCTAssertEqual(safeFileName("a/b:c?.png"), "a_b_c_.png")
    }

    func testPhotoAttachmentIsShrunkToJpeg() throws {
        let big = UIGraphicsImageRenderer(size: CGSize(width: 4000, height: 3000), format: {
            let f = UIGraphicsImageRendererFormat.default()
            f.scale = 1
            return f
        }()).pngData { ctx in
            UIColor.red.setFill()
            ctx.fill(CGRect(x: 0, y: 0, width: 4000, height: 3000))
        }
        let attachment = try XCTUnwrap(Attachment.photo(big, name: "IMG_1.HEIC", type: .png))
        XCTAssertEqual(attachment.name, "IMG_1.jpg")
        XCTAssertEqual(attachment.mime, "image/jpeg")
        let image = try XCTUnwrap(UIImage(data: attachment.data))
        XCTAssertEqual(max(image.size.width, image.size.height), 2048)
        XCTAssertTrue(attachment.isImage)
        XCTAssertFalse(attachment.ready)
    }
}

import SwiftUI

@MainActor
final class SnapshotTests: XCTestCase {
    /// Renders the goal strips so they can be looked at in the test results
    func testGoalStripRenders() throws {
        let goal = { (settled: Bool) in
            try JSONDecoder().decode(GoalState.self, from: Data(#"{"objective":"Boss 战能打通且不卡帧","settled":\#(settled)}"#.utf8))
        }
        let active = try goal(false)
        let settled = try goal(true)
        let view = VStack(spacing: 0) {
            GoalStrip(goal: active)
            GoalStrip(goal: settled)
        }
        .frame(width: 402)
        .background(Rb.page)
        let renderer = ImageRenderer(content: view)
        renderer.scale = 3
        let image = try XCTUnwrap(renderer.uiImage)
        XCTAssertGreaterThan(image.size.height, 60)
        let attachment = XCTAttachment(image: image)
        attachment.name = "goal-strip"
        attachment.lifetime = .keepAlways
        add(attachment)
    }
}
