import XCTest
@testable import OGShare

final class OspProtocolTests: XCTestCase {

    func testSanitizeFileName_blocksTraversalAndControlChars() {
        XCTAssertEqual(OspProtocol.sanitizeFileName("../../secret.pdf"), "secret.pdf")
        XCTAssertEqual(OspProtocol.sanitizeFileName("..\\..\\evil?.bin"), "evil_.bin")
        XCTAssertEqual(OspProtocol.sanitizeFileName("..."), "shared_file.bin")
    }

    func testSasDerivation_isOrderIndependentAndSixDigits() {
        let a = OspProtocol.deriveShortVerificationCode(
            sessionId: "sess-1",
            fingerprintA: "abcd",
            fingerprintB: "ef01",
            nonceA: "nonce-1",
            nonceB: "nonce-2"
        )
        let b = OspProtocol.deriveShortVerificationCode(
            sessionId: "sess-1",
            fingerprintA: "EF01",
            fingerprintB: "ABCD",
            nonceA: "nonce-2",
            nonceB: "nonce-1"
        )
        XCTAssertEqual(a, b)
        XCTAssertEqual(a.count, 6)
    }

    func testIdentitySignAndVerify_roundTripsWithCryptoKit() throws {
        let id = OspDeviceIdentity()
        let transcript = OspProtocol.buildChallengeTranscript(
            sessionId: "s1",
            signerDeviceId: "ios-1",
            challengeNonce: "challenge-nonce-123456",
            signerFingerprint: id.fingerprintSha256
        )
        let sig = try id.sign(transcript)
        XCTAssertTrue(OspDeviceIdentity.verify(peerPublicKeyBase64: id.publicKeyBase64, data: transcript, signatureDer: sig))
        XCTAssertFalse(OspDeviceIdentity.verify(peerPublicKeyBase64: id.publicKeyBase64, data: Data("tampered".utf8), signatureDer: sig))
    }

    func testEdgeDropAutoDetector_matchesCrossPlatformRules() {
        let right = EdgeDropAutoDetector.detect(startNormX: 0.5, startNormY: 0.5, endNormX: 0.92, endNormY: 0.5)
        XCTAssertEqual(right.zone, .right)
        XCTAssertEqual(right.method, .edgeFling)
        XCTAssertEqual(right.direction, .phoneToComputer)

        let dock = EdgeDropAutoDetector.detect(startNormX: 0.5, startNormY: 0.65, endNormX: 0.5, endNormY: 0.78)
        XCTAssertEqual(dock.zone, .floatingDock)
        XCTAssertEqual(dock.method, .dockDrop)

        let pullIn = EdgeDropAutoDetector.detect(startNormX: 0.05, startNormY: 0.5, endNormX: 0.5, endNormY: 0.5)
        XCTAssertEqual(pullIn.direction, .computerToPhone)

        let cancel = EdgeDropAutoDetector.detect(startNormX: 0.5, startNormY: 0.5, endNormX: 0.51, endNormY: 0.51)
        XCTAssertNil(cancel.zone)
        XCTAssertEqual(cancel.method, .centerCancel)
    }
}
