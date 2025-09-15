package com.example.camera_plus

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.util.Size
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.YuvImage
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.tooling.preview.Preview as ComposePreview
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.example.camera_plus.ui.theme.Camera_plusTheme
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.framework.image.MPImage
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarker
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarkerResult
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarker.FaceLandmarkerOptions
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors


class MainActivity : ComponentActivity() {
    private val cameraExecutor = Executors.newSingleThreadExecutor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Request camera permission
        val requestPermissionLauncher =
            registerForActivityResult(ActivityResultContracts.RequestPermission()) { isGranted: Boolean ->
                if (isGranted) {
                    // Permission granted
                }
            }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissionLauncher.launch(Manifest.permission.CAMERA)
        }

        setContent {
            Camera_plusTheme {
                Scaffold(modifier = Modifier.fillMaxSize()) { it ->
                    CameraXWithMediaPipe()
                }
            }
        }
    }

    override fun onPause() {
        super.onPause()
        // Pause drawing để tránh BufferQueue issues
    }
    
    override fun onResume() {
        super.onResume()
        // Resume drawing
    }
    
    override fun onDestroy() {
        super.onDestroy()
        cameraExecutor.shutdown()
    }
}


@Composable
fun CameraXWithMediaPipe() {
    val context = LocalContext.current
    val overlayView = remember { OverlayView(context, null) } 
    overlayView.setShowLandmarkNumbers(true)
    // Lifecycle aware để tránh BufferQueue abandoned
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            when (event) {
                androidx.lifecycle.Lifecycle.Event.ON_PAUSE -> {
                    overlayView.pauseDrawing()
                }
                androidx.lifecycle.Lifecycle.Event.ON_RESUME -> {
                    overlayView.resumeDrawing()
                }
                androidx.lifecycle.Lifecycle.Event.ON_DESTROY -> {
                    overlayView.clear()
                }
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }
    var previewView by remember { mutableStateOf<androidx.camera.view.PreviewView?>(null) }

    // Create a new FaceLandmarker instance with proper result listener
    val faceLandmarkerWithListener = remember {
        val baseOptions = BaseOptions.builder()
            .setModelAssetPath("face_landmarker.task")
            .build()
        val options = FaceLandmarkerOptions.builder()
            .setBaseOptions(baseOptions)
            .setNumFaces(5)
            .setRunningMode(RunningMode.LIVE_STREAM)
            .setResultListener { result, inputImage ->
                overlayView.post {
                    overlayView.setResults(
                        result, 
                        inputImage.height, 
                        inputImage.width, 
                        RunningMode.LIVE_STREAM
                    )
                }
            }
            .setErrorListener { error ->
                error.printStackTrace()
            }
            .build()
        FaceLandmarker.createFromOptions(context, options)
    }

    Box(modifier = Modifier.fillMaxSize()) {
        AndroidView(
            factory = { ctx ->
                val frameLayout = FrameLayout(ctx)
                val preview = androidx.camera.view.PreviewView(ctx)
                previewView = preview
                frameLayout.addView(preview)
                frameLayout.addView(overlayView)

                val cameraProviderFuture = ProcessCameraProvider.getInstance(ctx)
                cameraProviderFuture.addListener({
                    val cameraProvider = cameraProviderFuture.get()
                    val previewUseCase = Preview.Builder()
                        .build().also { previewCase ->
                            previewCase.setSurfaceProvider(preview.surfaceProvider)
                            
                            // Lấy camera preview dimensions và set vào OverlayView
                            previewCase.resolutionInfo?.let { resolutionInfo ->
                                val resolution = resolutionInfo.resolution
                                // Camera resolution: width x height (landscape format)
                                overlayView.setCameraPreviewSize(resolution.width, resolution.height)
                            }
                        }
                    val imageAnalyzer = ImageAnalysis.Builder()
//                        .setTargetResolution(Size(1280, 720))
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .build()
                    imageAnalyzer.setAnalyzer(ContextCompat.getMainExecutor(ctx), { imageProxy ->
                        // Cũng có thể lấy dimensions từ imageProxy
                        // val width = imageProxy.width
                        // val height = imageProxy.height
                        // overlayView.setCameraPreviewSize(width, height)
                        
                        processImageProxy(imageProxy, faceLandmarkerWithListener, overlayView)
                    })
                    try {
                        cameraProvider.unbindAll()
                        cameraProvider.bindToLifecycle(
                            ctx as ComponentActivity,
                            CameraSelector.DEFAULT_FRONT_CAMERA,
                            previewUseCase,
                            imageAnalyzer
                        )
                    } catch (exc: Exception) {
                        exc.printStackTrace()
                    }
                }, ContextCompat.getMainExecutor(ctx))
                frameLayout
            },
            modifier = Modifier.fillMaxSize()
        )
    }
}

fun processImageProxy(
    imageProxy: ImageProxy,
    faceLandmarker: FaceLandmarker,
    overlayView: OverlayView
) {
    try {
        // Option 2: Lấy camera dimensions từ imageProxy (reliable method)
        // ImageProxy chứa actual camera output dimensions và rotation info
        val cameraWidth = imageProxy.width   // Camera width 
        val cameraHeight = imageProxy.height // Camera height
        val imageRotation = imageProxy.imageInfo.rotationDegrees // Camera rotation (0, 90, 180, 270)
        
        // Update OverlayView với camera dimensions + rotation information
        // Auto-detect coordinate transformation dựa trên rotation
        overlayView.setCameraPreviewSize(cameraWidth, cameraHeight, imageRotation)
        
        // Test coordinate transformation (chỉ log lần đầu)
        if (cameraWidth > 0 && cameraHeight > 0) {
            overlayView.testCoordinateTransformation()
        }
        
        val bitmap = imageProxyToBitmap(imageProxy)
        val mpImage = BitmapImageBuilder(bitmap).build()
        faceLandmarker.detectAsync(mpImage, System.currentTimeMillis())
    } catch (e: Exception) {
        // Catch any processing errors để tránh crash
        e.printStackTrace()
    } finally {
        imageProxy.close() // Đảm bảo luôn close imageProxy
    }
}

private fun imageProxyToBitmap(imageProxy: ImageProxy): Bitmap {
    val yBuffer = imageProxy.planes[0].buffer // Y
    val vuBuffer = imageProxy.planes[2].buffer // VU

    val ySize = yBuffer.remaining()
    val vuSize = vuBuffer.remaining()

    val nv21 = ByteArray(ySize + vuSize)

    yBuffer.get(nv21, 0, ySize)
    vuBuffer.get(nv21, ySize, vuSize)

    val yuvImage = YuvImage(nv21, ImageFormat.NV21, imageProxy.width, imageProxy.height, null)
    val out = ByteArrayOutputStream()
    yuvImage.compressToJpeg(Rect(0, 0, yuvImage.width, yuvImage.height), 50, out)
    val imageBytes = out.toByteArray()
    return BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.size)
}

@ComposePreview(showBackground = true)
@Composable
fun CameraPreview() {
    Camera_plusTheme {
        CameraXWithMediaPipe()
    }
}