package com.richardluo.globalIconPack.xposed

import android.graphics.Canvas
import android.graphics.Path
import android.graphics.drawable.Drawable
import android.os.Build
import android.view.View
import com.richardluo.globalIconPack.reflect.BaseIconFactory
import com.richardluo.globalIconPack.reflect.booleanIconOption
import com.richardluo.globalIconPack.utils.allConstructors
import com.richardluo.globalIconPack.utils.allMethods
import com.richardluo.globalIconPack.utils.asType
import com.richardluo.globalIconPack.utils.classOf
import com.richardluo.globalIconPack.utils.deoptimize
import com.richardluo.globalIconPack.utils.hook
import com.richardluo.globalIconPack.utils.hookCompat
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModuleInterface

class NoShadow : Hook {

  context(xposed: XposedInterface)
  override fun onHookPixelLauncher(param: XposedModuleInterface.PackageReadyParam) =
    removeIconShadow(param)

  context(xposed: XposedInterface)
  override fun onHookSystemUI(param: XposedModuleInterface.PackageReadyParam) {
    // Remove bubble shadow
    classOf("com.android.wm.shell.bubbles.BadgedImageView", param)
      ?.allConstructors()
      ?.deoptimize()
      ?.hookCompat { after { thisObject.asType<View>()?.outlineProvider = null } }
    removeIconShadow(param)
  }

  context(xposed: XposedInterface)
  override fun onHookSettings(param: XposedModuleInterface.PackageReadyParam) =
    removeIconShadow(param)

  context(xposed: XposedInterface)
  private fun removeIconShadow(param: XposedModuleInterface.PackageReadyParam) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
      val shadows = BaseIconFactory.getIconOptionsClass(param)?.booleanIconOption("addShadows")
      if (shadows != null) {
        val handles = BaseIconFactory.getCreateBadgedIconBitmapMethods(param)
          .hookCompat { before { args[1]?.let { shadows.set(it, false) } } }
        if (!handles.isNullOrEmpty()) return
      }
    }

    // Both shadow paths can coexist. The global icon-shape flag also controls folders and taskbar.
    classOf("com.android.launcher3.icons.ShadowGenerator", param)
      ?.allMethods("addPathShadow")
      ?.filter {
        it.returnType == Void.TYPE &&
          it.parameterTypes.toList() == listOf(Path::class.java, Canvas::class.java)
      }
      ?.hook { null }
    classOf("android.util.LauncherIcons", param)
      ?.allMethods("wrapIconDrawableWithShadow")
      ?.filter {
        it.returnType == Drawable::class.java &&
          it.parameterTypes.toList() == listOf(Drawable::class.java)
      }
      ?.hook { args[0] }
  }
}
