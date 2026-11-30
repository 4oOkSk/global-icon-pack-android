package com.richardluo.globalIconPack.iconPack.model

import android.annotation.SuppressLint
import android.app.Application
import android.content.pm.PackageManager
import android.content.res.Resources
import android.graphics.drawable.Drawable
import com.richardluo.globalIconPack.reflect.Resources as OriginalResources
import com.richardluo.globalIconPack.utils.Logger.logD
import com.richardluo.globalIconPack.utils.ThemeColorMonitor
import io.github.libxposed.api.XposedInterface
import java.util.concurrent.ConcurrentHashMap

open class ResourceOwner(val context: Application, protected val pack: String) {
  private class ResourceSnapshot(
    val res: Resources,
    val generation: Int = 0,
    val fallback: IconFallback? = null,
  ) {
    val idCache = ConcurrentHashMap<String, Int>()
    val resourceOwners by lazy(LazyThreadSafetyMode.PUBLICATION) {
      ConcurrentHashMap<String, ResourceOwner>()
    }
  }

  @Volatile private var snapshot =
    ResourceSnapshot(context.packageManager.getResourcesForApplication(pack))
  private var refresh: ((onRefreshed: (() -> Unit)?) -> Unit)? = null

  protected var res: Resources
    get() = snapshot.res
    set(value) {
      val current = snapshot
      snapshot = ResourceSnapshot(value, current.generation + 1)
    }

  context(xposed: XposedInterface)
  protected fun configureFallback(config: IconPackConfig, settings: FallbackSettings?) {
    val monitor = ThemeColorMonitor(context)
    fun newSnapshot(resources: Resources, generation: Int): ResourceSnapshot {
      val fallback = FallbackOwner(config, settings) { name ->
        val id = drawableId(resources, name)
        if (id == 0) null else OriginalResources.getDrawableForDensity(resources, id, 0, null)
      }.iconFallback
      return ResourceSnapshot(resources, generation, fallback)
    }

    snapshot = newSnapshot(snapshot.res, snapshot.generation)
    refresh = { onRefreshed ->
      monitor.update(onRefreshed) {
        val current = snapshot
        val resources = context.packageManager.getResourcesForApplication(pack)
        snapshot = newSnapshot(resources, current.generation + 1)
        logD("resource updated")
      }
    }
  }

  protected fun refreshResourcesIfChanged() {
    refresh?.invoke(null)
  }

  internal fun refreshAfterConfiguration(onRefreshed: () -> Unit) {
    refresh?.invoke(onRefreshed) ?: onRefreshed()
  }

  protected fun resourceGeneration() = snapshot.generation

  @SuppressLint("DiscouragedApi")
  private fun drawableId(resources: Resources, name: String) =
    resources.getIdentifier(name, "drawable", pack)

  private fun getIdByName(current: ResourceSnapshot, name: String): Int =
    current.idCache.getOrPut(name) { drawableId(current.res, name) }

  fun getIdByName(name: String): Int = getIdByName(snapshot, name)

  context(xposed: XposedInterface)
  fun getIconById(id: Int, iconDpi: Int): Drawable? =
    getIconById(snapshot, id, iconDpi)

  context(xposed: XposedInterface)
  private fun getIconById(current: ResourceSnapshot, id: Int, iconDpi: Int): Drawable? =
    if (id == 0) null else OriginalResources.getDrawableForDensity(current.res, id, iconDpi, null)

  context(xposed: XposedInterface)
  fun getIconByName(name: String, iconDpi: Int): Drawable? = getResolvedIcon(name, 0, iconDpi)

  context(xposed: XposedInterface)
  internal fun getResolvedIcon(name: String, id: Int, iconDpi: Int): Drawable? =
    getResolvedIcon(snapshot, name, id, iconDpi)

  context(xposed: XposedInterface)
  private fun getResolvedIcon(
    current: ResourceSnapshot,
    name: String,
    id: Int,
    iconDpi: Int,
  ): Drawable? = getIconById(
    current,
    if (id == 0 || current.generation != 0) getIdByName(current, name) else id,
    iconDpi,
  )

  context(xposed: XposedInterface)
  protected fun getIconForEntry(entry: IconEntry, iconDpi: Int): Drawable? {
    val current = snapshot
    return if (entry is IconResolver) entry.resolve { entryPack, name, id ->
      if (entryPack.isEmpty()) getResolvedIcon(current, name, id, iconDpi)
      else {
        val owner = try {
          current.resourceOwners.getOrPut(entryPack) { ResourceOwner(context, entryPack) }
        } catch (_: PackageManager.NameNotFoundException) {
          return@resolve null
        }
        owner.getResolvedIcon(name, if (current.generation == 0) id else 0, iconDpi)
      }
    } else entry.getIcon { getResolvedIcon(current, it, 0, iconDpi) }
  }

  protected fun <T> withFallback(block: (Resources, IconFallback?) -> T): T {
    val current = snapshot
    return block(current.res, current.fallback)
  }
}
