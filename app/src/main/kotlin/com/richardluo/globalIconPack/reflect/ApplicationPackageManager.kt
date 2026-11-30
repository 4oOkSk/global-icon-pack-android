package com.richardluo.globalIconPack.reflect

import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import com.richardluo.globalIconPack.utils.allMethods
import com.richardluo.globalIconPack.utils.call
import com.richardluo.globalIconPack.utils.classOf
import com.richardluo.globalIconPack.utils.method

object ApplicationPackageManager {
  val clazz by lazy { classOf("android.app.ApplicationPackageManager") }

  val getDrawableInternalMethods by lazy {
    clazz?.allMethods("getDrawableInternal")?.filter {
      // API 37 builds route getDrawable(packageName, resId, appInfo) through this path.
      Drawable::class.java.isAssignableFrom(it.returnType) && it.parameterCount >= 2 &&
        it.parameterTypes[0] == String::class.java && it.parameterTypes[1] == Int::class.javaPrimitiveType
    }.orEmpty()
  }

  private val getInstalledApplicationsAsUserM by lazy {
    PackageManager::class
      .java
      .method(
        "getInstalledApplicationsAsUser",
        Int::class.javaPrimitiveType,
        Int::class.javaPrimitiveType,
      )
  }

  fun getInstalledApplicationsAsUser(
    thisObj: PackageManager,
    flags: Int,
    userId: Int,
  ): List<ApplicationInfo>? = getInstalledApplicationsAsUserM?.call(thisObj, flags, userId)

  private val getPackageInfoAsUserM by lazy {
    PackageManager::class
      .java
      .method(
        "getPackageInfoAsUser",
        String::class.java,
        Int::class.javaPrimitiveType,
        Int::class.javaPrimitiveType,
      )
  }

  fun getPackageInfoAsUser(thisObj: PackageManager, packageName: String, flags: Int, userId: Int) =
    getPackageInfoAsUserM?.call<PackageInfo>(thisObj, packageName, flags, userId)
}
