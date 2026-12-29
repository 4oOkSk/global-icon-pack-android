package com.richardluo.globalIconPack.utils

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import androidx.core.graphics.createBitmap

class BitmapCache {
  private class CachedBitmap(val width: Int, val height: Int, val bitmap: Bitmap)

  @Volatile private var cached: CachedBitmap? = null

  fun invalidate() { cached = null }

  fun getBitmap(bounds: Rect, draw: Canvas.() -> Unit): Bitmap? {
    val width = bounds.width()
    val height = bounds.height()
    if (width <= 0 || height <= 0) return null
    cached?.let { if (width == it.width && height == it.height) return it.bitmap }

    val bitmap = createBitmap(safeIconBitmapSize(width), safeIconBitmapSize(height))
    Canvas(bitmap).apply {
      scale(bitmap.width.toFloat() / width, bitmap.height.toFloat() / height)
      translate(-bounds.left.toFloat(), -bounds.top.toFloat())
      draw()
    }
    cached = CachedBitmap(width, height, bitmap)
    return bitmap
  }
}
