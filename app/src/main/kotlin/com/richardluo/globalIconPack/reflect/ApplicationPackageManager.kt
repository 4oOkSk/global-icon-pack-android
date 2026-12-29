package com.richardluo.globalIconPack.reflect

import android.graphics.drawable.Drawable
import com.richardluo.globalIconPack.utils.allMethods
import com.richardluo.globalIconPack.utils.classOf

object ApplicationPackageManager {
  val clazz by lazy { classOf("android.app.ApplicationPackageManager") }

  val getDrawableInternalMethods by lazy {
    clazz?.allMethods("getDrawableInternal")?.filter {
      // API 37 builds route getDrawable(packageName, resId, appInfo) through this path.
      Drawable::class.java.isAssignableFrom(it.returnType) && it.parameterCount >= 2 &&
        it.parameterTypes[0] == String::class.java && it.parameterTypes[1] == Int::class.javaPrimitiveType
    }.orEmpty()
  }
}
