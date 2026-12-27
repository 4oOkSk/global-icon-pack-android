package com.richardluo.globalIconPack.reflect

import android.graphics.Canvas
import android.graphics.Path
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import com.richardluo.globalIconPack.utils.allMethods
import com.richardluo.globalIconPack.utils.call
import com.richardluo.globalIconPack.utils.classOf
import com.richardluo.globalIconPack.utils.method
import io.github.libxposed.api.XposedModuleInterface
import java.lang.reflect.Method
import java.lang.reflect.Modifier

// These options and the shader-based drawing method vary independently across Launcher3 builds.
internal fun Class<*>.booleanIconOption(name: String) =
  declaredFields.firstOrNull {
    it.name == name && !Modifier.isStatic(it.modifiers) &&
      (it.type == Boolean::class.javaPrimitiveType || it.type == Boolean::class.javaObjectType)
  }?.apply { isAccessible = true }

internal fun Class<*>.drawAdaptiveIconMethod() =
  declaredMethods.firstOrNull {
    it.name == "drawAdaptiveIcon" && it.returnType == Void.TYPE &&
      it.parameterTypes.toList() ==
        listOf(Canvas::class.java, AdaptiveIconDrawable::class.java, Path::class.java)
  }?.apply { isAccessible = true }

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
