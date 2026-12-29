package com.richardluo.globalIconPack.xposed

import android.app.Notification
import android.content.Context
import android.content.res.Resources
import android.graphics.drawable.Drawable
import android.graphics.drawable.Icon
import android.os.Build
import android.service.notification.StatusBarNotification
import android.util.AttributeSet
import android.view.View
import android.widget.ImageView
import com.richardluo.globalIconPack.utils.Logger.logD
import com.richardluo.globalIconPack.utils.Logger.logE
import com.richardluo.globalIconPack.utils.classOf
import com.richardluo.globalIconPack.utils.deoptimize
import com.richardluo.globalIconPack.utils.field
import com.richardluo.globalIconPack.utils.hook
import com.richardluo.globalIconPack.utils.hookCompat
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModuleInterface
import java.lang.ref.WeakReference
import java.util.Collections
import java.util.WeakHashMap

private class RowLoad {
  var launcherIcon: Drawable? = null
  var provider: Any? = null
}

private class RowBinding(
  val provider: WeakReference<Any>,
  val key: String,
  val packageName: String,
  val nativeIcon: WeakReference<Drawable>,
) {
  @Volatile var replacement: WeakReference<Drawable>? = null
}

private class RowOwner(val row: WeakReference<Any>, val key: String)

context(xposed: XposedInterface)
internal fun NotificationIcons.hookRowAppIcon(param: XposedModuleInterface.PackageReadyParam) {
  if (Build.VERSION.SDK_INT < 37) return
  val rowIcon = classOf("com.android.internal.widget.NotificationRowIconView") ?: return
  val providerField = rowIcon.field("mIconProvider") ?: return
  val launcherIconName = if (providerField.type.methods.any { it.name == "getLauncherIcon" }) {
    "getLauncherIcon"
  } else "getAppIcon"
  val appIconField = rowIcon.field("mAppIcon") ?: return
  val loadAppIcon = rowIcon.getDeclaredMethod("loadAppIcon").apply { isAccessible = true }
  if (loadAppIcon.returnType != Drawable::class.java) return
  val setImageIcon = rowIcon.getDeclaredMethod("setImageIcon", Icon::class.java)
  val setImageIconAsync = rowIcon.getDeclaredMethod("setImageIconAsync", Icon::class.java)
  if (setImageIcon.returnType != Void.TYPE || setImageIconAsync.returnType != Runnable::class.java)
    return
  val setIconTypeOverride = rowIcon.declaredMethods.singleOrNull {
    it.name == "setIconTypeOverride" && it.returnType == Void.TYPE &&
      it.parameterTypes.toList() == listOf(Int::class.javaPrimitiveType)
  }

  val factory = classOf(
    "com.android.systemui.statusbar.notification.row.icon.NotificationRowIconViewInflaterFactory",
    param,
  ) ?: return
  val instantiate = factory.declaredMethods.singleOrNull {
    it.name == "instantiate" && !it.isBridge && View::class.java.isAssignableFrom(it.returnType) &&
      it.parameterTypes.firstOrNull()?.name ==
      "com.android.systemui.statusbar.notification.row.ExpandableNotificationRow" &&
      it.parameterTypes.drop(1) == listOf(
        Int::class.javaPrimitiveType, View::class.java, String::class.java, Context::class.java,
        AttributeSet::class.java,
      )
  } ?: return
  val rowClass = instantiate.parameterTypes[0]
  val entry = rowClass.methods.firstOrNull { it.name == "getEntryAdapter" && it.parameterCount == 0 }
    ?: rowClass.methods.firstOrNull { it.name == "getEntry" && it.parameterCount == 0 } ?: return
  val getSbn = entry.returnType.getMethod("getSbn")
  if (getSbn.returnType != StatusBarNotification::class.java) return
  val bridgedMetadata = Notification::class.java.methods.firstOrNull {
    it.name == "getBridgedNotificationMetadata" && it.parameterCount == 0
  }

  val rows = Collections.synchronizedMap(WeakHashMap<View, RowOwner>())
  val rowBindings = Collections.synchronizedMap(WeakHashMap<ImageView, RowBinding>())
  val rowLoad = ThreadLocal<RowLoad>()
  val hookedProviders = mutableSetOf<Class<*>>()
  val incompatibleProviders = mutableSetOf<Class<*>>()

  fun rowSbn(row: Any) =
    entry.invoke(row)?.let { getSbn.invoke(it) as? StatusBarNotification }

  fun currentSbn(view: View): StatusBarNotification? {
    val owner = rows[view] ?: return null
    val row = owner.row.get() ?: return null
    return rowSbn(row)?.takeIf {
      it.key == owner.key && bridgedMetadata?.invoke(it.notification) == null
    }
  }

  // The anonymous provider's generated class name varies between SystemUI builds.
  // Hook only classes actually installed by the notification row inflater.
  instantiate.hookCompat {
    after {
      runCatching {
        val view = result as? ImageView ?: return@runCatching
        if (!rowIcon.isInstance(view) || view.id != android.R.id.icon) return@runCatching
        val attrs = args[5] as? AttributeSet ?: return@runCatching
        if (!isAndroidFrameworkResId(Resources.getAttributeSetSourceResId(attrs))) return@runCatching
        val provider = providerField.get(view) ?: return@runCatching
        val row = args.getOrNull(0) ?: return@runCatching
        val key = rowSbn(row)?.key ?: return@runCatching
        val providerClass = provider.javaClass
        synchronized(hookedProviders) {
          if (providerClass in incompatibleProviders) return@runCatching
          if (providerClass !in hookedProviders) {
            val launcherIcon = providerClass.declaredMethods.singleOrNull {
              it.name == launcherIconName && it.parameterCount == 0 &&
                Drawable::class.java.isAssignableFrom(it.returnType) && !it.isBridge
            } ?: run {
              incompatibleProviders.add(providerClass)
              return@runCatching
            }
            launcherIcon.hookCompat {
              after {
                rowLoad.get()?.let { selection ->
                  selection.provider = thisObject
                  selection.launcherIcon = result as? Drawable
                }
              }
            } ?: return@runCatching
            hookedProviders.add(providerClass)
            logD { "Notification row app icon hook: $launcherIcon" }
          }
        }
        rows[view] = RowOwner(WeakReference(row), key)
      }.onFailure { logE(it) }
    }
  } ?: return

  loadAppIcon.hook {
    val view = thisObject as? ImageView ?: return@hook proceed()
    val previous = rowLoad.get()
    val selection = RowLoad()
    rowLoad.set(selection)
    try {
      val beforeKey = runCatching { currentSbn(view)?.key }.onFailure { logE(it) }.getOrNull()
      val result = proceed()
      runCatching {
        icons.unbind(view)
        rowBindings.remove(view)
        val sbn = currentSbn(view) ?: return@runCatching
        val provider = providerField.get(view) ?: return@runCatching
        val native = result as? Drawable ?: return@runCatching
        if (provider !== selection.provider || native !== selection.launcherIcon || sbn.key != beforeKey)
          return@runCatching
        rowBindings[view] = RowBinding(
          WeakReference(provider), sbn.key, sbn.packageName, WeakReference(native),
        )
      }.onFailure { logE(it) }
      result
    } finally {
      if (previous == null) rowLoad.remove() else rowLoad.set(previous)
    }
  } ?: return

  fun currentBindingKey(view: View, binding: RowBinding): String? {
    val native = binding.nativeIcon.get() ?: return null
    val provider = binding.provider.get() ?: return null
    val drawable = (view as? ImageView)?.drawable ?: return null
    if (providerField.get(view) !== provider || appIconField.get(view) !== native ||
      (drawable !== native && drawable !== binding.replacement?.get())) return null
    return currentSbn(view)?.key
  }

  fun bindIcon(view: ImageView, binding: RowBinding) {
    runCatching {
      if (rowBindings[view] !== binding || currentBindingKey(view, binding) != binding.key)
        return@runCatching
      val request = iconRequest(view.context, binding.packageName)
      icons.bind(view, binding.key, request, { currentBindingKey(it, binding) }) {
        bindIcon(it as ImageView, binding)
      }
      val bitmap = icons.get(request, target = view)
      val drawable = bitmap?.let { ColorIconDrawable(view.resources, it) } ?: binding.nativeIcon.get()
      if (drawable != null && view.drawable !== drawable) {
        binding.replacement = WeakReference(drawable)
        view.setImageDrawable(drawable)
      }
    }.onFailure { logE(it) }
  }

  listOfNotNull(setImageIcon, setImageIconAsync, setIconTypeOverride).forEach { setter ->
    setter.deoptimize().hookCompat {
      after {
        val view = thisObject as? ImageView ?: return@after
        val binding = rowBindings[view] ?: return@after
        if (setter == setImageIconAsync) {
          val apply = result as? Runnable ?: return@after
          val reference = WeakReference(view)
          result = Runnable {
            apply.run()
            reference.get()?.let { bindIcon(it, binding) }
          }
        } else bindIcon(view, binding)
      }
    }
  }
  loadAppIcon.deoptimize()
}
