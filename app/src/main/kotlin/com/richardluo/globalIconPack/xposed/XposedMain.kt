package com.richardluo.globalIconPack.xposed

import com.richardluo.globalIconPack.BuildConfig
import com.richardluo.globalIconPack.Pref
import com.richardluo.globalIconPack.get
import com.richardluo.globalIconPack.utils.Logger
import com.richardluo.globalIconPack.utils.WorldPreference
import com.richardluo.globalIconPack.utils.runSafe
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface

internal fun isLawnchairPackage(packageName: String) =
  when (packageName) {
    "app.lawnchair", "app.lawnchair.play", "app.lawnchair.debug" -> true
    else -> false
  }

internal fun isLauncherPackage(packageName: String, configuredLauncher: String): Boolean =
  when (packageName) {
    "android", "com.android.systemui", "com.android.settings" -> false
    "com.android.launcher3", Pref.PIXEL_LAUNCHER_PACKAGE.def -> true
    else ->
      isLawnchairPackage(packageName) || (packageName.isNotBlank() && packageName == configuredLauncher)
  }

class XposedMain : XposedModule() {
  init {
    Logger.init(this)
  }

  override fun onSystemServerStarting(param: XposedModuleInterface.SystemServerStartingParam) {
    runCatching { BypassShortcutPermission.onHookSystem(param) }.onFailure { Logger.logE(it) }
    runCatching { BypassQueryPackage.onHookSystem(param) }.onFailure { Logger.logE(it) }
    runCatching { BypassCrossUserPermission.onHookSystem(param) }.onFailure { Logger.logE(it) }
  }

  override fun onPackageReady(param: XposedModuleInterface.PackageReadyParam) {
    runCatching { hookPackage(param) }.onFailure { Logger.logE(it) }
  }

  private fun hookPackage(param: XposedModuleInterface.PackageReadyParam) {
    if (!param.isFirstPackage) return
    // Resource-id markers must stay in client processes, never in system_server's parcelables.
    if (param.packageName == BuildConfig.APPLICATION_ID || param.packageName == "android") return

    val pref = runCatching { WorldPreference.get() }.getOrElse { Logger.logE(it); return }
    val launcher = isLauncherPackage(param.packageName, pref.get(Pref.PIXEL_LAUNCHER_PACKAGE))
    val systemUI = param.packageName == "com.android.systemui"
    val settings = param.packageName == "com.android.settings"
    val replace = ReplaceIcon(
      pref.get(Pref.SHORTCUT),
      pref.get(Pref.FORCE_ACTIVITY_ICON_FOR_TASK),
      pref.get(Pref.NON_ADAPTIVE_SCALE),
      pref.get(Pref.FORCE_MONOCHROME),
    )
    runSafe { replace.onHookApp(param) }
    if (!launcher && !systemUI && !settings) return
    fun install(hook: Hook) = runSafe {
      when {
        launcher -> hook.onHookPixelLauncher(param)
        systemUI -> hook.onHookSystemUI(param)
        settings -> hook.onHookSettings(param)
      }
    }
    install(replace)
    if (systemUI || settings) install(NoForceShape())
    if (pref.get(Pref.NO_SHADOW)) install(NoShadow())
    if (launcher) {
      if (pref.get(Pref.FORCE_LOAD_CLOCK_AND_CALENDAR))
        install(CalendarAndClockHook(pref.get(Pref.CLOCK_USE_FALLBACK_MASK)))
      if (pref.get(Pref.RELOAD_ICON_ON_THEME_CHANGE)) install(ReloadIconOnThemeChange())
    }
    if (systemUI && pref.get(Pref.NOTIFICATION_ICONS)) install(NotificationIcons())
  }
}
