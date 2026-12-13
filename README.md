# Dekta

A fast, secure wireless & USB macro deck and PC remote control for Windows and Android.

Dekta pairs an Android device with a lightweight Windows tray host over certificate-pinned TLS WebSockets, giving you customizable tile decks, per-app and master volume faders, media controls with live album art, system telemetry, and foreground-aware profiles.

## Screenshots

![Deck page with live system tiles](docs/screenshots/deck.png)

*Live system tiles: CPU, RAM, disk, network and GPU meters update in real time.*

![Editing deck pages and tiles](docs/screenshots/edit-deck.png)

*Editing a deck page: rearrange tiles, add pages and tiles, and finish editing in place.*

![CPU meter detail view](docs/screenshots/cpu-meter.png)

*Tile detail views expand into live meters with peak, average and clock readings.*

![Managing deck profiles](docs/screenshots/profiles.png)

*Profiles keep separate decks per setup, with per-page editing from one place.*

![The Windows host app](docs/screenshots/desktop.png)

*The Windows host: pair phones over LAN or USB, manage paired devices, and tune host settings.*

## Features

- **Customizable Tile Decks & Profiles** — Create up to 32 profiles with custom tiles, toggles, sliders, and multi-step action sequences. Automatically tracks the foreground Windows app.
- **Rich Windows Actions** — Trigger hotkeys, type Unicode text, launch apps/URLs, run commands, control media playback, manage windows (`minimize`, `maximize`, `restore`, `close`), and lock or sleep your PC.
- **Audio & Mixer Control** — Adjust master volume, mute/unmute output or microphone, switch active audio output devices, and control per-app volume sessions.
- **Live Telemetry & Now Playing** — View real-time CPU, RAM, GPU, and network (RX/TX) stats alongside current media title, artist, and album art.
- **LAN & USB Pairing** — Pair via QR code over local Wi-Fi (with mDNS/DNS-SD discovery `_dekta._tcp.local.`) or over USB using `adb reverse`.
- **Security-First Protocol** — Uses TLS WebSockets (`/deck`) with SHA-256 certificate fingerprint pinning, 120-second expiring pairing tokens, explicit host approval, and private/link-local/loopback peer restrictions.

## Project Structure

- [`host/`](host/) — Windows desktop host built with Rust and Tauri v2 (`dekta.exe`), system tray integration, and Windows API bindings.
- [`android/`](android/) — Android client (`app.dekta`) built with Kotlin, Jetpack Compose, OkHttp, CameraX, and ZXing.
- [`PROTOCOL.md`](PROTOCOL.md) — Specification for the Dekta v1 JSON-over-WSS wire protocol.

## Getting Started

### Prerequisites

- **Windows Host:** [Rust](https://www.rust-lang.org/tools/install) toolchain (Edition 2024) and Tauri v2 Windows prerequisites (WebView2 / MSVC build tools).
- **Android App:** Android Studio / JDK 17+ and Android SDK (compileSdk 37, minSdk 26), plus `adb` for installing or USB pairing.

### Build & Run the Windows Host

```powershell
Push-Location host
cargo build --release
.\target\release\dekta.exe
Pop-Location
```

### Build & Install the Android App

```powershell
$env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'
$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
Push-Location android
.\gradlew assembleDebug
& "$env:ANDROID_HOME\platform-tools\adb.exe" install -r .\app\build\outputs\apk\debug\app-debug.apk
& "$env:ANDROID_HOME\platform-tools\adb.exe" shell am start -n app.dekta/.MainActivity
Pop-Location
```

### CPU and GPU temperatures

Dekta reads GPU temperature directly from supported NVIDIA drivers. CPU temperatures and other supported GPU sensors are read from the local WMI data published by [LibreHardwareMonitor](https://github.com/LibreHardwareMonitor/LibreHardwareMonitor). Keep it running with CPU or GPU sensors enabled for the readings you want. Tiles show a dash when a sensor reading is unavailable.

## Pairing

1. Launch **Dekta** on Windows (it runs in the system tray).
2. Click **+** to pair over LAN or **USB** to pair over an ADB-connected USB cable.
3. Open **Dekta** on Android and scan the QR code displayed on the host.
4. Approve the incoming device name on the Windows host to complete pairing.

![PC pairing settings on Android](docs/screenshots/pairing.png)

*The PC tab on Android: pairing status, scan QR and forget PC.*
