package com.richardluo.globalIconPack.xposed

import android.content.pm.ApplicationInfo
import com.richardluo.globalIconPack.reflect.ActivityThread
import com.richardluo.globalIconPack.utils.Logger.logD
import com.richardluo.globalIconPack.utils.Logger.logE
import com.richardluo.globalIconPack.utils.ThemeSig
import com.richardluo.globalIconPack.utils.after
import com.richardluo.globalIconPack.utils.allMethods
import com.richardluo.globalIconPack.utils.asType
import com.richardluo.globalIconPack.utils.before
import com.richardluo.globalIconPack.utils.classOf
import com.richardluo.globalIconPack.utils.currentThemeSig
import com.richardluo.globalIconPack.utils.field
import com.richardluo.globalIconPack.utils.hook
import com.richardluo.globalIconPack.utils.method
import com.richardluo.globalIconPack.utils.runSafe
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModuleInterface
import java.lang.reflect.Method
import java.util.Collections
import java.util.WeakHashMap

class ReloadIconOnThemeChange : Hook {

  private class LoadIcon(
    val method: Method,
    val thisObj: Any?,
    val args: Array<out Any?>,
    var themeSig: ThemeSig? = ActivityThread.currentApplication()?.let { currentThemeSig(it) },
  ) {
    operator fun invoke(): Any? = method(thisObj, *args)
  }

  context(xposed: XposedInterface)
  override fun onHookPixelLauncher(param: XposedModuleInterface.PackageReadyParam) {
    val bitmapPackageNameMap = Collections.synchronizedMap(WeakHashMap<Any, LoadIcon>())
    val reloading = ThreadLocal<Boolean>()

    val bitmapInfo = classOf("com.android.launcher3.icons.BitmapInfo", param) ?: return
    val iconF = bitmapInfo.field("icon") ?: return

    runSafe {
      val launcherActivityCachingLogicC =
        classOf("com.android.launcher3.icons.cache.LauncherActivityCachingLogic", param)
          ?: return@runSafe
      launcherActivityCachingLogicC.method("loadIcon")?.hook {
        return@hook after {
          if (reloading.get() == true) return@after
          bitmapPackageNameMap[it ?: return@after] =
            LoadIcon(
              executable.asType() ?: return@after,
              thisObject,
              args.toTypedArray(),
            )
        }
      }
    }

    runSafe {
      val appInfoCachingLogicC =
        classOf("com.android.launcher3.icons.cache.AppInfoCachingLogic", param) ?: return@runSafe
      val loadIconM = appInfoCachingLogicC.method("loadIcon") ?: return@runSafe
      loadIconM.hook {
        return@hook after {
          if (reloading.get() == true) return@after
          bitmapPackageNameMap[it ?: return@after] =
            LoadIcon(
              executable.asType() ?: return@after,
              thisObject,
              args.toTypedArray(),
            )
        }
      }
    }

    // Nothing OS
    runSafe {
      if (param.packageName != "com.nothing.launcher") return@runSafe
      val iconCache = classOf("com.android.launcher3.icons.IconCache", param)

      val iconCacheSuperC = iconCache?.superclass ?: return@runSafe
      iconCacheSuperC.method("getAppIconInfo", null, ApplicationInfo::class.java)?.hook {
        return@hook after {
          if (reloading.get() == true) return@after
          bitmapPackageNameMap[it ?: return@after] =
            LoadIcon(
              executable.asType() ?: return@after,
              thisObject,
              args.toTypedArray(),
            )
        }
      }
    }

    bitmapInfo
      .allMethods("newIcon")
      .maxByOrNull { it.parameterCount }
      ?.hook {
        return@hook before {
          if (reloading.get() == true) return@before
          val loadIcon = bitmapPackageNameMap[thisObject] ?: return@before
          runCatching {
            synchronized(loadIcon) {
              val signature = ActivityThread.currentApplication()?.let { currentThemeSig(it) }
                ?: return@synchronized
              if (loadIcon.themeSig == signature) return@synchronized
              reloading.set(true)
              val replacement = try {
                loadIcon()?.takeIf(bitmapInfo::isInstance) ?: return@synchronized
              } finally {
                reloading.remove()
              }
              val icon = iconF.get(replacement) ?: return@synchronized
              iconF.set(thisObject, icon)
              loadIcon.themeSig = signature
              logD("changed com.android.launcher3.icons.BitmapInfo.newIcon")
            }
          }.onFailure { logE(it) }
        }
      }
  }
}
