# Phone RAW Camera Server

A Flutter application designed to turn an Android device into a remote RAW (DNG) camera server.

This project enables remote raw image capture via a lightweight HTTP server running directly on the mobile device.

---

## 🌟 Key Features

* **Local HTTP Server:** Serves endpoints for remote control over Wi-Fi (built using `shelf` and `shelf_router`).
* **RAW DNG Capture:** Direct access to Camera2 API raw sensor capture on supported Android devices.
* **Live View Finder:** Native preview texture display in Flutter.
* **Manual Controls:** ISO and Exposure duration configuration (where supported).
* **Wakelock Support:** Prevents the device screen and server from sleeping during acquisition.

---

## 🚀 Getting Started

### Prerequisites

#### Flutter Mobile Client
* Flutter SDK (3.x recommended)
* Android SDK (minimum API Level 21)
* An Android device that supports `INFO_SUPPORTED_HARDWARE_LEVEL_3` or `RAW` capture capabilities.

---

## 📡 HTTP API Reference

Once the Flutter application is running, it starts a server (default port `8080`) visible to other devices on the same Wi-Fi network.

| Endpoint | Method | Description |
|---|---|---|
| `/` | `GET` | HTML home dashboard with quick capture buttons. |
| `/shoot` | `GET` | Capture a RAW photo and download it as `photo.dng`. |
| `/analyze` | `GET` | Capture and extract color chart sensor values (`?rows=10&cols=14`). |
| `/status` | `GET` | Verify server status and RAW compatibility. |

### Quick Capture Example (Curl)
```bash
curl -o photo.dng http://<YOUR_DEVICE_IP>:8080/shoot
```

---

## 🛠️ Folder Structure

* [lib/](file:///c:/Users/ME/code/phoneimageraw/lib) - Flutter application source code.
  * [main.dart](file:///c:/Users/ME/code/phoneimageraw/lib/main.dart) - Main UI, camera selection, preview, and exposure control.
  * [camera_server.dart](file:///c:/Users/ME/code/phoneimageraw/lib/camera_server.dart) - Shelf server definition and route handlers.
