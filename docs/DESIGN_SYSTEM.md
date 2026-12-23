# OG Share — Adaptive Design System Specification

> **Status**: Planning & Specification Update Only (**No production code modified**)

## 1. Shared Brand Tokens (All Editions & Platforms)

| Token | Hex | Role |
| --- | --- | --- |
| Void | `#080B12` | AMOLED Dark primary canvas |
| Deep Navy | `#101827` | Secondary shell / rail background |
| Surface | `#151F30` | Standard cards & containers |
| Elevated | `#1C2940` | Raised surfaces & modals |
| Electric Blue | `#287BFF` | Primary interactive accent |
| Cyan | `#29D9F2` | Secondary highlight / active telemetry |
| Ice White | `#EDF4FF` | Primary dark-mode text |
| Muted | `#8795AA` | Secondary metadata text |
| Success | `#36D99A` | Verified integrity / active healthy stream |
| Warning | `#FFBE55` | Planned / pending / retrying / approval gate |
| Error | `#FF6474` | Failed transfer / revoked trust / error |

Typography: `Plus Jakarta Sans` (display/headings), `Inter` (body), `JetBrains Mono` (device IDs, SHA-256 hashes, byte offsets, protocol JSON).

## 2. Glass Restriction Policy

Glass / translucent optical effects are restricted to **four chrome elements** (unless adjusted by edition capabilities):
1. Bottom Navigation / Platform Tab Bar
2. **Transfer Island**
3. **Discover Island**
4. **Sharing Island**

Ordinary content cards use neomorphic depth (Performance), subtle native materials (Desktop/iOS), or crisp flat contrast surfaces (Compatibility) — **never** blanket glass everywhere.

## 3. Installable Edition Rendering Adapters

| Renderer / Edition | Platform | Visual Strategy | Hardware & SDK Constraints |
| --- | --- | --- | --- |
| **Android Premium Renderer** | Android (`com.ogshare.app.premium`) | Native GPU liquid glass (`AGSL` `RuntimeShader` on API 33+ / OpenGL ES fallback), specular reflections, subtle refraction & edge chromatic lift | High GPU cost; must keep readability & disable heavy passes under thermal throttling / battery saver |
| **Android Performance Renderer** | Android (`com.ogshare.app.performance`) | Neomorphism primary, restrained lightweight glass, crisp blue/cyan edge glow, compact translucent nav | Reference target: **Samsung Galaxy A14 5G**; current M1 baseline visual style |
| **Android Compatibility Renderer** | Android (`com.ogshare.app.compat`) | Minimal GPU effects, high-contrast surfaces, simplified transitions, zero expensive blur passes | Broadest Android API compatibility & low RAM footprint |
| **iOS / iPadOS Renderer** | Apple | Native-inspired liquid glass, compact iOS tab bar, SwiftUI/UIKit materials & transitions | Strictly bounded to real public Apple SDK APIs (`iOS` version check — no claims of private OS effects) |
| **Windows Renderer** | Windows | Mica / Acrylic materials where supported, native titlebar/controls, adaptive sidebar | Falls back gracefully on older Windows 10 builds |
| **macOS Renderer** | macOS | Native visual effect materials, compact sidebar, macOS keyboard shortcuts | Respects sandbox & Reduce Transparency setting |
| **Linux Renderer** | Linux | Configurable theme + graceful solid/translucent fallback | Avoids assuming uniform compositor blur across X11/Wayland/DEs |
| **Web Renderer** | Browser | CSS `backdrop-filter` glass with solid fallback, responsive layout | Respects `prefers-reduced-motion` and browser limitations |

## 4. Internal Safety Modes Inside Each Edition

Although **major visual editions are separate installable packages**, every edition includes lightweight accessibility/safety preferences:
- Theme mode: Dark AMOLED / Light / System
- High Contrast mode
- Reduced Motion mode (disables ambient pulses & heavy springs)
- Thermal / Battery-Saver effect downgrade (protects transfer throughput — visuals must never starve HyperFlow!)
