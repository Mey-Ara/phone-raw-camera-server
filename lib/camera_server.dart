import 'dart:io';
import 'dart:convert';
import 'dart:typed_data';
import 'package:flutter/services.dart';
import 'package:shelf/shelf.dart';
import 'package:shelf/shelf_io.dart' as shelf_io;
import 'package:shelf_router/shelf_router.dart';

class CameraServer {
  final MethodChannel _platform;
  HttpServer? _server;

  CameraServer(this._platform);

  Future<void> start({int port = 8080}) async {
    final router = Router();

    // Home page
    router.get('/', (Request request) {
      return Response.ok(_homePage(), headers: {'content-type': 'text/html'});
    });

    // Capture RAW photo
    router.get('/shoot', (Request request) async {
      try {
        final Uint8List? dngBytes = await _platform.invokeMethod<Uint8List>(
          'captureRaw',
        );

        if (dngBytes == null) {
          return Response.internalServerError(body: 'Failed to capture image');
        }

        return Response.ok(
          dngBytes,
          headers: {
            'content-type': 'image/x-adobe-dng',
            'content-disposition': 'attachment; filename="photo.dng"',
          },
        );
      } catch (e) {
        return Response.internalServerError(body: 'Capture failed: $e');
      }
    });

    // Analyze Color Chart
    router.get('/analyze', (Request request) async {
      try {
        final rows =
            int.tryParse(request.url.queryParameters['rows'] ?? '10') ?? 10;
        final cols =
            int.tryParse(request.url.queryParameters['cols'] ?? '14') ?? 14;

        final List<dynamic>? results = await _platform.invokeMethod(
          'analyzeChart',
          {'rows': rows, 'cols': cols},
        );

        if (results == null) {
          return Response.internalServerError(
            body: 'Analysis failed (null result)',
          );
        }

        // Convert to simple JSON string manually or use jsonEncode (need dart:convert)
        // Since we didn't import dart:convert, a simple toString fallback or adding import is better.
        // Let's rely on standard toString for now, or assume user adds imports.
        // Wait, standard dart:convert is best.

        return Response.ok(
          jsonEncode(results),
          headers: {'content-type': 'application/json'},
        );
      } catch (e) {
        return Response.internalServerError(body: 'Analysis error: $e');
      }
    });

    // Status endpoint
    router.get('/status', (Request request) async {
      try {
        final rawSupport = await _platform.invokeMethod<Map>('checkRawSupport');
        return Response.ok(
          '{"status": "running", "rawSupported": ${rawSupport?['isSupported']}, "message": "${rawSupport?['message']}"}',
          headers: {'content-type': 'application/json'},
        );
      } catch (e) {
        return Response.ok(
          '{"status": "running", "error": "$e"}',
          headers: {'content-type': 'application/json'},
        );
      }
    });

    final handler = const Pipeline()
        .addMiddleware(logRequests())
        .addHandler(router.call);

    _server = await shelf_io.serve(handler, InternetAddress.anyIPv4, port);
    print(
      'Server running at http://${_server!.address.address}:${_server!.port}',
    );
  }

  void stop() {
    _server?.close();
  }

  String _homePage() {
    return '''
<!DOCTYPE html>
<html>
<head>
  <title>RAW Camera Server</title>
  <meta name="viewport" content="width=device-width, initial-scale=1">
  <style>
    body {
      font-family: -apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, sans-serif;
      background: #121212;
      color: #fff;
      text-align: center;
      padding: 40px 20px;
      margin: 0;
    }
    h1 { color: #03DAC5; margin-bottom: 40px; }
    .btn {
      display: inline-block;
      background: #6200EE;
      color: #fff;
      padding: 20px 60px;
      font-size: 24px;
      border: none;
      border-radius: 12px;
      cursor: pointer;
      text-decoration: none;
      margin: 20px;
      transition: background 0.3s;
    }
    .btn:hover { background: #3700B3; }
    .info {
      color: #888;
      margin-top: 40px;
      font-size: 14px;
    }
    code {
      background: #333;
      padding: 4px 8px;
      border-radius: 4px;
    }
  </style>
</head>
<body>
  <h1>📷 RAW Camera Server</h1>
  <a href="/shoot" class="btn" download="photo.dng">📸 Capture RAW Photo</a>
  <div class="info">
    <p>Or use command line:</p>
    <code>curl -o photo.dng http://YOUR_IP:8080/shoot</code>
  </div>
</body>
</html>
''';
  }
}
