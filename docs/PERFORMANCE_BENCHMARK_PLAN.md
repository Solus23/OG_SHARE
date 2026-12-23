# OG Share — Performance & HyperFlow Benchmark Plan

> **Status**: Planning & Specification Update Only (**Zero benchmarks fabricated or executed in this turn**)

## 1. Benchmark Matrix

| Dimension | Values to Test |
| --- | --- |
| **Active Streams** (`HyperFlow`) | `1`, `2`, `4`, `6`, `8`, `16` |
| **Chunk Sizes** (`HyperSplit`) | `256 KB`, `1 MB`, `4 MB`, `8 MB` |
| **Logical Part Counts** | `50 parts`, `100 parts`, size-based auto |
| **File Profiles** | Small (`<1 MB`), Mixed folder (`500 MB`), Large (`1 GB`), Stress (`4 GB+` where storage permits) |
| **Transfer Routes** | Direct LAN TCP+TLS 1.3, QUIC, WebRTC Browser, Encrypted Relay |
| **Device Pairs** | Android ↔ Android (**Galaxy A14 5G** ref.), Android ↔ Windows, Android ↔ macOS, Android ↔ Linux, Android ↔ Browser |
| **Android Editions** | `Premium` (GPU liquid glass), `Performance` (Neomorphic), `Compatibility` (Lightweight) |
| **Fault Injection** | Wi-Fi toggle drop, app process kill + HyperResume, slow receiver disk, packet loss/high latency |

## 2. Recorded Metrics

- Effective throughput (MB/s) & combined vs. per-stream throughput
- ETA accuracy (EWMA error margin vs. actual completion time)
- CPU usage (%), Peak RAM (MB), Battery drain (mAh / %), Thermal throttling events
- Storage write throughput & temporary disk overhead
- Failed/retried chunks, resume recovery time, final SHA-256 verification duration
- UI frame stability (jank %, ensuring **Premium** glass rendering never starves transfer I/O)

## 3. Honesty Rules

- Never claim `100 parts` always outperform `50 parts`.
- Never claim `16 streams` always outperform `4 streams`.
- Never publish speedup claims without reproducible hardware logs, OS versions, Wi-Fi band, and commit SHA.
