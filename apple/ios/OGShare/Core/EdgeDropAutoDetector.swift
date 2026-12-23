import Foundation

public enum EdgeZone: String, CaseIterable {
    case left = "Left"
    case top = "Top"
    case right = "Right"
    case bottom = "Bottom"
    case floatingDock = "Dock"
    case desktopWorkspace = "Desktop"
}

public enum EdgeDropDirection: String {
    case phoneToComputer = "Phone → PC"
    case computerToPhone = "PC → Phone"
}

public enum EdgeDropMethod: String {
    case edgeFling = "Edge Fling"
    case edgeRelease = "Edge Release"
    case dockDrop = "Dock Drop"
    case workspaceDrop = "Workspace Drop"
    case centerCancel = "No Drop (Centered)"
}

public struct EdgeDropDetectionResult: Equatable {
    public let zone: EdgeZone?
    public let direction: EdgeDropDirection
    public let method: EdgeDropMethod
    public let summary: String
}

/// Exact Swift counterpart of Android EdgeDropAutoDetector.
public enum EdgeDropAutoDetector {
    private static let edgeBand: Double = 0.22
    private static let minFlingDelta: Double = 0.18
    private static let minIntentionalDelta: Double = 0.08

    public static func detect(
        startNormX: Double,
        startNormY: Double,
        endNormX: Double,
        endNormY: Double
    ) -> EdgeDropDetectionResult {
        let sx = min(max(startNormX, 0), 1)
        let sy = min(max(startNormY, 0), 1)
        let ex = min(max(endNormX, 0), 1)
        let ey = min(max(endNormY, 0), 1)
        let dx = ex - sx
        let dy = ey - sy
        let distance = hypot(dx, dy)

        let startedAtEdge = isOnEdge(sx, sy)
        let endedNearCenter = (0.28...0.72).contains(ex) && (0.28...0.72).contains(ey)
        let direction: EdgeDropDirection =
            (startedAtEdge && endedNearCenter && distance >= minIntentionalDelta)
            ? .computerToPhone
            : .phoneToComputer

        if distance < minIntentionalDelta && !isOnEdge(ex, ey) {
            return EdgeDropDetectionResult(
                zone: nil,
                direction: direction,
                method: .centerCancel,
                summary: "Released near center — drag toward any edge, dock, or workspace to auto-detect."
            )
        }

        if distance >= minFlingDelta && direction == .phoneToComputer {
            let zone: EdgeZone
            if abs(dx) >= abs(dy) {
                zone = dx < 0 ? .left : .right
            } else {
                zone = dy < 0 ? .top : .bottom
            }
            return EdgeDropDetectionResult(
                zone: zone,
                direction: direction,
                method: .edgeFling,
                summary: "Auto-detected: \(zone.rawValue) edge · Edge Fling · \(direction.rawValue)"
            )
        }

        if direction == .computerToPhone {
            let origin = nearestEdge(sx, sy)
            return EdgeDropDetectionResult(
                zone: origin,
                direction: direction,
                method: .edgeRelease,
                summary: "Auto-detected: From \(origin.rawValue) edge · Pull-In · \(direction.rawValue)"
            )
        }

        if ey >= 0.68 && (0.25...0.75).contains(ex) {
            return EdgeDropDetectionResult(
                zone: .floatingDock,
                direction: direction,
                method: .dockDrop,
                summary: "Auto-detected: Floating Dock · Dock Drop · \(direction.rawValue)"
            )
        }

        if isOnEdge(ex, ey) {
            let zone = nearestEdge(ex, ey)
            return EdgeDropDetectionResult(
                zone: zone,
                direction: direction,
                method: .edgeRelease,
                summary: "Auto-detected: \(zone.rawValue) edge · Edge Release · \(direction.rawValue)"
            )
        }

        return EdgeDropDetectionResult(
            zone: .desktopWorkspace,
            direction: direction,
            method: .workspaceDrop,
            summary: "Auto-detected: Desktop Workspace · Workspace Drop · \(direction.rawValue)"
        )
    }

    private static func isOnEdge(_ x: Double, _ y: Double) -> Bool {
        x <= edgeBand || x >= 1 - edgeBand || y <= edgeBand || y >= 1 - edgeBand
    }

    private static func nearestEdge(_ x: Double, _ y: Double) -> EdgeZone {
        let candidates: [(EdgeZone, Double)] = [
            (.left, x),
            (.right, 1 - x),
            (.top, y),
            (.bottom, 1 - y)
        ]
        return candidates.min(by: { $0.1 < $1.1 })?.0 ?? .bottom
    }
}
