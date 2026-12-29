package com.richardluo.globalIconPack.ui.viewModel

import android.app.Application
import android.content.ComponentCallbacks2
import android.content.ComponentName
import android.content.res.Configuration
import android.graphics.drawable.Drawable
import androidx.collection.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import com.richardluo.globalIconPack.MyApplication
import com.richardluo.globalIconPack.R
import com.richardluo.globalIconPack.iconPack.model.IconEntry
import com.richardluo.globalIconPack.iconPack.model.IconFallback
import com.richardluo.globalIconPack.iconPack.model.IconPackConfig
import com.richardluo.globalIconPack.iconPack.model.withConfig
import com.richardluo.globalIconPack.iconPack.source.genIconFrom
import com.richardluo.globalIconPack.ui.components.StaticImageHolder
import com.richardluo.globalIconPack.ui.model.ActivityCompInfo
import com.richardluo.globalIconPack.ui.model.AppCompInfo
import com.richardluo.globalIconPack.ui.model.CompInfo
import com.richardluo.globalIconPack.ui.model.IconEntryWithPack
import com.richardluo.globalIconPack.ui.model.IconPack
import com.richardluo.globalIconPack.utils.CoalescingCache
import com.richardluo.globalIconPack.utils.ThemeSig
import com.richardluo.globalIconPack.utils.currentThemeSig
import java.time.LocalDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

internal fun bitmapKiB(bytes: Int) = ((bytes.toLong() + 1023) / 1024).toInt().coerceAtLeast(1)

internal fun packIconKey(entry: IconEntry, pack: String): String {
  val key = "$pack/icon/${entry.type}/${entry.name}"
  return if (entry.type == IconEntry.Type.Calendar) "$key/${LocalDate.now()}" else key
}

private class BitmapLruCache<K : Any>(bytes: Long) :
  LruCache<K, ImageBitmap>((bytes / 1024).toInt()) {
  override fun sizeOf(key: K, value: ImageBitmap): Int =
    bitmapKiB(value.asAndroidBitmap().allocationByteCount)
}

class IconCache(private val context: Application, factor: Int = 4) : ComponentCallbacks2 {
  private val bitmapCache = BitmapLruCache<String>(Runtime.getRuntime().maxMemory() / factor)
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val cache = CoalescingCache<String, ImageBitmap>(
    scope, bitmapCache::get, { key, value -> bitmapCache.put(key, value) }, bitmapCache::evictAll,
  )
  private class Configured(val base: IconFallback?, val config: IconPackConfig) {
    val fallback = base.withConfig(config)?.orNullIfEmpty()
  }
  private var configured: Configured? = null

  @Synchronized
  private fun configuredFallback(base: IconFallback?, config: IconPackConfig): IconFallback? {
    val cached = configured
    if (cached != null && cached.base === base && cached.config == config) return cached.fallback
    return Configured(base, config).also { configured = it }.fallback
  }

  fun getIcon(info: CompInfo, entry: IconEntryWithPack?, basePack: IconPack) =
    if (entry != null) getPackIcon(entry) else getFallbackIcon(info, basePack)

  fun getFallbackIcon(info: CompInfo, basePack: IconPack) =
    if (info is ActivityCompInfo && info.info.icon == 0)
      bitmapCache["${basePack.pack}/fallback/${ComponentName(info.componentName.packageName, "")}"]
    else bitmapCache["${basePack.pack}/fallback/${info.componentName}"]

  fun getPackIcon(entry: IconEntryWithPack) = getPackIcon(entry.entry, entry.pack)

  fun getPackIcon(entry: IconEntry, iconPack: IconPack) =
    bitmapCache[packIconKey(entry, iconPack.pack)]

  suspend fun loadIcon(
    info: CompInfo,
    entry: IconEntryWithPack?,
    basePack: IconPack,
    config: IconPackConfig,
  ) =
    if (entry != null) loadPackIcon(entry)
    else loadFallbackIcon(info, basePack.iconFallback, basePack, config)

  suspend fun loadFallbackIcon(
    info: CompInfo,
    iconFallback: IconFallback?,
    basePack: IconPack,
    config: IconPackConfig,
  ): ImageBitmap =
    // If ActivityIconInfo does not have an icon, return application icon directly
    if (info is ActivityCompInfo && info.info.icon == 0)
      loadFallbackIcon(
        AppCompInfo(
          ComponentName(info.componentName.packageName, ""),
          "",
          info.info.applicationInfo,
        ),
        iconFallback,
        basePack,
        config,
      )
    else
      cache.load("${basePack.pack}/fallback/${info.componentName}") {
        info.getIcon(context)?.let {
          genIconFrom(basePack.res, it, configuredFallback(iconFallback, config))
            .toSafeBitmap()
            .asImageBitmap()
        } ?: emptyImageBitmap
      }

  suspend fun loadPackIcon(entry: IconEntryWithPack) = loadPackIcon(entry.entry, entry.pack)

  suspend fun loadPackIcon(entry: IconEntry, iconPack: IconPack) =
    cache.load(packIconKey(entry, iconPack.pack)) {
      iconPack.getIcon(entry, 0)?.toSafeBitmap()?.asImageBitmap() ?: emptyImageBitmap
    }

  private var themeSig: ThemeSig? = currentThemeSig(context)

  override fun onConfigurationChanged(newConfig: Configuration) {
    val newSig = currentThemeSig(context)
    if (themeSig == newSig) return
    themeSig = newSig
    clear()
  }

  override fun onTrimMemory(level: Int) {
    if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) clear()
  }

  @Deprecated("Deprecated in Java") override fun onLowMemory() {}

  fun registerClearOnThemeChange() {
    context.registerComponentCallbacks(this)
  }

  fun close() {
    context.unregisterComponentCallbacks(this)
    scope.cancel()
    clear()
  }

  fun clear() {
    cache.clear()
    synchronized(this) { configured = null }
  }
}

private fun Drawable.toSafeBitmap(maxWidth: Int = 192, maxHeight: Int = 192) =
  if (intrinsicWidth !in 1..maxWidth || intrinsicHeight !in 1..maxHeight) {
    toBitmap(maxWidth, maxHeight)
  } else toBitmap()

val emptyImageBitmap by lazy {
  MyApplication.context.getDrawable(R.drawable.broken_image)?.toSafeBitmap()?.asImageBitmap()
    ?: ImageBitmap(1, 1)
}

val emptyImageHolder by lazy { StaticImageHolder(emptyImageBitmap) }

fun createIconCacheWithThemeAware(context: Application, factor: Int = 4) =
  IconCache(context, factor).apply {
    registerClearOnThemeChange()
  }
