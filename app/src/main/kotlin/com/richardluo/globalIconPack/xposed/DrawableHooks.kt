package com.richardluo.globalIconPack.xposed

import android.content.pm.LauncherApps
import android.content.pm.ShortcutInfo
import android.content.res.Resources
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import com.richardluo.globalIconPack.iconPack.getSC
import com.richardluo.globalIconPack.iconPack.source.LookupStatus
import com.richardluo.globalIconPack.iconPack.source.getComponentName
import com.richardluo.globalIconPack.reflect.ActivityThread
import com.richardluo.globalIconPack.reflect.ApplicationPackageManager
import com.richardluo.globalIconPack.reflect.Resources.getDrawableForDensityM
import com.richardluo.globalIconPack.utils.HookBuilder
import com.richardluo.globalIconPack.utils.MonochromeDrawable
import com.richardluo.globalIconPack.utils.exactMethods
import com.richardluo.globalIconPack.utils.highByte
import com.richardluo.globalIconPack.utils.hook
import com.richardluo.globalIconPack.utils.hookCompat
import com.richardluo.globalIconPack.utils.isHighByte
import com.richardluo.globalIconPack.utils.method
import com.richardluo.globalIconPack.utils.proceed
import com.richardluo.globalIconPack.utils.withHighByte
import com.richardluo.globalIconPack.xposed.ReplaceIcon.Companion.ANDROID_DEFAULT
import com.richardluo.globalIconPack.xposed.ReplaceIcon.Companion.IN_SC
import com.richardluo.globalIconPack.xposed.ReplaceIcon.Companion.NOT_IN_SC
import com.richardluo.globalIconPack.xposed.ReplaceIcon.Companion.SC_DEFAULT
import io.github.libxposed.api.XposedInterface

private val replacingIcon = ThreadLocal.withInitial { false }

context(xposed: XposedInterface)
internal fun hookDrawables(shortcut: Boolean, forceMonochrome: Boolean) {
  // Find the drawable corresponding to the replaced icon.
  // The indexes point at the icon resource id and the density in the hooked method arguments,
  // densityIndex is null when the method takes no density.
  fun HookBuilder.replaceMarkedIconHook(resIdIndex: Int, densityIndex: Int?) {
    before {
      // Both hooked methods can sit in the same call chain, so proceeding from the outer one
      // runs the inner one. Let only the outermost generate an icon, otherwise the fallback
      // back, upon and mask would be applied twice.
      val resId = args[resIdIndex] as? Int ?: return@before
      if (resId != android.R.drawable.sym_def_app_icon && !resId.isHighByte(IN_SC) &&
        !resId.isHighByte(NOT_IN_SC)) return@before
      if (replacingIcon.get() == true) return@before
      replacingIcon.set(true)
      try {
        if (resId == android.R.drawable.sym_def_app_icon) {
          result = proceed<Drawable?>()?.let { getSC()?.genIconFrom(it) ?: it }
          return@before
        }
        result =
          when (resId.highByte()) {
            IN_SC -> {
              val density = densityIndex?.let { args[it] as? Int } ?: 0
              getSC()?.getIcon(resId.withHighByte(SC_DEFAULT), density)
            }
            NOT_IN_SC -> {
              setArg(resIdIndex, resId.withHighByte(ANDROID_DEFAULT))
              var drawable = proceedWithArgs<Drawable?>()

              if (
                forceMonochrome &&
                  Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                  drawable is AdaptiveIconDrawable
              )
                drawable.monochrome?.let { mono ->
                  val resources =
                    (thisObject as? Resources) ?: ActivityThread.currentApplication()?.resources
                  if (resources != null) drawable = MonochromeDrawable(resources, mono)
                }

              drawable?.let { getSC()?.genIconFrom(it) ?: it }
            }
            else -> return@before
          }
      } finally {
        replacingIcon.set(false)
      }
    }
  }

  getDrawableForDensityM?.hookCompat { replaceMarkedIconHook(0, 1) }

  // Since API 37 ApplicationPackageManager resolves item icons through getDrawableInternal()
  // instead of Resources.getDrawableForDensity(), so the marked res id never reaches the hook
  // above and every icon outside the launcher falls back to sym_def_app_icon.
  ApplicationPackageManager.getDrawableInternalMethods.hookCompat {
    replaceMarkedIconHook(1, null)
  }

  // ArchivedAppIcon
  ApplicationPackageManager.clazz?.exactMethods(
    "getArchivedAppIcon", Drawable::class.java, String::class.java,
  )?.hookCompat {
    before {
      val packageName = args[0] as? String ?: return@before
      val sc = getSC() ?: return@before
      val lookup = sc.lookupId(getComponentName(packageName))
      if (lookup.status == LookupStatus.DEFERRED) return@before
      result = lookup.id?.let { sc.getIcon(it, 0) }
        ?: proceed<Drawable?>()?.let { sc.genIconFrom(it) }
    }
  }

  // Generate shortcut icon
  if (shortcut)
    LauncherApps::class.java.exactMethods(
      "getShortcutIconDrawable", Drawable::class.java, ShortcutInfo::class.java, Int::class.javaPrimitiveType,
    ).hookCompat {
      before {
        val shortcut = args[0] as? ShortcutInfo ?: return@before
        val density = args[1] as? Int ?: return@before
        val sc = getSC() ?: return@before
        val lookup = sc.lookupId(getComponentName(shortcut))
        if (lookup.status == LookupStatus.DEFERRED) return@before
        result = lookup.id?.let { sc.getIcon(it, density) }
          ?: proceed<Drawable?>()?.let { sc.genIconFrom(it) }
      }
    }
}
