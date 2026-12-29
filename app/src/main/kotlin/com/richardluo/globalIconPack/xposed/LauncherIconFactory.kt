package com.richardluo.globalIconPack.xposed

import android.graphics.Canvas
import android.graphics.drawable.AdaptiveIconDrawable
import android.os.Build
import com.richardluo.globalIconPack.reflect.BaseIconFactory
import com.richardluo.globalIconPack.reflect.booleanIconOption
import com.richardluo.globalIconPack.reflect.drawAdaptiveIconMethod
import com.richardluo.globalIconPack.utils.IconHelper
import com.richardluo.globalIconPack.utils.UnClipAdaptiveIconDrawable
import com.richardluo.globalIconPack.utils.hook
import com.richardluo.globalIconPack.utils.hookCompat
import com.richardluo.globalIconPack.utils.proceed
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModuleInterface

context(xposed: XposedInterface)
internal fun hookIconFactory(param: XposedModuleInterface.PackageReadyParam) {
  val lawnchair = isLawnchairPackage(param.packageName)
  // Lawnchair's shader fills black and clips to the launcher mask before compositing the layers.
  BaseIconFactory.getClass(param)?.drawAdaptiveIconMethod()?.hookCompat {
    before {
      val drawable = args[1] as? AdaptiveIconDrawable ?: return@before
      val canvas = args[0] as? Canvas ?: return@before
      val icon = drawable as? UnClipAdaptiveIconDrawable ?: run {
        if (!lawnchair) return@before
        // Calendar and clock can be rewrapped. Require both layers of the same GIP icon.
        val layer = drawable.foreground as? IconHelper.ScaleDrawable ?: return@before
        val original = layer.originalIcon ?: return@before
        if (original.foreground !== layer || original.background !== drawable.background) return@before
        original.bounds = drawable.bounds
        original
      }
      icon.draw(canvas)
      result = null
    }
  }

  if (Build.VERSION.SDK_INT < Build.VERSION_CODES.BAKLAVA) return
  val fullBleed = BaseIconFactory.getIconOptionsClass(param)?.booleanIconOption("drawFullBleed")
    ?: return
  BaseIconFactory.getCreateBadgedIconBitmapMethods(param).hook {
    if (args[0] !is UnClipAdaptiveIconDrawable) return@hook proceed()
    val options = args[1] ?: return@hook proceed()
    // A null Boolean inherits the factory default. Preserve it if the caller reuses the options.
    val previous = fullBleed.get(options)
    try {
      fullBleed.set(options, false)
      proceed()
    } finally {
      fullBleed.set(options, previous)
    }
  }
}
