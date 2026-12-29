package com.richardluo.globalIconPack.iconPack.source

import android.app.Application
import android.content.ComponentName
import android.graphics.drawable.Drawable
import com.richardluo.globalIconPack.iconPack.model.IconEntry
import com.richardluo.globalIconPack.iconPack.model.IconResolver
import com.richardluo.globalIconPack.iconPack.model.ResourceOwner
import com.richardluo.globalIconPack.utils.isCriticalThread
import io.github.libxposed.api.XposedInterface

abstract class ResourceSource(context: Application, pack: String) : ResourceOwner(context, pack), Source {
  override fun getResourceGeneration() = resourceGeneration()

  context(xposed: XposedInterface)
  override fun getIconNotAdaptive(entry: IconEntry, iconDpi: Int) = getIconForEntry(entry, iconDpi)

  context(xposed: XposedInterface)
  override fun genIconFrom(baseIcon: Drawable) =
    withFallback { res, fallback -> genIconFrom(res, baseIcon, fallback) }

  context(xposed: XposedInterface)
  override fun maskIconFrom(baseIcon: Drawable) =
    withFallback { res, fallback -> maskIconFrom(res, baseIcon, fallback?.iconMasks) }
}

internal abstract class CachedResourceSource(context: Application, pack: String) : ResourceSource(context, pack) {
  protected abstract val lookups: LookupCache<ComponentName, IconResolver>

  override fun lookupId(cn: ComponentName) = lookups.lookupOne(cn, isCriticalThread())

  override fun lookupIds(cnList: List<ComponentName>) = lookups.lookup(cnList, isCriticalThread())

  override fun getIconEntry(id: Int): IconEntry? = lookups.entry(id)
}
