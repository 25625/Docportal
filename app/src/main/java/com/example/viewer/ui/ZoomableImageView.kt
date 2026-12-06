package com.example.viewer.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.PointF
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.widget.ImageView

/**
 * Native pinch-to-zoom and pan ImageView with double-tap zoom toggle.
 * Blocks long-press and context actions for zero-export security.
 */
@SuppressLint("AppCompatCustomView")
class ZoomableImageView(context: Context) : ImageView(context) {

    private val matrixValues = FloatArray(9)
    private val imageMatrixLocal = Matrix()
    private val lastTouch = PointF()

    private var minScale = 1f
    private var maxScale = 5f
    private var currentScale = 1f
    private var isDragging = false

    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val factor = detector.scaleFactor
                val targetScale = (currentScale * factor).coerceIn(minScale, maxScale)
                val appliedFactor = targetScale / currentScale
                currentScale = targetScale
                imageMatrixLocal.postScale(appliedFactor, appliedFactor, detector.focusX, detector.focusY)
                clampTranslation()
                imageMatrix = imageMatrixLocal
                return true
            }
        }
    )

    private val gestureDetector = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (currentScale > minScale * 1.1f) {
                    resetZoom()
                } else {
                    val target = 2.5f
                    val factor = target / currentScale
                    currentScale = target
                    imageMatrixLocal.postScale(factor, factor, e.x, e.y)
                    clampTranslation()
                    imageMatrix = imageMatrixLocal
                }
                return true
            }
        }
    )

    init {
        scaleType = ScaleType.MATRIX
        isLongClickable = false
        isHapticFeedbackEnabled = false
        setOnLongClickListener { true }
    }

    override fun setImageBitmap(bm: Bitmap?) {
        super.setImageBitmap(bm)
        post { fitImageToView() }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && h > 0) {
            fitImageToView()
        }
    }

    fun resetZoom() {
        fitImageToView()
    }

    private fun fitImageToView() {
        val d = drawable ?: return
        val vw = width.toFloat()
        val vh = height.toFloat()
        val dw = d.intrinsicWidth.toFloat()
        val dh = d.intrinsicHeight.toFloat()
        if (vw <= 0f || vh <= 0f || dw <= 0f || dh <= 0f) return

        val scale = minOf(vw / dw, vh / dh)
        val dx = (vw - dw * scale) * 0.5f
        val dy = (vh - dh * scale) * 0.5f

        imageMatrixLocal.reset()
        imageMatrixLocal.postScale(scale, scale)
        imageMatrixLocal.postTranslate(dx, dy)
        minScale = 1f
        currentScale = 1f
        imageMatrix = imageMatrixLocal
    }

    private fun clampTranslation() {
        val d = drawable ?: return
        imageMatrixLocal.getValues(matrixValues)
        val transX = matrixValues[Matrix.MTRANS_X]
        val transY = matrixValues[Matrix.MTRANS_Y]
        val scaleX = matrixValues[Matrix.MSCALE_X]
        val scaleY = matrixValues[Matrix.MSCALE_Y]

        val contentW = d.intrinsicWidth * scaleX
        val contentH = d.intrinsicHeight * scaleY
        val vw = width.toFloat()
        val vh = height.toFloat()

        val fixX = computeClampDelta(transX, vw, contentW)
        val fixY = computeClampDelta(transY, vh, contentH)
        if (fixX != 0f || fixY != 0f) {
            imageMatrixLocal.postTranslate(fixX, fixY)
        }
    }

    private fun computeClampDelta(trans: Float, viewSize: Float, contentSize: Float): Float {
        return if (contentSize <= viewSize) {
            (viewSize - contentSize) * 0.5f - trans
        } else {
            val minTrans = viewSize - contentSize
            when {
                trans < minTrans -> minTrans - trans
                trans > 0f -> -trans
                else -> 0f
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(event)
        gestureDetector.onTouchEvent(event)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastTouch.set(event.x, event.y)
                isDragging = true
            }
            MotionEvent.ACTION_MOVE -> {
                if (isDragging && !scaleDetector.isInProgress && currentScale > minScale) {
                    val dx = event.x - lastTouch.x
                    val dy = event.y - lastTouch.y
                    imageMatrixLocal.postTranslate(dx, dy)
                    clampTranslation()
                    imageMatrix = imageMatrixLocal
                    lastTouch.set(event.x, event.y)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                isDragging = false
            }
            MotionEvent.ACTION_POINTER_UP -> {
                isDragging = false
            }
        }
        return true
    }
}
