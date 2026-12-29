package com.richardluo.globalIconPack.ui.components

import android.graphics.ColorFilter
import android.graphics.Rect
import android.graphics.drawable.Drawable
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidColorFilter
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.toArgb
import com.richardluo.globalIconPack.utils.PathDrawable

internal fun PathDrawable(pathData: String, color: Color, fill: Int = 1) =
  PathDrawable(pathData, color.toArgb(), fill)

class DrawablePainter(private val drawable: Drawable) : Painter() {

  private val oldBounds = Rect()

  override val intrinsicSize: Size
    get() = Size(drawable.intrinsicWidth.toFloat(), drawable.intrinsicHeight.toFloat())

  override fun DrawScope.onDraw() {
    val canvas = drawContext.canvas.nativeCanvas
    drawable.copyBounds(oldBounds)
    val width = size.width.toInt()
    val height = size.height.toInt()
    drawable.setBounds(0, 0, width, height)
    try {
      drawable.draw(canvas)
    } finally {
      drawable.bounds = oldBounds
    }
  }

  override fun applyAlpha(alpha: Float): Boolean {
    drawable.alpha = (alpha * 255).toInt()
    return true
  }

  override fun applyColorFilter(colorFilter: androidx.compose.ui.graphics.ColorFilter?): Boolean {
    drawable.colorFilter = colorFilter?.asAndroidColorFilter()
    return true
  }
}
