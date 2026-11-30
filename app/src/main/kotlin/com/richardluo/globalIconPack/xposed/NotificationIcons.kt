package com.richardluo.globalIconPack.xposed

import android.app.Notification
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.ColorStateList
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.notification.StatusBarNotification
import android.util.AttributeSet
import android.view.View
import android.widget.ImageView
import android.widget.RemoteViews
import androidx.core.graphics.createBitmap
import com.richardluo.globalIconPack.iconPack.addOnResourcesUpdatedListener
import com.richardluo.globalIconPack.iconPack.addOnSourceReadyListener
import com.richardluo.globalIconPack.iconPack.getSC
import com.richardluo.globalIconPack.iconPack.model.IconEntry
import com.richardluo.globalIconPack.iconPack.source.LookupStatus
import com.richardluo.globalIconPack.iconPack.source.getComponentName
import com.richardluo.globalIconPack.reflect.ActivityThread
import com.richardluo.globalIconPack.utils.Logger.logD
import com.richardluo.globalIconPack.utils.Logger.logE
import com.richardluo.globalIconPack.utils.classOf
import com.richardluo.globalIconPack.utils.deoptimize
import com.richardluo.globalIconPack.utils.field
import com.richardluo.globalIconPack.utils.hook
import com.richardluo.globalIconPack.utils.hookCompat
import com.richardluo.globalIconPack.utils.isInBinderCall
import com.richardluo.globalIconPack.xposed.NotificationIconCoordinator.IconRequest
import com.richardluo.globalIconPack.xposed.NotificationIconCoordinator.LoadResult
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModuleInterface
import java.lang.ref.WeakReference
import java.lang.reflect.Modifier
import java.time.LocalDate
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

/** Replaces presentation only; the app's notification and its small Icon stay intact. */
class NotificationIcons : Hook {
  private lateinit var icons: NotificationIconCoordinator<View, Bitmap>
  private val observingDate = AtomicBoolean()
  private val retryPosted = AtomicBoolean()
  private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

  context(xposed: XposedInterface)
  override fun onHookSystemUI(param: XposedModuleInterface.PackageReadyParam) {
    val loader = ThreadPoolExecutor(
      1, 1, 0L, TimeUnit.MILLISECONDS, ArrayBlockingQueue(32),
      { task -> Thread(task, "GIP-Notification") },
    )
    icons = NotificationIconCoordinator(
      loader, { load(it) }, { view, task -> view.post(task) }, SystemClock::uptimeMillis,
      onFailure = { logE(it) },
      onQueueFull = ::scheduleDeferredRetry,
    )
    addOnResourcesUpdatedListener {
      getSC()?.let { icons.resourcesUpdated(it.getResourceGeneration()) }
    }
    addOnSourceReadyListener {
      getSC()?.let { icons.resourcesUpdated(it.getResourceGeneration()) }
      icons.sourceReady()
    }

    runCatching { hookStatusBar(param) }.onFailure { logE(it) }
    runCatching { hookRowAppIcon(param) }.onFailure { logE(it) }
    runCatching { hookHeader() }.onFailure { logE(it) }
  }

  context(xposed: XposedInterface)
  private fun hookStatusBar(param: XposedModuleInterface.PackageReadyParam) {
    if (Build.VERSION.SDK_INT < 28) return
    val clazz = classOf("com.android.systemui.statusbar.StatusBarIconView", param) ?: return
    val notification = clazz.field("mNotification") ?: return
    val conversation = clazz.field("mShowsConversation") ?: return
    val doze = clazz.field("mDozeAmount")
    val statusIcon = classOf("com.android.internal.statusbar.StatusBarIcon")?.field("icon") ?: return
    // Optimized SystemUI builds can retain only the boolean overload.
    val refresh = runCatching { clazz.getDeclaredMethod("updateDrawable") }.getOrElse {
      clazz.getDeclaredMethod("updateDrawable", Boolean::class.javaPrimitiveType)
    }.apply { isAccessible = true }
    val getIcon = clazz.declaredMethods.singleOrNull {
      it.name == "getIcon" && !Modifier.isStatic(it.modifiers) &&
        it.parameterTypes.map { type -> type.name } ==
          listOf("com.android.internal.statusbar.StatusBarIcon") &&
        Drawable::class.java.isAssignableFrom(it.returnType)
    } ?: return
    getIcon.apply { isAccessible = true }.hookCompat {
      after {
        // Never let a broken pack, changed field or drawable crash System UI.
        runCatching {
          val view = thisObject as? View ?: return@runCatching
          icons.unbind(view)
          if (conversation.get(view) == true) return@runCatching
          val sbn = notification.get(view) as? StatusBarNotification ?: return@runCatching
          // Conversation avatars can be bound before mShowsConversation is updated.
          val shown = statusIcon.get(args[0]) as? Icon ?: return@runCatching
          val small = sbn.notification.smallIcon ?: return@runCatching
          if (shown.type != Icon.TYPE_RESOURCE || small.type != Icon.TYPE_RESOURCE ||
            shown.resId != small.resId || shown.resPackage != small.resPackage) return@runCatching
          val reference = WeakReference(view)
          val request = iconRequest(view.context, sbn.packageName)
          icons.bind(view, sbn.key, request, { target ->
            (notification.get(target) as? StatusBarNotification)?.key
              ?.takeIf { conversation.get(target) != true }
          }) { target ->
            if (refresh.parameterCount == 0) refresh.invoke(target)
            else refresh.invoke(target, true)
          }
          val bitmap = icons.get(request, mayLoadInline(), view)
          if (bitmap != null) {
            // Keep the policy on this drawable: recycled views and conversation avatars never
            // inherit a disabled tint. SystemUI still supplies its normal filters during doze.
            result = ColorIconDrawable(view.resources, bitmap) {
              runCatching {
                reference.get()?.let { doze?.getFloat(it)?.let { amount -> amount > 0f } }
              }.getOrNull() ?: true
            }
          }
        }.onFailure { logE(it) }
      }
    }
    // These callers can contain an inlined getIcon() in optimized SystemUI APKs.
    refresh.deoptimize()
    clazz.declaredMethods.filter {
      it.name == "set" && it.parameterTypes.map { type -> type.name } ==
        listOf("com.android.internal.statusbar.StatusBarIcon")
    }.forEach { it.deoptimize() }
    logD("Notification status icon hook: $getIcon")
  }

  context(xposed: XposedInterface)
  private fun hookHeader() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
    val cachingIcon = classOf("com.android.internal.widget.CachingIconView") ?: return
    val colorSetter = runCatching {
      cachingIcon.getMethod("setOriginalIconColor", Int::class.javaPrimitiveType)
    }.getOrNull() ?: return
    if (colorSetter.returnType != Void.TYPE || colorSetter.annotations.none {
        it.annotationClass.java.name == "android.view.RemotableViewMethod"
      }) return
    val clazz = Notification.Builder::class.java
    val context = clazz.field("mContext") ?: return
    val bind = clazz.declaredMethods.singleOrNull {
      it.name == "bindSmallIcon" && it.returnType == Void.TYPE &&
        it.parameterTypes.size == 2 && it.parameterTypes[0] == RemoteViews::class.java &&
        it.parameterTypes[1].name == "android.app.Notification\$StandardTemplateParams"
    } ?: return
    bind.apply { isAccessible = true }.hookCompat {
      after {
        runCatching {
          val appContext = context.get(thisObject) as? Context ?: return@runCatching
          val views = args[0] as? RemoteViews ?: return@runCatching
          if (!isAndroidFrameworkResId(views.layoutId)) return@runCatching
          val icon = icons.get(iconRequest(appContext, appContext.packageName), mayLoadInline())
            ?: return@runCatching
          // Android 17's NotificationRowIconView routes setImageIcon through its provider and
          // keeps any selected app or bridged icon. Only its small-icon path uses this Icon.
          views.setImageViewIcon(android.R.id.icon, Icon.createWithBitmap(icon))
          // Notification.COLOR_INVALID cancels the standard template's small-icon coloring.
          views.setInt(android.R.id.icon, "setOriginalIconColor", 1)
        }.onFailure { logE(it) }
      }
    }
    logD("Notification header hook: $bind")
  }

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
  private fun hookRowAppIcon(param: XposedModuleInterface.PackageReadyParam) {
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
            if (hookedProviders.add(providerClass)) {
              val launcherIcon = providerClass.declaredMethods.singleOrNull {
                it.name == launcherIconName && it.parameterCount == 0 &&
                  Drawable::class.java.isAssignableFrom(it.returnType) && !it.isBridge
              } ?: return@runCatching
              launcherIcon.hookCompat {
                after {
                  rowLoad.get()?.let { selection ->
                    selection.provider = thisObject
                    selection.launcherIcon = result as? Drawable
                  }
                }
              } ?: return@runCatching
              logD("Notification row app icon hook: $launcherIcon")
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

  private fun iconRequest(context: Context, packageName: String) =
    IconRequest(packageName, context.resources.displayMetrics.densityDpi)

  private fun mayLoadInline() = Looper.myLooper() != Looper.getMainLooper() && !isInBinderCall()

  context(xposed: XposedInterface)
  private fun load(key: NotificationIconCoordinator.Key): LoadResult<Bitmap> {
    val app = ActivityThread.currentApplication() ?: return retryWhenAvailable()
    val source = getSC() ?: return retryWhenAvailable()
    observeDate(app)
    val generation = source.getResourceGeneration()
    if (key.resourceGeneration != generation) {
      icons.resourcesUpdated(generation)
      return LoadResult.Deferred
    }
    val (packageName, density) = key.request
    val lookup = source.lookupId(getComponentName(packageName))
    when (lookup.status) {
      LookupStatus.NOT_FOUND -> return LoadResult.NotFound
      LookupStatus.DEFERRED -> return retryWhenAvailable()
      LookupStatus.FOUND -> Unit
    }
    val entry = lookup.id?.let(source::getIconEntry) ?: return LoadResult.Deferred
    val day = if (entry.type == IconEntry.Type.Calendar) LocalDate.now() else null
    val original = source.getIconNotAdaptive(entry, density) ?: return LoadResult.Deferred
    val drawable = (original.constantState?.newDrawable(app.resources) ?: original).mutate()
    val size = (24 * density / 160f).roundToInt().coerceIn(1, 128)
    val bitmap = createBitmap(size, size).also {
      it.density = density
      drawable.setBounds(0, 0, size, size)
      drawable.draw(Canvas(it))
    }
    val currentGeneration = source.getResourceGeneration()
    if (generation != currentGeneration) {
      icons.resourcesUpdated(currentGeneration)
      return LoadResult.Deferred
    }
    return LoadResult.Found(bitmap, day)
  }

  private fun retryWhenAvailable(): LoadResult<Nothing> {
    scheduleDeferredRetry()
    return LoadResult.Deferred
  }

  private fun scheduleDeferredRetry() {
    // Provider restarts and short bursts of notifications share one retry message.
    // Only live deferred bindings request more work.
    if (retryPosted.compareAndSet(false, true) &&
      !mainHandler.postDelayed({
        retryPosted.set(false)
        icons.retryDeferred()
      }, 5_000)
    ) retryPosted.set(false)
  }

  private fun observeDate(context: Context) {
    if (!observingDate.compareAndSet(false, true)) return
    runCatching {
      val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = icons.dayChanged()
      }
      val filter = IntentFilter().apply {
        addAction(Intent.ACTION_DATE_CHANGED)
        addAction(Intent.ACTION_TIME_CHANGED)
        addAction(Intent.ACTION_TIMEZONE_CHANGED)
      }
      if (Build.VERSION.SDK_INT >= 33) {
        context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
      } else context.registerReceiver(receiver, filter)
    }.onFailure {
      observingDate.set(false)
      logE(it)
    }
  }
}

private fun isAndroidFrameworkResId(resId: Int) = (resId ushr 24) == 0x01

/** Ignore silhouette tint only for artwork supplied by the pack. */
private class ColorIconDrawable(
  resources: Resources,
  bitmap: Bitmap,
  private val useSystemFilter: () -> Boolean = { false },
) : BitmapDrawable(resources, bitmap) {
  override fun setTintList(tint: ColorStateList?) = super.setTintList(null)

  override fun setColorFilter(colorFilter: ColorFilter?) =
    super.setColorFilter(if (useSystemFilter()) colorFilter else null)
}
