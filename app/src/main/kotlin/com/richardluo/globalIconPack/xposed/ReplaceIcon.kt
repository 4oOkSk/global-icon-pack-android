package com.richardluo.globalIconPack.xposed

import android.app.ActivityManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import androidx.core.graphics.drawable.toDrawable
import com.richardluo.globalIconPack.iconPack.getSC
import com.richardluo.globalIconPack.utils.IconHelper
import com.richardluo.globalIconPack.utils.allMethods
import com.richardluo.globalIconPack.utils.asType
import com.richardluo.globalIconPack.utils.classOf
import com.richardluo.globalIconPack.utils.hook
import com.richardluo.globalIconPack.utils.hookCompat
import com.richardluo.globalIconPack.utils.method
import com.richardluo.globalIconPack.utils.runSafe
import com.richardluo.globalIconPack.xposed.ReplaceIcon.Companion.ANDROID_DEFAULT
import com.richardluo.globalIconPack.xposed.ReplaceIcon.Companion.IN_SC
import com.richardluo.globalIconPack.xposed.ReplaceIcon.Companion.NOT_IN_SC
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModuleInterface
import java.util.Collections
import java.util.WeakHashMap

// Resource id always starts with 0x7f, use it to indicate that this is an icon
// Assume the icon res id is only used in getDrawable()
class ReplaceIcon(
  private val shortcut: Boolean,
  private val forceActivityIconForTask: Boolean,
  private val taskIconScale: Float,
  private val forceMonochrome: Boolean,
) : Hook {
  companion object {
    const val IN_SC = 0x6f000000
    const val NOT_IN_SC = 0x6e000000
    const val ANDROID_DEFAULT = 0x7f000000
    const val SC_DEFAULT = 0x00000000
  }

  context(xposed: XposedInterface)
  override fun onHookPixelLauncher(param: XposedModuleInterface.PackageReadyParam) {
    runSafe {
      // Replace icon in task description
      val taskIconCache = classOf("com.android.quickstep.TaskIconCache", param) ?: return@runSafe
      val getIconM =
        taskIconCache.method(
          "getIcon",
          ActivityManager.TaskDescription::class.java,
          Int::class.javaPrimitiveType,
        ) ?: return@runSafe

      if (forceActivityIconForTask) getIconM.hook { null }
      else {
        val tdBitmapSet = Collections.synchronizedSet(Collections.newSetFromMap<Bitmap>(WeakHashMap()))
        getIconM.hookCompat {
          after {
            tdBitmapSet.add(result.asType() ?: return@after)
          }
        }
        taskIconCache.allMethods("getBitmapInfo").filter {
          it.returnType.name == "com.android.launcher3.icons.BitmapInfo" &&
            it.parameterTypes.toList() == listOf(
              Drawable::class.java, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType,
              Boolean::class.javaPrimitiveType,
            )
        }.hookCompat {
          before {
            val drawable = args[0].asType<BitmapDrawable>() ?: return@before
            if (tdBitmapSet.contains(drawable.bitmap)) {
              val background =
                args[2].asType<Int>()?.let { Color.valueOf(it).toDrawable() }
                  ?: Color.TRANSPARENT.toDrawable()
              getSC()?.run {
                setArg(0, genIconFrom(IconHelper.makeAdaptive(drawable, background, taskIconScale)))
              }
            }
          }
        }
      }
    }

    hookIconFactory(param)
  }

  context(xposed: XposedInterface)
  override fun onHookSystemUI(param: XposedModuleInterface.PackageReadyParam) = hookIconFactory(param)

  context(xposed: XposedInterface)
  override fun onHookSettings(param: XposedModuleInterface.PackageReadyParam) = hookIconFactory(param)

  context(xposed: XposedInterface)
  override fun onHookApp(param: XposedModuleInterface.PackageReadyParam) {
    hookDrawables(shortcut, forceMonochrome)
    ParcelIconHooks.install()
  }
}
