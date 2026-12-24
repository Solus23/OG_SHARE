import CryptoKit
import Foundation

public enum OspProtocol {
    public static let protocolName = "OSP"
    public static let protocolVersion = "1.0.0"
    public static let mdnsServiceType = "_ogshare._tcp"
    public static let defaultPort: UInt16 = 47821
    public static let maxFrameBytes = 262_144
    public static let maxWireChunkBytes = 1_048_576
    public static let chunkMagic: UInt32 = 0x4F47_4348 // "OGCH"

    public static func sanitizeFileName(_ raw: String) -> String {
        let slashNormalized = raw.replacingOccurrences(of: "\\", with: "/")
        let base = slashNormalized.split(separator: "/").last.map(String.init) ?? slashNormalized
        let forbidden = CharacterSet(charactersIn: "<>:\"/|?*\u{0000}")
            .union(.controlCharacters)
        let cleaned = base.unicodeScalars
            .map { forbidden.contains($0) ? "_" : String($0) }
            .joined()
            .trimmingCharacters(in: .whitespacesAndNewlines)
        let stripped = cleaned.drop(while: { $0 == "." })
        if stripped.isEmpty { return "shared_file.bin" }
        return String(stripped.prefix(180))
    }

    public static func sha256Hex(_ data: Data) -> String {
        SHA256.hash(data: data).map { String(format: "%02x", $0) }.joined()
    }

    public static func constantTimeEquals(_ lhs: String, _ rhs: String) -> Bool {
        let a = Array(lhs.utf8)
        let b = Array(rhs.utf8)
        guard a.count == b.count else { return false }
        var diff: UInt8 = 0
        for i in 0..<a.count {
            diff |= a[i] ^ b[i]
        }
        return diff == 0
    }

    /// Matches Android OspCryptoUtils.deriveShortVerificationCode byte-for-byte.
    public static func deriveShortVerificationCode(
        sessionId: String,
        fingerprintA: String,
        fingerprintB: String,
        nonceA: String,
        nonceB: String
    ) -> String {
        let fps = [fingerprintA.lowercased(), fingerprintB.lowercased()].sorted()
        let nonces = [nonceA, nonceB].sorted()
        let transcript = "OSP-V1-SAS|\(sessionId)|\(fps[0])|\(fps[1])|\(nonces[0])|\(nonces[1])"
        let digest = Array(SHA256.hash(data: Data(transcript.utf8)))
        let value =
            ((UInt32(digest[0]) & 0x7F) << 24) |
            (UInt32(digest[1]) << 16) |
            (UInt32(digest[2]) << 8) |
            UInt32(digest[3])
        return String(format: "%06u", value % 1_000_000)
    }

    public static func formatShortFingerprint(_ fullHex: String) -> String {
        let prefix = String(fullHex.uppercased().prefix(16))
        var groups: [String] = []
        var idx = prefix.startIndex
        while idx < prefix.endIndex {
            let end = prefix.index(idx, offsetBy: 4, limitedBy: prefix.endIndex) ?? prefix.endIndex
            groups.append(String(prefix[idx..<end]))
            idx = end
        }
        return groups.joined(separator: " ")
    }

    public static func buildChallengeTranscript(
        sessionId: String,
        signerDeviceId: String,
        challengeNonce: String,
        signerFingerprint: String
    ) -> Data {
        Data("OSP-V1-AUTH|\(sessionId)|\(signerDeviceId)|\(challengeNonce)|\(signerFingerprint.lowercased())".utf8)
    }

    public static func encodeLengthPrefixed(_ envelope: OspFrameEnvelope) throws -> Data {
        let payload = try JSONEncoder().encode(envelope)
        guard !payload.isEmpty && payload.count <= maxFrameBytes else {
            throw OspError.oversizedFrame(payload.count)
        }
        var len = UInt32(payload.count).bigEndian
        var out = Data(bytes: &len, count: 4)
        out.append(payload)
        return out
    }
}

public enum OspError: Error, LocalizedError {
    case oversizedFrame(Int)
    case malformedFrame
    case verificationFailed
    case nonTls13Rejected

    public var errorDescription: String? {
        switch self {
        case .oversizedFrame(let len): return "Frame exceeds OSP limit: \(len) bytes"
        case .malformedFrame: return "Malformed OSP frame"
        case .verificationFailed: return "HyperVerify SHA-256 check failed"
        case .nonTls13Rejected: return "Non-TLS 1.3 connection refused"
        }
    }
}

public struct OspFrameEnvelope: Codable, Equatable {
    public let protocolName: String
    public let version: String
    public let type: String
    public let sessionId: String
    public let senderDeviceId: String
    public let timestampMs: Int64
    public let nonce: String
    public let payloadJson: String

    enum CodingKeys: String, CodingKey {
        case protocolName = "protocol"
        case version
        case type
        case sessionId
        case senderDeviceId
        case timestampMs
        case nonce
        case payloadJson
    }

    public init(
        type: String,
        sessionId: String,
        senderDeviceId: String,
        nonce: String,
        payloadJson: String = "{}",
        timestampMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000)
    ) {
        self.protocolName = OspProtocol.protocolName
        self.version = OspProtocol.protocolVersion
        self.type = type
        self.sessionId = sessionId
        self.senderDeviceId = senderDeviceId
        self.timestampMs = timestampMs
        self.nonce = nonce
        self.payloadJson = payloadJson
    }
}

public struct OspDeviceIdentity {
    public let privateKey: P256.Signing.PrivateKey
    public let publicKeyBase64: String
    public let fingerprintSha256: String

    public init(privateKey: P256.Signing.PrivateKey = P256.Signing.PrivateKey()) {
        self.privateKey = privateKey
        let der = privateKey.publicKey.derRepresentation
        self.publicKeyBase64 = der.base64EncodedString()
        self.fingerprintSha256 = OspProtocol.sha256Hex(der)
    }

    public func sign(_ data: Data) throws -> Data {
        try privateKey.signature(for: data).derRepresentation
    }

    public static func verify(peerPublicKeyBase64: String, data: Data, signatureDer: Data) -> Bool {
        guard
            let spki = Data(base64Encoded: peerPublicKeyBase64),
            let key = try? P256.Signing.PublicKey(derRepresentation: spki),
            let sig = try? P256.Signing.ECDSASignature(derRepresentation: signatureDer)
        else { return false }
        return key.isValidSignature(sig, for: data)
    }
}
