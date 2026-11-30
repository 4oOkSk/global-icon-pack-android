package com.richardluo.globalIconPack.reflect

import android.graphics.drawable.Drawable
import com.richardluo.globalIconPack.utils.allMethods
import com.richardluo.globalIconPack.utils.call
import com.richardluo.globalIconPack.utils.classOf
import com.richardluo.globalIconPack.utils.method
import io.github.libxposed.api.XposedModuleInterface
import java.lang.reflect.Method

object BaseIconFactory {
  private var clazz: Class<*>? = null
  private var iconOptionsClazz: Class<*>? = null

  private var getNormalizer: Method? = null

  fun getClass(param: XposedModuleInterface.PackageReadyParam) =
    clazz ?: classOf("com.android.launcher3.icons.BaseIconFactory", param).also { clazz = it }

  fun getIconOptionsClass(param: XposedModuleInterface.PackageReadyParam) =
    iconOptionsClazz
      ?: classOf($$"com.android.launcher3.icons.BaseIconFactory$IconOptions", param).also {
        iconOptionsClazz = it
      }

  fun getCreateBadgedIconBitmapMethods(param: XposedModuleInterface.PackageReadyParam): List<Method> {
    val options = getIconOptionsClass(param) ?: return emptyList()
    return getClass(param)?.allMethods("createBadgedIconBitmap")?.filter {
      it.parameterTypes.toList() == listOf(Drawable::class.java, options) &&
        it.returnType.name == "com.android.launcher3.icons.BitmapInfo"
    }.orEmpty()
  }

  fun getNormalizer(param: XposedModuleInterface.PackageReadyParam, factory: Any?): Any? {
    if (getNormalizer == null) getNormalizer = getClass(param)?.method("getNormalizer")
    return getNormalizer?.call(factory)
  }
}
