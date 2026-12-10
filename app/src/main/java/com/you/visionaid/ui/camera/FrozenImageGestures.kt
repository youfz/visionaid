package com.you.visionaid.ui.camera

import android.annotation.SuppressLint
import android.graphics.Matrix
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.widget.ImageView

/** Keeps the same viewport when the frozen frame is rendered in another visual mode. */
internal class FrozenImageGestures(private val image: ImageView) {
    private val matrix = Matrix()
    private var zoom = 1f
    private var offsetX = 0f
    private var offsetY = 0f
    private var enabled = false

    private val scaleDetector = ScaleGestureDetector(
        image.context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val newZoom = (zoom * detector.scaleFactor).coerceIn(1f, 8f)
                val ratio = newZoom / zoom
                val pivotX = detector.focusX - image.width / 2f
                val pivotY = detector.focusY - image.height / 2f
                offsetX = pivotX + (offsetX - pivotX) * ratio
                offsetY = pivotY + (offsetY - pivotY) * ratio
                zoom = newZoom
                updateMatrix()
                return true
            }
        },
    )

    private val dragDetector = GestureDetector(
        image.context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean = true

            override fun onScroll(
                e1: MotionEvent?,
                e2: MotionEvent,
                distanceX: Float,
                distanceY: Float,
            ): Boolean {
                if (e2.pointerCount != 1 || scaleDetector.isInProgress) return false
                offsetX -= distanceX
                offsetY -= distanceY
                updateMatrix()
                return true
            }
        },
    )

    init {
        attachTouchListener()
        image.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> updateMatrix() }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachTouchListener() {
        image.setOnTouchListener { _, event ->
            if (!enabled) return@setOnTouchListener false
            scaleDetector.onTouchEvent(event)
            dragDetector.onTouchEvent(event)
            true
        }
    }

    fun setEnabled(frozen: Boolean) {
        if (enabled == frozen) return
        enabled = frozen
        zoom = 1f
        offsetX = 0f
        offsetY = 0f
        image.scaleType = if (frozen) ImageView.ScaleType.MATRIX else ImageView.ScaleType.CENTER_CROP
        updateMatrix()
    }

    fun updateMatrix() {
        val drawable = image.drawable ?: return
        if (!enabled || image.width == 0 || image.height == 0) return
        val width = drawable.intrinsicWidth.toFloat()
        val height = drawable.intrinsicHeight.toFloat()
        if (width <= 0f || height <= 0f) return

        val scale = maxOf(image.width / width, image.height / height) * zoom
        val boundsX = ((width * scale - image.width) / 2f).coerceAtLeast(0f)
        val boundsY = ((height * scale - image.height) / 2f).coerceAtLeast(0f)
        offsetX = offsetX.coerceIn(-boundsX, boundsX)
        offsetY = offsetY.coerceIn(-boundsY, boundsY)
        matrix.setScale(scale, scale)
        matrix.postTranslate(offsetX - boundsX, offsetY - boundsY)
        image.imageMatrix = matrix
    }
}
