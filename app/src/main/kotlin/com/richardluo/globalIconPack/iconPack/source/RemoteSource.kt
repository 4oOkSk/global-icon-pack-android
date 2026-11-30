package com.richardluo.globalIconPack.iconPack.source

import android.app.Application
import android.content.ComponentName
import android.content.ContentProviderClient
import android.database.Cursor
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.DeadObjectException
import android.os.Looper
import android.os.RemoteException
import android.os.SystemClock
import com.richardluo.globalIconPack.iconPack.IconPackProvider
import com.richardluo.globalIconPack.iconPack.MAX_ICON_QUERY_KEYS
import com.richardluo.globalIconPack.iconPack.model.FallbackSettings
import com.richardluo.globalIconPack.iconPack.model.IconEntry
import com.richardluo.globalIconPack.iconPack.model.IconPackConfig
import com.richardluo.globalIconPack.iconPack.model.ResourceOwner
import com.richardluo.globalIconPack.iconPack.model.defaultIconPackConfig
import com.richardluo.globalIconPack.utils.Logger.logE
import com.richardluo.globalIconPack.utils.call
import com.richardluo.globalIconPack.utils.classOf
import com.richardluo.globalIconPack.utils.isInBinderCall
import com.richardluo.globalIconPack.utils.method
import com.richardluo.globalIconPack.utils.retryLazy
import io.github.libxposed.api.XposedInterface
import java.util.concurrent.Executors

private val getSystemPropertyM by retryLazy {
  classOf("android.os.SystemProperties")?.method("get", String::class.java)
}

@Volatile private var bootCompleted = false

class BootNotCompleted : Exception("Boot is not completed. The remote service isn't ready.")

private class ProviderNotReady : Exception("The icon pack provider is temporarily unavailable")

private const val RECONNECT_DELAY_MILLIS = 250L
private const val ICON_QUERY_BYTES = 128 * 1024

class RemoteSource(
  context: Application,
  xposed: XposedInterface,
  pack: String,
  config: IconPackConfig = defaultIconPackConfig,
) : Source, ResourceOwner(context, pack) {
  private val iconPackAsFallback = config.iconPackAsFallback.toString()
  private val prefetchExecutor = Executors.newSingleThreadExecutor { task ->
    Thread(task, "GIP-RemoteIcons").apply { isDaemon = true }
  }
  private val lookups = LookupCache(
    executor = prefetchExecutor,
    fetch = ::fetchIcons,
    onFailure = { if (it !is ProviderNotReady) logE(it) },
    batchSize = MAX_ICON_QUERY_KEYS,
    batchBudget = ICON_QUERY_BYTES - 2 * pack.length,
    // Strings are UTF-16 in a Parcel. Account for the separator, length, terminator and padding.
    keyCost = { 2 * (it.packageName.length + it.className.length) + 16 },
  )

  init {
    if (!bootCompleted) {
      if (getSystemPropertyM?.call<String?>(null, "sys.boot_completed") != "1")
        throw BootNotCompleted()
      bootCompleted = true
    }
    val settings = query(IconPackProvider.FALLBACK, arrayOf(pack)) { cursor ->
      cursor.use {
        when (it.count) {
          0 -> null
          1 -> {
            if (!it.moveToFirst()) throw ProviderNotReady()
            FallbackSettings.from(it.getBlob(0))
          }
          else -> error("Unexpected fallback row count")
        }
      }
    }
    context(xposed) {
      configureFallback(config, settings)
    }
  }

  override fun updateResources() = refreshAfterConfiguration {}

  override fun getResourceGeneration() = resourceGeneration()

  private fun mustDeferQuery() = isInBinderCall() || Looper.myLooper() == Looper.getMainLooper()

  private fun fetchIcons(keys: List<ComponentName>) = query(
    IconPackProvider.ICON,
    arrayOf(pack, iconPackAsFallback, *keys.map { it.flattenToString() }.toTypedArray()),
  ) { it.readIconMappings(keys) }

  // A single process-wide connection prevents parallel reconnects. Its lock is only used by
  // background lookups and initialization, and covers cursor consumption before client closure.
  private fun <T> query(uri: Uri, args: Array<String>, read: (Cursor) -> T): T =
    synchronized(connectionLock) {
      if (SystemClock.uptimeMillis() < retryAt) throw ProviderNotReady()
      try {
        val connection = client ?: context.contentResolver
          .acquireUnstableContentProviderClient(IconPackProvider.AUTHORITIES)
          ?.also { client = it } ?: throw ProviderNotReady()
        val cursor = connection.query(uri, null, null, args, null) ?: throw ProviderNotReady()
        read(cursor)
      } catch (error: DeadObjectException) {
        val deadClient = client
        client = null
        retryAt = SystemClock.uptimeMillis() + RECONNECT_DELAY_MILLIS
        runCatching { deadClient?.close() }.onFailure { logE(it) }
        throw ProviderNotReady()
      } catch (error: RemoteException) {
        retryAt = SystemClock.uptimeMillis() + RECONNECT_DELAY_MILLIS
        throw error
      } catch (error: ProviderNotReady) {
        retryAt = SystemClock.uptimeMillis() + RECONNECT_DELAY_MILLIS
        throw error
      }
    }

  override fun lookupId(cn: ComponentName) = lookupIds(listOf(cn)).single()

  override fun lookupIds(cnList: List<ComponentName>) = lookups.lookup(cnList, mustDeferQuery())

  override fun getId(cn: ComponentName) = lookupId(cn).id

  override fun getId(cnList: List<ComponentName>) = lookupIds(cnList).map { it.id }

  override fun getIconEntry(id: Int): IconEntry? = lookups.entry(id)

  context(xposed: XposedInterface)
  override fun getIconNotAdaptive(entry: IconEntry, iconDpi: Int) = getIconForEntry(entry, iconDpi)

  context(xposed: XposedInterface)
  override fun getIcon(name: String, iconDpi: Int) = getIconByName(name, iconDpi)

  context(xposed: XposedInterface)
  override fun genIconFrom(baseIcon: Drawable) =
    withFallback { res, fallback -> genIconFrom(res, baseIcon, fallback) }

  context(xposed: XposedInterface)
  override fun maskIconFrom(baseIcon: Drawable) =
    withFallback { res, fallback -> maskIconFrom(res, baseIcon, fallback?.iconMasks) }

  private companion object {
    val connectionLock = Any()
    var client: ContentProviderClient? = null
    var retryAt = 0L
  }
}
