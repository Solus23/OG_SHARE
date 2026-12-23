# OG Share — Technical Specification

> **Status**: Planning & Specification Update Only (**No production code modified**)

## 1. Edition Packaging, Side-by-Side Installation & Updates

### Android Package IDs (`Proposed`)
Because each Android edition targets distinct hardware and GPU pipelines, editions use **separate `applicationId` values** and shared protocol identity:
- `com.ogshare.app.premium` — OG Share Premium (GPU Liquid Glass)
- `com.ogshare.app.performance` — OG Share Performance (Neomorphic, Galaxy A14 5G ref.)
- `com.ogshare.app.compat` — OG Share Compatibility (Lightweight / high-contrast)

**Side-by-side consequences**:
- Separate package IDs allow installing two editions side-by-side for QA/benchmarking, **but** Android sandboxes their private storage (`Room`, `DataStore`, `Keystore`).
- Switching editions does **not** automatically migrate private keys or local Room transfer history.
- Edition switch UX must explicitly disclose: *"Switching from Performance to Premium installs a separate app package. Exported settings/history migration requires an explicit user-approved backup flow (planned)."*
- All editions share the same **OSP v1.0.0** wire protocol and remain 100% interoperable over LAN, QR, and relay.
- Zero artificial feature locks: every edition supports HyperSplit, HyperFlow, HyperResume, HyperMerge, HyperVerify, QR Turbo, Library, Sharing, and Trust Manager.

### Release Identification & Self-Update Metadata
Each release entry published to GitHub Releases (or dedicated Release Metadata API) MUST carry:
```json
{
  "editionId": "android-performance",
  "editionName": "OG Share Performance",
  "packageId": "com.ogshare.app.performance",
  "version": "1.0.0",
  "versionCode": 100,
  "platform": "android",
  "minOs": "Android 8.0 (API 26)",
  "architecture": ["arm64-v8a", "armeabi-v7a"],
  "packageFormat": "apk",
  "downloadSizeBytes": 0,
  "releaseDate": "2026-12-23",
  "sha256": "<verified-hex>",
  "downloadUrl": "<verified-artifact-url>",
  "visualProfile": "Neomorphic AMOLED + restrained glass",
  "requiredCapabilities": ["OpenGL ES 3.0"],
  "compatibilityNotes": "Optimized for mid-range & entry-level devices (Galaxy A14 5G ref.).",
  "changelogUrl": "<release-notes-url>",
  "status": "not_published"
}
```
> **Rule**: Never display an active download button unless `downloadUrl` points to a real verified artifact with a computed `sha256`.

## 2. HyperFlow Transfer Engine Specification

### 2.1 HyperSplit (`Approved` design; chunk planner active in M1)
- Splits files into logical, independently addressable chunks using **streaming I/O** (never loading entire files into RAM).
- Configurable chunk sizes: `256 KB`, `1 MB`, `4 MB`, `8 MB` (current M1 planner also lists `512 KB`, `2 MB`).
- Supports logical part counts of `50`, `100`, or size-based automatic chunking for `4 GB+` files (subject to filesystem & free-storage checks).
- **Critical invariant**: *Logical chunk count ≠ simultaneous network connection count.*

### 2.2 HyperFlow Scheduler (`Proposed` — M7)
- Real concurrent multi-stream transport with configurable concurrency benchmarks: `1, 2, 4, 6, 8, 16` active streams.
- Dynamic work-stealing assignment of unfinished chunks across healthy streams.
- Automatic reassignment after stream timeout or failure.
- Bounded concurrency tuned to network throughput, CPU load, available memory, storage write speed, thermal status, and battery saver.

### 2.3 HyperResume, HyperMerge & HyperVerify (`Proposed` — M7)
- **HyperResume**: Persists manifest + verified chunk bitmask; resumes safely after process kill or network drop; retries only missing or corrupted chunks.
- **HyperMerge**: Writes chunks directly at original `byteOffset` (supports out-of-order arrival); detects overlaps/gaps; keeps temp file isolated until final verification.
- **HyperVerify**: Incremental chunk-level + final whole-file SHA-256 verification. UI **never** emits `COMPLETED` before final verification succeeds.

## 3. Live Transfer Intelligence (`TransferTelemetry` Model)

Engine emits throttled immutable telemetry snapshots decoupled from UI:

```text
TransferTelemetry
- transferId: String
- totalBytes: Long
- completedBytes: Long
- remainingBytes: Long
- currentSpeedBps: Double
- averageSpeedBps: Double
- peakSpeedBps: Double
- estimatedRemainingMs: Long?    // null when unstable / insufficient samples
- activeStreams: Int
- idleStreams: Int
- failedStreams: Int
- transportType: TransportType   // QUIC | TCP_TLS13 | WEBRTC_DC | RELAY
- connectionStatus: ConnectionStatus
- activeTransferElapsedMs: Long  // excludes paused time
- streamDetails: List<StreamTelemetry>

StreamTelemetry
- streamId: Int
- chunkId: String
- bytesTransferred: Long
- chunkSize: Long
- currentSpeedBps: Double
- status: StreamStatus           // ACTIVE | IDLE | WAITING | RETRYING | FAILED | COMPLETED
- retryCount: Int
```

### ETA Calculation
```text
ETA = Remaining Bytes / Smoothed Effective Throughput
```
- Uses Exponentially Weighted Moving Average (EWMA) over active transfer intervals (e.g., `alpha = 0.25`) rather than raw instantaneous speed.
- Freezes elapsed active timer when paused.
- Displays `"Calculating…"` or `"Unavailable"` when sample count is too low or throughput drops near zero.
- **Zero fabrication**: UI subscribes strictly to real engine telemetry.

## 4. Website Platform Detection Reality

Web browsers expose **partial** client hints (`User-Agent`, `navigator.userAgentData`, `platform`, `hardwareConcurrency`, WebGL renderer strings where unblocked). They **cannot reliably** inspect exact mobile GPU shaders, thermal throttling, or free storage.
- Recommendation engine displays **why** an edition was suggested (e.g., *"Detected Android mobile browser — recommended Performance for broad responsiveness"*).
- Always presents a **manual edition selector** so users can pick any compatible edition or package format.
