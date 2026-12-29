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
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import androidx.core.graphics.createBitmap
import com.richardluo.globalIconPack.iconPack.addOnResourcesUpdatedListener
import com.richardluo.globalIconPack.iconPack.addOnSourceReadyListener
import com.richardluo.globalIconPack.iconPack.getSC
import com.richardluo.globalIconPack.iconPack.model.IconEntry
import com.richardluo.globalIconPack.iconPack.source.LookupStatus
import com.richardluo.globalIconPack.iconPack.source.getComponentName
import com.richardluo.globalIconPack.reflect.ActivityThread
import com.richardluo.globalIconPack.utils.Logger.logE
import com.richardluo.globalIconPack.xposed.NotificationIconCoordinator.IconRequest
import com.richardluo.globalIconPack.xposed.NotificationIconCoordinator.LoadResult
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModuleInterface
import java.time.LocalDate
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

/** Replaces presentation only; the app's notification and its small Icon stay intact. */
class NotificationIcons : Hook {
  internal lateinit var icons: NotificationIconCoordinator<View, Bitmap>
    private set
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

  internal fun iconRequest(context: Context, packageName: String) =
    IconRequest(packageName, context.resources.displayMetrics.densityDpi)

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

internal fun isAndroidFrameworkResId(resId: Int) = (resId ushr 24) == 0x01

/** Ignore silhouette tint only for artwork supplied by the pack. */
internal class ColorIconDrawable(
  resources: Resources,
  bitmap: Bitmap,
  private val useSystemFilter: () -> Boolean = { false },
) : BitmapDrawable(resources, bitmap) {
  override fun setTintList(tint: ColorStateList?) = super.setTintList(null)

  override fun setColorFilter(colorFilter: ColorFilter?) =
    super.setColorFilter(if (useSystemFilter()) colorFilter else null)
}
