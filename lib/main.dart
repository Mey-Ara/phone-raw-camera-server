import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:permission_handler/permission_handler.dart';
import 'package:network_info_plus/network_info_plus.dart';
import 'camera_server.dart';

void main() {
  runApp(const MyApp());
}

class MyApp extends StatelessWidget {
  const MyApp({super.key});

  @override
  Widget build(BuildContext context) {
    return MaterialApp(
      title: 'RAW Camera Server',
      debugShowCheckedModeBanner: false,
      theme: ThemeData.dark().copyWith(
        colorScheme: ColorScheme.dark(
          primary: const Color(0xFF6200EE),
          secondary: const Color(0xFF03DAC5),
        ),
        scaffoldBackgroundColor: const Color(0xFF121212),
      ),
      home: const HomePage(),
    );
  }
}

class HomePage extends StatefulWidget {
  const HomePage({super.key});

  @override
  State<HomePage> createState() => _HomePageState();
}

class _HomePageState extends State<HomePage> {
  String _status = 'Starting...';
  String _ipAddress = 'http://...';
  String _rawSupport = 'Checking...';
  Color _statusColor = Colors.grey;
  Color _rawSupportColor = Colors.grey;

  CameraServer? _server;
  static const platform = MethodChannel('com.phoneraw.app/camera');

  // Camera selection
  List<Map<String, dynamic>> _cameras = [];
  String? _selectedCameraId;
  Map<String, dynamic>? _selectedCamera;

  // Preview
  int? _textureId;
  bool _previewStarted = false;

  // Screen wakelock
  bool _keepScreenOn = true; // Default ON

  // Manual Exposure
  bool _manualExposure = false;
  double _iso = 100;
  double _exposureSec = 0.01; // 1/100s

  @override
  void initState() {
    super.initState();
    _initialize();
  }

  Future<void> _initialize() async {
    // Request permissions
    final cameraStatus = await Permission.camera.request();

    if (!cameraStatus.isGranted) {
      setState(() {
        _status = '❌ Permission denied';
        _statusColor = Colors.red;
      });
      return;
    }

    // Enable keep screen on by default
    await _toggleKeepScreenOn(true);

    // Get available cameras
    await _loadCameras();

    // Get IP address
    try {
      final info = NetworkInfo();
      final wifiIP = await info.getWifiIP();
      if (wifiIP != null) {
        setState(() {
          _ipAddress = 'http://$wifiIP:8080';
        });
      }
    } catch (e) {
      setState(() {
        _ipAddress = 'Could not get IP';
      });
    }

    // Start preview
    await _startPreview();

    // Start server
    _startServer();
  }

  Future<void> _loadCameras() async {
    try {
      final cameras = await platform.invokeMethod<List>('getCameras');
      if (cameras != null && cameras.isNotEmpty) {
        setState(() {
          _cameras = cameras.map((c) => Map<String, dynamic>.from(c)).toList();

          // Find first RAW-capable camera
          final rawCamera = _cameras.firstWhere(
            (c) => c['rawSupported'] == true,
            orElse: () => _cameras.first,
          );
          _selectedCameraId = rawCamera['id'];
          _selectedCamera = rawCamera;
        });

        // Select camera
        await platform.invokeMethod('selectCamera', {
          'cameraId': _selectedCameraId,
        });
        await _updateRawSupport();
      }
    } catch (e) {
      print('Error loading cameras: $e');
    }
  }

  Future<void> _selectCamera(String cameraId) async {
    // Stop current preview
    if (_previewStarted) {
      await platform.invokeMethod('stopPreview');
      setState(() {
        _previewStarted = false;
        _textureId = null;
      });
    }

    // Select new camera
    await platform.invokeMethod('selectCamera', {'cameraId': cameraId});

    final camera = _cameras.firstWhere((c) => c['id'] == cameraId);
    setState(() {
      _selectedCameraId = cameraId;
      _selectedCamera = camera;
    });

    await _updateRawSupport();

    // Start preview with new camera
    await _startPreview();
  }

  Future<void> _updateRawSupport() async {
    try {
      final rawSupport = await platform.invokeMethod<Map>('checkRawSupport');
      final isSupported = rawSupport?['isSupported'] as bool? ?? false;
      final message = rawSupport?['message'] as String? ?? 'Unknown';

      setState(() {
        if (isSupported) {
          _rawSupport = '✅ $message';
          _rawSupportColor = Colors.green;
        } else {
          _rawSupport = '❌ $message';
          _rawSupportColor = Colors.red;
        }
      });
    } catch (e) {
      setState(() {
        _rawSupport = '❌ Error';
        _rawSupportColor = Colors.red;
      });
    }
  }

  Future<void> _startPreview() async {
    try {
      final textureId = await platform.invokeMethod<int>('startPreview');
      if (textureId != null && textureId >= 0) {
        setState(() {
          _textureId = textureId;
          _previewStarted = true;
        });
      }
    } catch (e) {
      print('Error starting preview: $e');
    }
  }

  Future<void> _toggleKeepScreenOn(bool value) async {
    try {
      await platform.invokeMethod('setKeepScreenOn', {'keepOn': value});
      setState(() {
        _keepScreenOn = value;
      });
    } catch (e) {
      print('Error setting keep screen on: $e');
    }
  }

  Future<void> _updateExposure() async {
    try {
      if (_manualExposure) {
        await platform.invokeMethod('setExposure', {
          'iso': _iso.toInt(),
          'sec': _exposureSec,
        });
      } else {
        await platform.invokeMethod('setAutoExposure');
      }
    } catch (e) {
      print('Error setting exposure: $e');
    }
  }

  Future<void> _startServer() async {
    try {
      _server = CameraServer(platform);
      await _server!.start();

      setState(() {
        _status = '🟢 Running';
        _statusColor = Colors.green;
      });
    } catch (e) {
      setState(() {
        _status = '❌ Failed';
        _statusColor = Colors.red;
      });
    }
  }

  @override
  void dispose() {
    platform.invokeMethod('stopPreview');
    platform.invokeMethod('setKeepScreenOn', {'keepOn': false});
    _server?.stop();
    super.dispose();
  }

  String _getCameraDetails() {
    if (_selectedCamera == null) return '';

    final cam = _selectedCamera!;
    final mp = (cam['megapixels'] as num?)?.toStringAsFixed(1) ?? '?';
    final focal = (cam['focalLength'] as num?)?.toStringAsFixed(1) ?? '?';
    final sensorW = (cam['sensorWidth'] as num?)?.toStringAsFixed(2) ?? '?';
    final sensorH = (cam['sensorHeight'] as num?)?.toStringAsFixed(2) ?? '?';
    final rawW = cam['rawWidth'] as int? ?? 0;
    final rawH = cam['rawHeight'] as int? ?? 0;
    final rawSupported = cam['rawSupported'] as bool? ?? false;

    final lines = <String>[
      '📐 ${mp}MP | Focal: ${focal}mm',
      '📏 Sensor: ${sensorW}×${sensorH}mm',
    ];

    if (rawSupported && rawW > 0) {
      lines.add('📷 RAW: ${rawW}×${rawH}');
    }

    return lines.join('\n');
  }

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      body: SafeArea(
        child: Column(
          children: [
            // Camera Preview
            Container(
              height: 260,
              width: double.infinity,
              color: Colors.black,
              child: _textureId != null
                  ? Texture(textureId: _textureId!)
                  : const Center(
                      child: CircularProgressIndicator(color: Colors.white),
                    ),
            ),

            // Camera Selector
            Container(
              padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 6),
              color: Colors.black87,
              child: Row(
                children: [
                  const Icon(Icons.camera_alt, color: Colors.white70, size: 18),
                  const SizedBox(width: 8),
                  Expanded(
                    child: DropdownButton<String>(
                      value: _selectedCameraId,
                      dropdownColor: Colors.grey[900],
                      isExpanded: true,
                      underline: const SizedBox(),
                      style: const TextStyle(color: Colors.white, fontSize: 12),
                      items: _cameras.map((camera) {
                        final rawSupported = camera['rawSupported'] as bool;
                        return DropdownMenuItem<String>(
                          value: camera['id'] as String,
                          child: Row(
                            children: [
                              Icon(
                                rawSupported ? Icons.raw_on : Icons.raw_off,
                                color: rawSupported
                                    ? Colors.green
                                    : Colors.grey,
                                size: 14,
                              ),
                              const SizedBox(width: 6),
                              Expanded(
                                child: Text(
                                  camera['name'] as String,
                                  overflow: TextOverflow.ellipsis,
                                  style: TextStyle(
                                    color: rawSupported
                                        ? Colors.white
                                        : Colors.grey[500],
                                    fontSize: 12,
                                  ),
                                ),
                              ),
                            ],
                          ),
                        );
                      }).toList(),
                      onChanged: (cameraId) {
                        if (cameraId != null) {
                          _selectCamera(cameraId);
                        }
                      },
                    ),
                  ),
                ],
              ),
            ),

            // Camera Properties
            if (_selectedCamera != null)
              Container(
                width: double.infinity,
                padding: const EdgeInsets.all(10),
                color: Colors.grey[900],
                child: Text(
                  _getCameraDetails(),
                  style: TextStyle(
                    fontSize: 11,
                    color: Colors.grey[400],
                    fontFamily: 'monospace',
                    height: 1.4,
                  ),
                ),
              ),

            // Info Section
            Expanded(
              child: SingleChildScrollView(
                padding: const EdgeInsets.all(12.0),
                child: Column(
                  children: [
                    // Status Row
                    Row(
                      mainAxisAlignment: MainAxisAlignment.spaceBetween,
                      children: [
                        const Text(
                          'Server:',
                          style: TextStyle(color: Colors.grey, fontSize: 12),
                        ),
                        Text(
                          _status,
                          style: TextStyle(color: _statusColor, fontSize: 12),
                        ),
                      ],
                    ),
                    const SizedBox(height: 4),

                    // RAW Support Row
                    Row(
                      mainAxisAlignment: MainAxisAlignment.spaceBetween,
                      children: [
                        const Text(
                          'RAW:',
                          style: TextStyle(color: Colors.grey, fontSize: 12),
                        ),
                        Flexible(
                          child: Text(
                            _rawSupport,
                            style: TextStyle(
                              color: _rawSupportColor,
                              fontSize: 11,
                            ),
                            overflow: TextOverflow.ellipsis,
                          ),
                        ),
                      ],
                    ),
                    const SizedBox(height: 8),

                    // Keep Screen On Toggle
                    Row(
                      mainAxisAlignment: MainAxisAlignment.spaceBetween,
                      children: [
                        const Text(
                          'Keep Screen On:',
                          style: TextStyle(color: Colors.grey, fontSize: 12),
                        ),
                        Transform.scale(
                          scale: 0.8,
                          child: Switch(
                            value: _keepScreenOn,
                            onChanged: _toggleKeepScreenOn,
                            activeColor: Colors.green,
                          ),
                        ),
                      ],
                    ),

                    const SizedBox(height: 16),
                    // Manual Exposure Section
                    Container(
                      padding: const EdgeInsets.all(12),
                      decoration: BoxDecoration(
                        color: Colors.grey[900],
                        borderRadius: BorderRadius.circular(8),
                        border: _manualExposure
                            ? Border.all(color: Colors.amber)
                            : null,
                      ),
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Row(
                            mainAxisAlignment: MainAxisAlignment.spaceBetween,
                            children: [
                              const Text(
                                'Manual Exposure',
                                style: TextStyle(
                                  color: Colors.white,
                                  fontWeight: FontWeight.bold,
                                ),
                              ),
                              Switch(
                                value: _manualExposure,
                                activeColor: Colors.amber,
                                onChanged: (val) {
                                  setState(() => _manualExposure = val);
                                  _updateExposure();
                                },
                              ),
                            ],
                          ),
                          if (_manualExposure) ...[
                            const SizedBox(height: 8),
                            // ISO Slider
                            Row(
                              children: [
                                SizedBox(
                                  width: 40,
                                  child: Text(
                                    'ISO\n${_iso.toInt()}',
                                    style: const TextStyle(fontSize: 10),
                                  ),
                                ),
                                Expanded(
                                  child: Slider(
                                    value: _iso,
                                    min: 50,
                                    max: 3200,
                                    divisions: 63,
                                    activeColor: Colors.amber,
                                    label: _iso.toInt().toString(),
                                    onChanged: (val) {
                                      setState(() => _iso = val);
                                      _updateExposure();
                                    },
                                  ),
                                ),
                              ],
                            ),
                            // Shutter Speed Slider
                            Row(
                              children: [
                                SizedBox(
                                  width: 40,
                                  child: Text(
                                    'Time\n1/${(1 / _exposureSec).round()}',
                                    style: const TextStyle(fontSize: 10),
                                  ),
                                ),
                                Expanded(
                                  child: Slider(
                                    value: _exposureSec,
                                    min: 0.0001, // 1/10000s
                                    max: 0.5, // 0.5s
                                    divisions: 100,
                                    activeColor: Colors.amber,
                                    label: '1/${(1 / _exposureSec).round()}',
                                    onChanged: (val) {
                                      setState(() => _exposureSec = val);
                                      _updateExposure();
                                    },
                                  ),
                                ),
                              ],
                            ),
                          ],
                        ],
                      ),
                    ),
                    const Divider(color: Colors.grey, height: 16),

                    // URL
                    const Text(
                      'Access URL',
                      style: TextStyle(color: Colors.grey, fontSize: 11),
                    ),
                    const SizedBox(height: 4),
                    SelectableText(
                      _ipAddress,
                      style: const TextStyle(
                        fontSize: 16,
                        fontWeight: FontWeight.bold,
                        color: Colors.white,
                      ),
                    ),
                    const SizedBox(height: 8),

                    // Instructions
                    Container(
                      padding: const EdgeInsets.all(8),
                      decoration: BoxDecoration(
                        color: Colors.grey[850],
                        borderRadius: BorderRadius.circular(6),
                      ),
                      child: Text(
                        'curl -o photo.dng $_ipAddress/shoot',
                        textAlign: TextAlign.center,
                        style: TextStyle(
                          fontSize: 10,
                          color: Colors.grey[400],
                          fontFamily: 'monospace',
                        ),
                      ),
                    ),
                  ],
                ),
              ),
            ),
          ],
        ),
      ),
    );
  }
}
