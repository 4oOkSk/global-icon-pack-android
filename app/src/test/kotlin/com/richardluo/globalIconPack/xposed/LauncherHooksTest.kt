package com.richardluo.globalIconPack.xposed

import android.graphics.Canvas
import android.graphics.Path
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import com.richardluo.globalIconPack.reflect.booleanIconOption
import com.richardluo.globalIconPack.reflect.drawAdaptiveIconMethod
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LauncherHooksTest {
  private class PrimitiveOptions(var drawFullBleed: Boolean = true)
  private class BoxedOptions(var drawFullBleed: Boolean? = null, var addShadows: Boolean? = true)
  private class OtherOptions(val drawFullBleed: Int = 1)

  @Test fun acceptsOnlyBooleanOptionsAndCanRestoreNull() {
    val boxed = BoxedOptions()
    for (options in listOf(PrimitiveOptions(), boxed)) {
      val field = checkNotNull(options.javaClass.booleanIconOption("drawFullBleed"))
      val previous = field.get(options)
      field.set(options, false)
      assertEquals(false, field.get(options))
      field.set(options, previous)
      assertEquals(previous, field.get(options))
    }
    assertNull(boxed.drawFullBleed)
    checkNotNull(boxed.javaClass.booleanIconOption("addShadows")).set(boxed, false)
    assertEquals(false, boxed.addShadows)
    assertNull(OtherOptions::class.java.booleanIconOption("drawFullBleed"))
    assertNull(OtherOptions::class.java.booleanIconOption("addShadows"))
  }

  private interface Factory {
    fun drawAdaptiveIcon(canvas: Canvas, drawable: AdaptiveIconDrawable, mask: Path)
    fun drawAdaptiveIcon(canvas: Canvas, drawable: Drawable, mask: Path)
    fun drawAdaptiveIcon(canvas: Canvas, drawable: AdaptiveIconDrawable, mask: Path, scale: Float)
  }

  private interface IncompatibleFactory {
    fun drawAdaptiveIcon(canvas: Canvas, drawable: AdaptiveIconDrawable, mask: Path): Boolean
    fun drawAdaptiveIcon(canvas: Canvas, drawable: AdaptiveIconDrawable)
    fun drawAdaptiveIcon(mask: Path, drawable: AdaptiveIconDrawable, canvas: Canvas)
    fun drawIcon(canvas: Canvas, drawable: AdaptiveIconDrawable, mask: Path)
  }

  @Test fun onlyMatchesExactVoidDrawAdaptiveIconSignature() {
    val factory = Factory::class.java
    assertEquals(
      factory.getDeclaredMethod(
        "drawAdaptiveIcon", Canvas::class.java, AdaptiveIconDrawable::class.java, Path::class.java,
      ),
      factory.drawAdaptiveIconMethod(),
    )
    assertNull(IncompatibleFactory::class.java.drawAdaptiveIconMethod())
  }

  @Test fun onlyLawnchairVariantsCanRecoverRewrappedIcons() {
    for (pkg in listOf("app.lawnchair", "app.lawnchair.play", "app.lawnchair.debug")) {
      assertTrue(pkg, isLawnchairPackage(pkg))
    }
    val others = listOf(
      "app.lawnchair.play.extra", "com.android.launcher3", "com.google.android.apps.nexuslauncher",
      "com.android.systemui", "com.android.settings", "org.example.launcher",
    )
    for (pkg in others) assertFalse(pkg, isLawnchairPackage(pkg))
  }

  @Test fun configuredLauncherDoesNotDisplaceBuiltInLaunchersOrSystemHooks() {
    val custom = "org.example.launcher"
    val launchers = listOf(
      "app.lawnchair", "app.lawnchair.play", "app.lawnchair.debug",
      "com.android.launcher3", "com.google.android.apps.nexuslauncher", custom,
    )
    for (pkg in launchers) {
      assertTrue(pkg, isLauncherPackage(pkg, custom))
      assertTrue(pkg, isLauncherPackage(pkg, pkg))
    }
    for (pkg in listOf("android", "com.android.systemui", "com.android.settings", "")) {
      assertFalse(pkg, isLauncherPackage(pkg, custom))
      assertFalse(pkg, isLauncherPackage(pkg, pkg))
    }
    assertFalse(isLauncherPackage("app.lawnchair.play.extra", custom))
    assertFalse(isLauncherPackage("org.example.other", custom))
  }
}
