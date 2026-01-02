package com.phoneraw.phone_raw_camera

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.graphics.SurfaceTexture
import android.hardware.camera2.*
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.util.Size
import android.util.SizeF
import android.view.Surface
import android.view.WindowManager
import androidx.core.app.ActivityCompat
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.MethodChannel
import io.flutter.view.TextureRegistry
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors
import android.hardware.camera2.DngCreator
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.suspendCoroutine
import kotlinx.coroutines.*

class MainActivity : FlutterActivity() {
    private val CHANNEL = "com.phoneraw.app/camera"
    private val TAG = "RawCamera"
    
    private var cameraManager: CameraManager? = null
    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var imageReader: ImageReader? = null
    private var backgroundHandler: Handler? = null
    private var backgroundThread: HandlerThread? = null
    private var cameraCharacteristics: CameraCharacteristics? = null
    private var currentCameraId: String? = null
    
    // Preview
    private var textureEntry: TextureRegistry.SurfaceTextureEntry? = null
    private var previewSurface: Surface? = null
    
    private val mainScope = CoroutineScope(Dispatchers.Main + SupervisorJob())

    data class CameraInfo(
        val id: String,
        val name: String,
        val rawSupported: Boolean,
        val rawSize: Size?,
        val facing: Int,
        val focalLength: Float,
        val sensorSize: SizeF?,
        val megapixels: Float
    )
    
    private val availableCameras = mutableListOf<CameraInfo>()

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        
        cameraManager = getSystemService(Context.CAMERA_SERVICE) as CameraManager
        startBackgroundThread()
        scanCameras()
        
        MethodChannel(flutterEngine.dartExecutor.binaryMessenger, CHANNEL).setMethodCallHandler { call, result ->
            when (call.method) {
                "getCameras" -> {
                    val cameras = availableCameras.map { cam ->
                        mapOf(
                            "id" to cam.id,
                            "name" to cam.name,
                            "rawSupported" to cam.rawSupported,
                            "rawWidth" to (cam.rawSize?.width ?: 0),
                            "rawHeight" to (cam.rawSize?.height ?: 0),
                            "focalLength" to cam.focalLength,
                            "sensorWidth" to (cam.sensorSize?.width ?: 0f),
                            "sensorHeight" to (cam.sensorSize?.height ?: 0f),
                            "megapixels" to cam.megapixels,
                            "facing" to cam.facing
                        )
                    }
                    result.success(cameras)
                }
                "selectCamera" -> {
                    val cameraId = call.argument<String>("cameraId")
                    if (cameraId != null) {
                        currentCameraId = cameraId
                        cameraCharacteristics = cameraManager?.getCameraCharacteristics(cameraId)
                        result.success(true)
                    } else {
                        result.error("INVALID_CAMERA", "Camera ID is null", null)
                    }
                }
                "startPreview" -> {
                    mainScope.launch {
                        try {
                            val textureId = startPreview(flutterEngine)
                            result.success(textureId)
                        } catch (e: Exception) {
                            Log.e(TAG, "Preview error", e)
                            result.error("PREVIEW_ERROR", e.message, null)
                        }
                    }
                }
                "stopPreview" -> {
                    stopPreview()
                    result.success(true)
                }
                "captureRaw" -> {
                    mainScope.launch {
                        try {
                            val bytes = captureRawImage()
                            result.success(bytes)
                        } catch (e: Exception) {
                            Log.e(TAG, "Capture error", e)
                            result.error("CAPTURE_ERROR", e.message, null)
                        }
                    }
                }
                "checkRawSupport" -> {
                    val cam = availableCameras.find { it.id == currentCameraId }
                    if (cam != null) {
                        result.success(mapOf(
                            "isSupported" to cam.rawSupported,
                            "message" to if (cam.rawSupported) "RAW: ${cam.rawSize?.width}x${cam.rawSize?.height}" else "No RAW support"
                        ))
                    } else {
                        result.success(mapOf("isSupported" to false, "message" to "No camera selected"))
                    }
                }
                "setKeepScreenOn" -> {
                    val keepOn = call.argument<Boolean>("keepOn") ?: false
                    runOnUiThread {
                        if (keepOn) {
                            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                        } else {
                            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                        }
                    }
                    result.success(true)
                }
                else -> result.notImplemented()
            }
        }
    }
    
    private fun scanCameras() {
        availableCameras.clear()
        try {
            val manager = cameraManager ?: return
            
            Log.d(TAG, "=== Scanning ${manager.cameraIdList.size} cameras ===")
            
            for (cameraId in manager.cameraIdList) {
                try {
                    val characteristics = manager.getCameraCharacteristics(cameraId)
                    val facing = characteristics.get(CameraCharacteristics.LENS_FACING) ?: -1
                    
                    val capabilities = characteristics.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)
                    val supportsRaw = capabilities?.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_RAW) == true
                    
                    val map = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                    val rawSizes = if (supportsRaw) map?.getOutputSizes(ImageFormat.RAW_SENSOR) else null
                    val maxRawSize = rawSizes?.maxByOrNull { it.width * it.height }
                    
                    // Get JPEG sizes for megapixel count
                    val jpegSizes = map?.getOutputSizes(ImageFormat.JPEG)
                    val maxJpegSize = jpegSizes?.maxByOrNull { it.width * it.height }
                    val megapixels = if (maxJpegSize != null) {
                        (maxJpegSize.width.toLong() * maxJpegSize.height.toLong()) / 1_000_000f
                    } else 0f
                    
                    // Get focal length
                    val focalLengths = characteristics.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)
                    val focalLength = focalLengths?.firstOrNull() ?: 0f
                    
                    // Get sensor physical size
                    val sensorSize = characteristics.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
                    
                    // Simple naming: ID + facing + focal
                    val facingName = when (facing) {
                        CameraCharacteristics.LENS_FACING_BACK -> "Back"
                        CameraCharacteristics.LENS_FACING_FRONT -> "Front"
                        else -> "Ext"
                    }
                    
                    val rawTag = if (supportsRaw) " [RAW]" else ""
                    val name = "#$cameraId $facingName ${String.format("%.0f", megapixels)}MP ${String.format("%.1f", focalLength)}mm$rawTag"
                    
                    Log.d(TAG, "Camera $cameraId: facing=$facing, MP=$megapixels, focal=$focalLength, raw=$supportsRaw")
                    
                    availableCameras.add(CameraInfo(
                        id = cameraId,
                        name = name,
                        rawSupported = supportsRaw,
                        rawSize = maxRawSize,
                        facing = facing,
                        focalLength = focalLength,
                        sensorSize = sensorSize,
                        megapixels = megapixels
                    ))
                } catch (e: Exception) {
                    Log.e(TAG, "Error scanning camera $cameraId", e)
                }
            }
            
            // Sort: back cameras first, then by ID
            availableCameras.sortWith(compareBy(
                { it.facing != CameraCharacteristics.LENS_FACING_BACK },
                { it.id }
            ))
            
            // Set default to first RAW-capable back camera
            currentCameraId = availableCameras.find { 
                it.rawSupported && it.facing == CameraCharacteristics.LENS_FACING_BACK 
            }?.id ?: availableCameras.firstOrNull()?.id
            
            if (currentCameraId != null) {
                cameraCharacteristics = cameraManager?.getCameraCharacteristics(currentCameraId!!)
            }
            
            Log.d(TAG, "=== Found ${availableCameras.size} cameras. Default: $currentCameraId ===")
            
        } catch (e: Exception) {
            Log.e(TAG, "Error scanning cameras", e)
        }
    }

    private fun startBackgroundThread() {
        backgroundThread = HandlerThread("CameraBackground").also { it.start() }
        backgroundHandler = Handler(backgroundThread!!.looper)
    }

    private fun stopBackgroundThread() {
        backgroundThread?.quitSafely()
        try {
            backgroundThread?.join()
            backgroundThread = null
            backgroundHandler = null
        } catch (e: InterruptedException) {
            e.printStackTrace()
        }
    }
    
    private suspend fun startPreview(flutterEngine: FlutterEngine): Long = suspendCoroutine { continuation ->
        try {
            val cameraId = currentCameraId ?: throw Exception("No camera selected")
            val characteristics = cameraCharacteristics ?: throw Exception("No characteristics")
            
            if (ActivityCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                throw Exception("Camera permission not granted")
            }
            
            val map = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            val previewSizes = map?.getOutputSizes(SurfaceTexture::class.java)
            val previewSize = previewSizes?.find { it.width <= 1920 && it.height <= 1080 }
                ?: previewSizes?.firstOrNull()
                ?: Size(1920, 1080)
            
            // Create texture for Flutter
            textureEntry = flutterEngine.renderer.createSurfaceTexture()
            val surfaceTexture = textureEntry!!.surfaceTexture()
            surfaceTexture.setDefaultBufferSize(previewSize.width, previewSize.height)
            previewSurface = Surface(surfaceTexture)
            
            // Create RAW ImageReader if supported
            val cam = availableCameras.find { it.id == cameraId }
            if (cam?.rawSupported == true) {
                // FORCE MAXIMUM RAW SIZE
                val rawSizes = map?.getOutputSizes(ImageFormat.RAW_SENSOR)
                // Sort by area (width * height) descending to get largest
                val maxRawSize = rawSizes?.maxByOrNull { it.width * it.height }
                
                if (maxRawSize != null) {
                    // Close existing reader if any
                    imageReader?.close()
                    
                    // Create new reader with MAX resolution
                    // Max images = 3 to allow a bit of buffering
                    imageReader = ImageReader.newInstance(
                        maxRawSize.width,
                        maxRawSize.height,
                        ImageFormat.RAW_SENSOR,
                        3
                    )
                    Log.d(TAG, "Created RAW ImageReader: ${maxRawSize.width}x${maxRawSize.height}")
                }
            }
            
            cameraManager?.openCamera(cameraId, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    cameraDevice = camera
                    createPreviewSession(camera, continuation)
                }
                
                override fun onDisconnected(camera: CameraDevice) {
                    camera.close()
                    cameraDevice = null
                    continuation.resumeWithException(Exception("Camera disconnected"))
                }
                
                override fun onError(camera: CameraDevice, error: Int) {
                    camera.close()
                    cameraDevice = null
                    continuation.resumeWithException(Exception("Camera error: $error"))
                }
            }, backgroundHandler)
            
        } catch (e: Exception) {
            continuation.resumeWithException(e)
        }
    }
    
    private fun createPreviewSession(
        camera: CameraDevice,
        continuation: kotlin.coroutines.Continuation<Long>
    ) {
        try {
            val outputs = mutableListOf<OutputConfiguration>()
            
            previewSurface?.let { outputs.add(OutputConfiguration(it)) }
            imageReader?.surface?.let { outputs.add(OutputConfiguration(it)) }
            
            val sessionConfig = SessionConfiguration(
                SessionConfiguration.SESSION_REGULAR,
                outputs,
                Executors.newSingleThreadExecutor(),
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(session: CameraCaptureSession) {
                        captureSession = session
                        startRepeatingPreview(session)
                        continuation.resume(textureEntry?.id() ?: -1)
                    }
                    
                    override fun onConfigureFailed(session: CameraCaptureSession) {
                        continuation.resumeWithException(Exception("Session config failed"))
                    }
                }
            )
            
            camera.createCaptureSession(sessionConfig)
        } catch (e: Exception) {
            continuation.resumeWithException(e)
        }
    }
    
    private fun startRepeatingPreview(session: CameraCaptureSession) {
        try {
            val previewBuilder = cameraDevice?.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
            previewSurface?.let { previewBuilder?.addTarget(it) }
            
            previewBuilder?.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
            previewBuilder?.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
            
            previewBuilder?.build()?.let {
                session.setRepeatingRequest(it, null, backgroundHandler)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Preview error", e)
        }
    }
    
    private fun stopPreview() {
        try {
            captureSession?.stopRepeating()
        } catch (e: Exception) {}
        captureSession?.close()
        captureSession = null
        cameraDevice?.close()
        cameraDevice = null
        previewSurface?.release()
        previewSurface = null
        textureEntry?.release()
        textureEntry = null
        imageReader?.close()
        imageReader = null
    }

    private suspend fun captureRawImage(): ByteArray = withContext(Dispatchers.IO) {
        suspendCoroutine { continuation ->
            try {
                val camera = cameraDevice ?: throw Exception("Camera not open")
                val session = captureSession ?: throw Exception("No session")
                val reader = imageReader ?: throw Exception("No RAW support or reader not initialized")
                val characteristics = cameraCharacteristics ?: throw Exception("No characteristics")
                
                Log.d(TAG, "Starting RAW capture for camera $currentCameraId")
                
                // Do NOT stop preview - it can cause session issues on some devices
                // session.stopRepeating()

                var captureResultHolder: TotalCaptureResult? = null
                var hasResumed = false
                
                val captureBuilder = camera.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE)
                captureBuilder.addTarget(reader.surface)
                
                // Ensure the same settings as preview
                captureBuilder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                captureBuilder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                
                // Orientation
                val sensorOrientation = characteristics.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
                captureBuilder.set(CaptureRequest.JPEG_ORIENTATION, sensorOrientation)

                // Set image listener
                reader.setOnImageAvailableListener({ imgReader ->
                    if (hasResumed) return@setOnImageAvailableListener
                    
                    var image: Image? = null
                    try {
                        // Loop to drain any old images
                        var drainImg: Image? = null
                        while (true) {
                            drainImg = imgReader.acquireNextImage()
                            if (drainImg == null) break
                            // Keep the last one
                            image?.close()
                            image = drainImg
                        }
                        
                        // If acquireNextImage returned null but we didn't get any image yet, try acquireLatestImage
                        if (image == null) {
                            image = imgReader.acquireLatestImage()
                        }
                        
                        if (image == null) {
                            Log.w(TAG, "No image acquired")
                            return@setOnImageAvailableListener
                        }
                        
                        Log.d(TAG, "RAW Image acquired: ${image.width}x${image.height} ts=${image.timestamp}")
                        
                        // Found image!
                        Log.d(TAG, "Got Image! Size: ${image.width}x${image.height} Timestamp: ${image.timestamp}")

                        // Launch processing in separate IO thread to avoid blocking Camera Handler
                        mainScope.launch(Dispatchers.IO) {
                            try {
                                // Wait for captureResult (metadata)
                                var waitCount = 0
                                // Wait up to 10 seconds for metadata
                                while (captureResultHolder == null && waitCount < 1000) {
                                    delay(10)
                                    waitCount++
                                }
                                
                                val result = captureResultHolder
                                if (result == null) {
                                    image.close()
                                    if (!hasResumed) {
                                        hasResumed = true
                                        continuation.resumeWithException(Exception("Captured image but metadata never arrived (ts=${image.timestamp})"))
                                    }
                                    return@launch
                                }
                                
                                Log.d(TAG, "Got metadata! Creating DNG...")
                                
                                // Create DNG
                                val dngBytes = createDng(image, characteristics, result)
                                Log.d(TAG, "DNG created successfully: ${dngBytes.size} bytes")
                                
                                if (!hasResumed) {
                                    hasResumed = true
                                    continuation.resume(dngBytes)
                                }
                            } catch (e: Exception) {
                                Log.e(TAG, "Image processing error", e)
                                image.close()
                                if (!hasResumed) {
                                    hasResumed = true
                                    continuation.resumeWithException(e)
                                }
                            }
                        }
                    } catch (e: Exception) {
                        Log.e(TAG, "Image processing error", e)
                        image?.close()
                        if (!hasResumed) {
                            hasResumed = true
                            continuation.resumeWithException(e)
                        }
                    }
                }, backgroundHandler)
                
                // Start capture
                session.capture(captureBuilder.build(), object : CameraCaptureSession.CaptureCallback() {
                    override fun onCaptureCompleted(
                        session: CameraCaptureSession,
                        request: CaptureRequest,
                        result: TotalCaptureResult
                    ) {
                        Log.d(TAG, "Capture completed callback. Frame=${result.frameNumber}")
                        // In a real app we should match timestamps, but for single-shot this is likely fine
                        captureResultHolder = result
                    }
                    
                    override fun onCaptureFailed(
                        session: CameraCaptureSession,
                        request: CaptureRequest,
                        failure: CaptureFailure
                    ) {
                        Log.e(TAG, "Capture failed callback: ${failure.reason}")
                        // Only resume if we haven't already (image listener might be waiting)
                        // If image arrived but this failed, image listener will timeout and see null result
                    }
                }, backgroundHandler)
                
                // Timeout handler (15 seconds)
                backgroundHandler?.postDelayed({
                    if (!hasResumed) {
                        hasResumed = true
                        Log.e(TAG, "Global capture timeout (15s)")
                        continuation.resumeWithException(Exception("Capture timed out (15s). No image received."))
                    }
                }, 15000)
                
            } catch (e: Exception) {
                Log.e(TAG, "Capture setup exception", e)
                continuation.resumeWithException(e)
            }
        }
    }

    private fun createDng(
        image: Image,
        characteristics: CameraCharacteristics,
        captureResult: TotalCaptureResult
    ): ByteArray {
        val outputStream = ByteArrayOutputStream()
        
        try {
            val dngCreator = DngCreator(characteristics, captureResult)
            dngCreator.setOrientation(android.media.ExifInterface.ORIENTATION_NORMAL)
            dngCreator.writeImage(outputStream, image)
            dngCreator.close()
        } finally {
            image.close()
        }
        
        return outputStream.toByteArray()
    }

    override fun onDestroy() {
        super.onDestroy()
        stopPreview()
        stopBackgroundThread()
        mainScope.cancel()
    }
}
