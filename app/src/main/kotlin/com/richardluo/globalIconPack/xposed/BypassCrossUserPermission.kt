package com.richardluo.globalIconPack.xposed

import android.content.pm.PackageInfo
import android.os.Binder
import com.richardluo.globalIconPack.BuildConfig
import com.richardluo.globalIconPack.utils.HookBuilder
import com.richardluo.globalIconPack.utils.allConstructors
import com.richardluo.globalIconPack.utils.allMethods
import com.richardluo.globalIconPack.utils.call
import com.richardluo.globalIconPack.utils.classOf
import com.richardluo.globalIconPack.utils.field
import com.richardluo.globalIconPack.utils.hookCompat
import com.richardluo.globalIconPack.utils.method
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModuleInterface

object BypassCrossUserPermission {
  @Volatile
  var gipUid = -1
    private set

  private val packageQueryDepth = ThreadLocal<Int>()
  private const val MATCH_ANY_USER = 0x00400000L
  private val int = Int::class.javaPrimitiveType
  private val long = Long::class.javaPrimitiveType
  private val boolean = Boolean::class.javaPrimitiveType

  internal fun isGipCaller(uid: Int): Boolean =
    uid > 0 && uid == gipUid && uid == Binder.getCallingUid()

  context(xposed: XposedInterface)
  fun onHookSystem(param: XposedModuleInterface.SystemServerStartingParam) {
    val computerEngineC =
      classOf("com.android.server.pm.ComputerEngine", param.classLoader) ?: return

    val packages = computerEngineC.field("mPackages")
    val watchedGet = packages?.type?.takeUnless { Map::class.java.isAssignableFrom(it) }
      ?.method("get", Any::class.java)
    computerEngineC.allConstructors().hookCompat {
      after {
        gipUid = runCatching {
          val snapshot = packages?.get(thisObject) ?: return@runCatching null
          val pkg = when (snapshot) {
            is Map<*, *> -> snapshot[BuildConfig.APPLICATION_ID]
            else -> watchedGet?.invoke(snapshot, BuildConfig.APPLICATION_ID)
          } ?: return@runCatching null
          pkg.javaClass.getMethod("getUid").apply { isAccessible = true }
            .call<Int>(pkg)?.takeIf { it > 0 }
        }.getOrNull() ?: -1
      }
    }

    // API 37 inserted a leading int, so callingUid moved from the first to the second parameter.
    // Both releases end the leading run of ints with userId and put callingUid right before it,
    // so derive the index from the signature instead of assuming a position.
    val permissionMethods = computerEngineC.allMethods("enforceCrossUserPermission").mapNotNull { method ->
      val types = method.parameterTypes.toList()
      val intCount = types.takeWhile { it == int }.size
      val suffix = types.drop(intCount)
      if (method.returnType != Void.TYPE || intCount !in 2..3 ||
        (suffix != listOf(boolean, boolean, String::class.java) &&
          suffix != listOf(boolean, boolean, boolean, String::class.java))) return@mapNotNull null
      method to intCount
    }
    if (permissionMethods.isEmpty()) return
    val permissionHooks = permissionMethods.map { (method, intCount) ->
      val uidIndex = intCount - 2
      method.hookCompat {
        before {
          if ((packageQueryDepth.get() ?: 0) == 0) return@before
          val callingUid = args[uidIndex] as? Int ?: return@before
          val userId = args[uidIndex + 1] as? Int ?: return@before
          if (userId < 0 || args[intCount] != false || args[intCount + 1] != false) return@before
          if (isGipCaller(callingUid)) result = null
        }
      }
    }
    if (permissionHooks.any { it == null }) return

    // Apps enumerates with MATCH_UNINSTALLED_PACKAGES. The as-user PM wrappers also
    // reach these same read-only entry points when loading another user's package details.
    computerEngineC.allMethods("getInstalledApplications").filter {
      List::class.java.isAssignableFrom(it.returnType) &&
        (it.parameterTypes.toList() == listOf(long, int, int) ||
          it.parameterTypes.toList() == listOf(long, int, int, boolean))
    }.hookCompat { scopePackageQuery(flagsIndex = 0, uidIndex = 2) }

    computerEngineC.allMethods("getPackageInfoInternal").filter {
      it.returnType == PackageInfo::class.java &&
        it.parameterTypes.toList() == listOf(String::class.java, long, long, int, int)
    }.hookCompat { scopePackageQuery(flagsIndex = 2, uidIndex = 3) }
  }

  private fun HookBuilder.scopePackageQuery(flagsIndex: Int, uidIndex: Int) {
    before {
      val callingUid = args[uidIndex] as? Int ?: return@before
      if (!isGipCaller(callingUid)) return@before
      val flags = args[flagsIndex] as? Long ?: return@before
      val depth = packageQueryDepth.get() ?: 0
      packageQueryDepth.set(depth + 1)
      try {
        args[flagsIndex] = flags or MATCH_ANY_USER
        result = proceedWithArgs<Any?>()
      } finally {
        if (depth == 0) packageQueryDepth.remove() else packageQueryDepth.set(depth)
      }
    }
  }
}
