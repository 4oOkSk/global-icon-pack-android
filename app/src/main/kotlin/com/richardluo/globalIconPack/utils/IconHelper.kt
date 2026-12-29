package com.richardluo.globalIconPack.utils

import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.DrawableWrapper
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.toBitmap
import androidx.core.graphics.drawable.toDrawable
import kotlin.math.ceil

object IconHelper {
  private val maskMode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
  private val uponMode = PorterDuffXfermode(PorterDuff.Mode.SRC_OVER)
  private val backMode = PorterDuffXfermode(PorterDuff.Mode.DST_OVER)

  val ADAPTIVE_ICON_VIEWPORT_SCALE = 1 / (1 + 2 * AdaptiveIconDrawable.getExtraInsetFraction())

  private class CustomAdaptiveIconDrawable(
    background: Drawable?,
    foreground: Drawable?,
    private val back: Drawable?,
    private val upon: Drawable?,
    private val mask: Drawable?,
    state: CState? = createCSS(background, foreground, back, upon, mask)?.let { CState(it) },
  ) : UnClipAdaptiveIconDrawable(background, foreground, state) {
    private val paint =
      Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val renderPaint = Paint(paint)
    private val cache = BitmapCache()

    override fun invalidateDrawable(who: Drawable) {
      cache.invalidate()
      super.invalidateDrawable(who)
    }

    override fun getAlpha() = paint.alpha
    override fun getColorFilter(): ColorFilter? = paint.colorFilter

    override fun draw(canvas: Canvas) {
      cache
        .getBitmap(bounds) {
          drawIcon(renderPaint, bounds, back, upon, mask) {
            // Use system mask if mask is not presented
            if (mask != null) super.draw(this) else super.drawClip(this)
          }
        }
        ?.let { canvas.drawBitmap(it, null, bounds, paint) }
    }

    override fun setAlpha(alpha: Int) {
      paint.alpha = alpha
      invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
      paint.colorFilter = colorFilter
      invalidateSelf()
    }

    private class CState(css: Array<ConstantState?>) : UnClipAdaptiveIconDrawable.CState(css) {

      override fun newDrawable() =
        css.newDrawables().let {
          CustomAdaptiveIconDrawable(it[0], it[1], it[2], it[3], it[4], this)
        }
    }
  }

  private class CustomBitmapDrawable(
    res: Resources,
    drawable: Drawable,
    back: Drawable?,
    upon: Drawable?,
    mask: Drawable?,
  ) :
    BitmapDrawable(
      res,
      run {
        val width = safeIconBitmapSize(drawable.intrinsicWidth.takeIf { it > 0 } ?: 300)
        val height = safeIconBitmapSize(drawable.intrinsicHeight.takeIf { it > 0 } ?: 300)
        val bounds = Rect(0, 0, width, height)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG or Paint.FILTER_BITMAP_FLAG)
        createBitmap(width, height).also {
          Canvas(it).drawIcon(paint, bounds, back, upon, mask) {
            drawBitmap(drawable.toBitmap(width, height), null, bounds, paint)
          }
        }
      },
    )

  private class CustomDrawable(
    drawable: Drawable,
    private val back: Drawable?,
    private val upon: Drawable?,
    private val mask: Drawable?,
    private val state: CState? = createCSS(drawable, back, upon, mask)?.let { CState(it) },
  ) : DrawableWrapper(drawable) {
    private val paint =
      Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val renderPaint = Paint(paint)
    private val cache = BitmapCache()

    override fun invalidateDrawable(who: Drawable) {
      cache.invalidate()
      super.invalidateDrawable(who)
    }

    override fun getAlpha() = paint.alpha
    override fun getColorFilter(): ColorFilter? = paint.colorFilter

    override fun draw(canvas: Canvas) {
      cache
        .getBitmap(bounds) { drawIcon(renderPaint, bounds, back, upon, mask) { super.draw(this) } }
        ?.let { canvas.drawBitmap(it, null, bounds, paint) }
    }

    override fun setAlpha(alpha: Int) {
      paint.alpha = alpha
      invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
      paint.colorFilter = colorFilter
      invalidateSelf()
    }

    override fun getConstantState(): ConstantState? = state

    private class CState(private val css: Array<ConstantState?>) : ConstantState() {

      override fun newDrawable() =
        css.newDrawables().let { CustomDrawable(it[0]!!, it[1], it[2], it[3], this) }

      override fun getChangingConfigurations(): Int = css.getChangingConfigurations()
    }
  }

  fun processIcon(
    baseIcon: Drawable,
    res: Resources,
    back: Drawable?,
    upon: Drawable?,
    mask: Drawable?,
    iconScale: Float,
    scaleOnlyForeground: Boolean,
    backAsAdaptiveBack: Boolean,
    nonAdaptiveScale: Float,
    convertToAdaptive: Boolean,
  ): Drawable =
    if (baseIcon is AdaptiveIconDrawable)
      if (scaleOnlyForeground)
        CustomAdaptiveIconDrawable(
          baseIcon.background,
          baseIcon.foreground?.let { scale(it, iconScale) },
          back,
          upon,
          mask,
        )
      else
        makeAdaptiveBack(backAsAdaptiveBack, back) {
          CustomDrawable(scale(baseIcon, iconScale), it, upon, mask)
        }
    else {
      val iconScale = safeIconScale(iconScale) * safeIconScale(nonAdaptiveScale)
      fun makeIcon(back: Drawable?) =
        scale(baseIcon, iconScale).let {
          if (baseIcon is BitmapDrawable) {
            baseIcon.setTargetDensity(res.displayMetrics)
            CustomBitmapDrawable(res, it, back, upon, mask)
          } else CustomDrawable(it, back, upon, mask)
        }
      if (mask != null || convertToAdaptive) makeAdaptiveBack(backAsAdaptiveBack, back, ::makeIcon)
      else makeIcon(back)
    }

  private fun makeAdaptiveBack(
    backAsAdaptiveBack: Boolean,
    back: Drawable?,
    makeBaseIcon: (Drawable?) -> Drawable,
  ) =
    if (backAsAdaptiveBack && back != null)
      UnClipAdaptiveIconDrawable(scale(back), scale(makeBaseIcon(null)))
    else UnClipAdaptiveIconDrawable(Color.TRANSPARENT.toDrawable(), scale(makeBaseIcon(back)))

  fun makeAdaptive(
    drawable: Drawable,
    background: Drawable? = null,
    iconScale: Float = 1f,
  ) =
    drawable as? AdaptiveIconDrawable
      ?: UnClipAdaptiveIconDrawable(
        background ?: Color.TRANSPARENT.toDrawable(),
        scale(drawable, ADAPTIVE_ICON_VIEWPORT_SCALE * safeIconScale(iconScale)),
      )

  fun Canvas.drawIcon(
    paint: Paint,
    bounds: Rect,
    back: Drawable?,
    upon: Drawable?,
    mask: Drawable?,
    drawBaseIcon: Canvas.() -> Unit,
  ) {
    if (bounds.isEmpty) return
    val width = safeIconBitmapSize(bounds.width())
    val height = safeIconBitmapSize(bounds.height())
    val saved = save()
    val previousMode = paint.xfermode
    try {
      clipRect(bounds)
      drawBaseIcon()

      mask?.let {
        paint.xfermode = maskMode
        drawBitmap(it.toBitmap(width, height, Bitmap.Config.ALPHA_8), null, bounds, paint)
      }

      upon?.let {
        paint.xfermode = uponMode
        drawBitmap(it.toBitmap(width, height), null, bounds, paint)
      }

      back?.let {
        paint.xfermode = backMode
        drawBitmap(it.toBitmap(width, height), null, bounds, paint)
      }
    } finally {
      paint.xfermode = previousMode
      restoreToCount(saved)
    }
  }

  class ScaleDrawable(drawable: Drawable, private val state: CState) : DrawableWrapper(drawable) {
    // Lawnchair can reuse both layers in a new drawable to attach a monochrome icon.
    internal var originalIcon: UnClipAdaptiveIconDrawable? = null

    constructor(
      drawable: Drawable,
      scale: Float,
    ) : this(drawable, CState(drawable.constantState, scale))

    override fun onBoundsChange(bounds: Rect) {
      val insetFrac = (1 - state.scale) / 2
      super.onBoundsChange(
        Rect(bounds).apply {
          val insetX = ceil(width() * insetFrac).toInt()
          val insetY = ceil(height() * insetFrac).toInt()
          left += insetX
          top += insetY
          right -= insetX
          bottom -= insetY
        }
      )
    }

    override fun getIntrinsicWidth() =
      when (val w = super.intrinsicWidth) {
        in 1..Int.MAX_VALUE -> safeIconBitmapSize((w / state.scale).toInt())
        else -> w
      }

    override fun getIntrinsicHeight() =
      when (val h = super.intrinsicHeight) {
        in 1..Int.MAX_VALUE -> safeIconBitmapSize((h / state.scale).toInt())
        else -> h
      }

    override fun getConstantState(): ConstantState? = state.takeIf { it.canConstantState() }

    class CState(private val cs: ConstantState?, scale: Float) : ConstantState() {
      val scale = safeIconScale(scale)

      override fun newDrawable(): Drawable = ScaleDrawable(cs!!.newDrawable(), this)

      override fun getChangingConfigurations(): Int = cs!!.changingConfigurations

      fun canConstantState() = cs != null
    }
  }

  fun scale(drawable: Drawable, scale: Float = ADAPTIVE_ICON_VIEWPORT_SCALE) =
    safeIconScale(scale).let { if (it == 1f) drawable else ScaleDrawable(drawable, it) }
}
