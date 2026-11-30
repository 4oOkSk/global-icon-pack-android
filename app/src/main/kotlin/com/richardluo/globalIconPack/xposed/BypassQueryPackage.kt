package com.richardluo.globalIconPack.xposed

import android.content.SharedPreferences
import com.richardluo.globalIconPack.Pref
import com.richardluo.globalIconPack.get
import com.richardluo.globalIconPack.utils.Logger.logE
import com.richardluo.globalIconPack.utils.WorldPreference
import com.richardluo.globalIconPack.utils.allMethods
import com.richardluo.globalIconPack.utils.classOf
import com.richardluo.globalIconPack.utils.hookCompat
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModuleInterface

object BypassQueryPackage {
  @Volatile private var iconPack: String? = null
  private val packageNamePattern = Regex("[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)*")
  private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { preferences, key ->
    if (key == null || key == Pref.ICON_PACK.key) updateIconPack(preferences)
  }

  private fun updateIconPack(preferences: SharedPreferences) {
    iconPack = runCatching { preferences.get(Pref.ICON_PACK).takeIf(packageNamePattern::matches) }
      .onFailure { logE(it) }.getOrNull()
  }

  context(xposed: XposedInterface)
  fun onHookSystem(param: XposedModuleInterface.SystemServerStartingParam) {
    val getPackageNameM =
      classOf("com.android.server.pm.pkg.PackageState", param.classLoader)
        ?.getMethod("getPackageName") ?: return
    val methods = classOf("com.android.server.pm.AppsFilterBase", param.classLoader)
      ?.allMethods("shouldFilterApplication")
      ?.filter {
        it.returnType == Boolean::class.javaPrimitiveType && it.parameterCount == 5 &&
          getPackageNameM.declaringClass.isAssignableFrom(it.parameterTypes[3])
      } ?: return
    if (methods.isEmpty()) return
    val pref = WorldPreference.get()
    pref.registerOnSharedPreferenceChangeListener(prefListener)
    updateIconPack(pref)

    methods.hookCompat {
      after {
        if (result != true) return@after
        val currentPack = iconPack ?: return@after
        val target = args[3] ?: return@after
        runCatching {
          if (getPackageNameM.invoke(target) == currentPack) result = false
        }.onFailure { logE(it) }
      }
    }
  }
}
