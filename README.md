# Phone RAW Camera Server

A Flutter application and MATLAB analysis pipeline designed to turn an Android device into a remote RAW (DNG) camera server, combined with post-processing calibration tools.

This project enables remote raw image capture via a lightweight HTTP server running directly on the mobile device, coupled with automated color chart extraction and camera calibration scripts.

---

## 🌟 Key Features

### 📱 Flutter Camera Server App
* **Local HTTP Server:** Serves endpoints for remote control over Wi-Fi (built using `shelf` and `shelf_router`).
* **RAW DNG Capture:** Direct access to Camera2 API raw sensor capture on supported Android devices.
* **Live View Finder:** Native preview texture display in Flutter.
* **Manual Controls:** ISO and Exposure duration configuration (where supported).
* **Wakelock Support:** Prevents the device screen and server from sleeping during acquisition.

### 📊 MATLAB Post-Processing Suite
* **DNG Parser:** Read and extract raw sensor data (`dngread.m`).
* **Calibration Tool:** Estimate lens shading, white balance, and noise models (`unified_calibration.m`).
* **Color Chart Extraction:** Automatically detect and crop color patches from captured chart images (`extcolormulti.m`, `chartsaver.m`).

---

## 🚀 Getting Started

### Prerequisites

#### Flutter Mobile Client
* Flutter SDK (3.x recommended)
* Android SDK (minimum API Level 21)
* An Android device that supports `INFO_SUPPORTED_HARDWARE_LEVEL_3` or `RAW` capture capabilities.

#### MATLAB Toolbox
* MATLAB (R2021a or newer recommended)
* Image Processing Toolbox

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
* [matlab_analysis/](file:///c:/Users/ME/code/phoneimageraw/matlab_analysis) - Calibration and processing tools.
  * [dngread.m](file:///c:/Users/ME/code/phoneimageraw/matlab_analysis/dngread.m) - Reads raw DNG file data.
  * [unified_calibration.m](file:///c:/Users/ME/code/phoneimageraw/matlab_analysis/unified_calibration.m) - Sensor calibration script.
  * [extcolormulti.m](file:///c:/Users/ME/code/phoneimageraw/matlab_analysis/extcolormulti.m) - Color patch extraction logic.
