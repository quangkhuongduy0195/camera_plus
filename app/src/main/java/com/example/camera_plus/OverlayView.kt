package com.example.camera_plus

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.util.Log
import android.view.View
import androidx.core.content.ContextCompat
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarker
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarkerResult
import kotlin.math.max
import kotlin.math.min

class OverlayView(context: Context?, attrs: AttributeSet?) :
    View(context, attrs) {

    private var results: FaceLandmarkerResult? = null
    private var linePaint = Paint()
    private var pointPaint = Paint()
    
    private var imageWidth: Int = 1
    private var imageHeight: Int = 1
    private var scaleX: Float = 1f
    private var scaleY: Float = 1f
    private var offsetX: Float = 0f
    private var offsetY: Float = 0f

    init {
        initPaints()
    }

    fun clear() {
        results = null
        linePaint.reset()
        pointPaint.reset()
        invalidate()
        initPaints()
    }

    private fun initPaints() {
        linePaint.color =
            ContextCompat.getColor(context!!, R.color.mp_color_primary)
        linePaint.strokeWidth = 8f
        linePaint.style = Paint.Style.STROKE

        pointPaint.color = Color.YELLOW
        pointPaint.strokeWidth = 8f
        pointPaint.style = Paint.Style.FILL
    }

    override fun draw(canvas: Canvas) {
        super.draw(canvas)
        results?.let { faceLandmarkerResult ->
            for (landmark in faceLandmarkerResult.faceLandmarks()) {
                Log.d("OverlayView", "Drawing ${landmark.size} landmarks")
                for (normalizedLandmark in landmark) {
                    // Áp dụng transformation chính xác để khớp với preview
                    val x = ((1.0f - normalizedLandmark.y()) * scaleX) + offsetX
                    val y = ((1.0f - normalizedLandmark.x()) * scaleY) + offsetY
                    
                    canvas.drawPoint(x, y, pointPaint)
                }
            }
        }
    }

    fun setResults(
        faceLandmarkerResults: FaceLandmarkerResult,
        imageHeight: Int,
        imageWidth: Int,
        runningMode: RunningMode = RunningMode.IMAGE
    ) {
        results = faceLandmarkerResults
        this.imageWidth = imageWidth
        this.imageHeight = imageHeight
        
        calculateTransformation()
        invalidate()
    }
    
    fun setPreviewSize(previewWidth: Int, previewHeight: Int) {
        // Cập nhật khi có thông tin về preview size thực tế
        calculateTransformation()
    }
    
    private fun calculateTransformation() {
        if (width == 0 || height == 0) return
        
        // Sử dụng aspect ratio của view thực tế (preview aspect ratio)
        val viewAspectRatio = width.toFloat() / height.toFloat()
        
        // MediaPipe landmarks được normalize theo image size
        // Nếu camera rotate 90 độ thì swap imageWidth và imageHeight
        val rotatedImageWidth = imageHeight.toFloat()
        val rotatedImageHeight = imageWidth.toFloat()
        val imageAspectRatio = rotatedImageWidth / rotatedImageHeight
        
        Log.d("OverlayView", "View aspect ratio: $viewAspectRatio, Image aspect ratio: $imageAspectRatio")
        
        if (imageAspectRatio > viewAspectRatio) {
            // Image rộng hơn view - fit theo height
            scaleY = height.toFloat()
            scaleX = height.toFloat() * imageAspectRatio
            offsetY = 0f
            offsetX = (width - scaleX) / 2f
        } else {
            // Image cao hơn view - fit theo width
            scaleX = width.toFloat()
            scaleY = width.toFloat() / imageAspectRatio
            offsetX = 0f
            offsetY = (height - scaleY) / 2f
        }
        
        Log.d("OverlayView", "Scale: ($scaleX, $scaleY), Offset: ($offsetX, $offsetY)")
    }
}

