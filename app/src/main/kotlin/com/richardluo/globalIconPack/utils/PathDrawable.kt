package com.richardluo.globalIconPack.utils

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.util.Log
import androidx.core.graphics.PathParser
import com.richardluo.globalIconPack.utils.Logger.TAG

//  fill:
//  -1 inverse fill
//  0 no fill
//  1 fill
class PathDrawable(private val state: CState) : Drawable() {

  constructor(path: Path, color: Int, fill: Int = 1) : this(CState(path, color, fill))

  constructor(
    pathData: String,
    color: Int = android.graphics.Color.BLACK,
    fill: Int = 1,
  ) : this(
    Unit.runCatching { PathParser.createPathFromPathData(pathData) }
      .getOrElse {
        Log.e(TAG, "", it)
        Path()
      },
    color,
    fill,
  )

  private val paint =
    Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
      color = state.color
      style =
        when (state.fill) {
          0 -> Paint.Style.STROKE
          else -> Paint.Style.FILL
        }
      strokeWidth = 6f
    }

  private val pathScaled = Path()
  private val matrix = Matrix()

  override fun onBoundsChange(bounds: Rect) {
    matrix.setScale(bounds.width() / 100f, bounds.height() / 100f)
    matrix.postTranslate(bounds.left.toFloat(), bounds.top.toFloat())
    state.path.transform(matrix, pathScaled)
  }

  override fun draw(canvas: Canvas) {
    canvas.drawPath(pathScaled, paint)
  }

  override fun setAlpha(alpha: Int) {
    paint.alpha = alpha
    invalidateSelf()
  }

  override fun getAlpha() = paint.alpha

  override fun setColorFilter(colorFilter: ColorFilter?) {
    paint.colorFilter = colorFilter
    invalidateSelf()
  }

  override fun getColorFilter(): ColorFilter? = paint.colorFilter

  @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT

  override fun getConstantState(): ConstantState = state

  class CState(val path: Path, val color: Int, val fill: Int) : ConstantState() {
    init {
      path.fillType =
        when (fill) {
          -1 -> Path.FillType.INVERSE_WINDING
          else -> Path.FillType.WINDING
        }
    }

    override fun newDrawable(): Drawable = PathDrawable(this)

    override fun getChangingConfigurations(): Int = 0
  }
}
