package com.richardluo.globalIconPack.xposed

import android.os.Binder
import com.richardluo.globalIconPack.BuildConfig
import com.richardluo.globalIconPack.utils.allMethods
import com.richardluo.globalIconPack.utils.classOf
import com.richardluo.globalIconPack.utils.hook
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModuleInterface

object BypassShortcutPermission {
  context(xposed: XposedInterface)
  fun onHookSystem(param: XposedModuleInterface.SystemServerStartingParam) {
    val int = Int::class.javaPrimitiveType
    val string = String::class.java
    classOf($$"com.android.server.pm.LauncherAppsService$LauncherAppsImpl", param.classLoader)
      ?.allMethods("ensureShortcutPermission")
      ?.filter {
        val types = it.parameterTypes.toList()
        it.returnType == Void.TYPE && (types == listOf(string) || types == listOf(int, int, string))
      }?.hook {
        val uid = Binder.getCallingUid()
        if (BuildConfig.APPLICATION_ID == args.last() &&
          BypassCrossUserPermission.isGipCaller(uid) && (args.size == 1 || args[0] == uid)
        ) null else proceed()
      }
    classOf("com.android.server.pm.ShortcutService", param.classLoader)
      ?.allMethods("canSeeAnyPinnedShortcut")
      ?.filter {
        it.returnType == Boolean::class.javaPrimitiveType &&
          it.parameterTypes.toList() == listOf(string, int, int, int)
      }?.hook {
        val uid = Binder.getCallingUid()
        if (BuildConfig.APPLICATION_ID == args[0] && args[3] == uid &&
          BypassCrossUserPermission.isGipCaller(uid)
        ) true else proceed()
      }
  }
}
