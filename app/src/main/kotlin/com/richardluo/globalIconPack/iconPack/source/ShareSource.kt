package com.richardluo.globalIconPack.iconPack.source

import android.app.Application
import android.content.ComponentName
import android.database.Cursor
import com.richardluo.globalIconPack.AppPref
import com.richardluo.globalIconPack.iconPack.IconPackStore
import com.richardluo.globalIconPack.iconPack.IconPackStore.GetIconCol
import com.richardluo.globalIconPack.iconPack.model.FallbackSettings
import com.richardluo.globalIconPack.iconPack.model.IconPackConfig
import com.richardluo.globalIconPack.iconPack.model.IconResolver
import com.richardluo.globalIconPack.iconPack.model.defaultIconPackConfig
import com.richardluo.globalIconPack.iconPack.useFirstRow
import com.richardluo.globalIconPack.utils.AppPreference
import com.richardluo.globalIconPack.utils.Logger.logE
import io.github.libxposed.api.XposedInterface
import java.util.concurrent.Executors

internal class ShareSource(
  context: Application,
  xposed: XposedInterface,
  pack: String,
  config: IconPackConfig = defaultIconPackConfig,
) : CachedResourceSource(context, pack) {
  private val iconPackAsFallback = config.iconPackAsFallback

  private val db = context(xposed) {
    IconPackStore.openShared(AppPreference.get().getString(AppPref.PATH.key, null))
  }
  private val prefetchExecutor = Executors.newSingleThreadExecutor { task ->
    Thread(task, "GIP-SharedIcons").apply { isDaemon = true }
  }
  override val lookups = LookupCache(
    executor = prefetchExecutor,
    fetch = { keys: List<ComponentName> ->
      db.getIcon(pack, keys, iconPackAsFallback).readIconMappings(keys)
    },
    onFailure = { logE(it) },
  )

  init {
    context(xposed) {
      try {
        val settings = db.getFallbackSettings(pack).useFirstRow { FallbackSettings.from(it.getBlob(0)) }
        configureFallback(config, settings)
      } catch (error: Exception) {
        db.close()
        throw error
      }
    }
  }

}

internal fun Cursor.readIconMappings(
  keys: List<ComponentName>,
): List<LookupMapping<ComponentName, IconResolver>?> = use {
  val mappings = arrayOfNulls<LookupMapping<ComponentName, IconResolver>>(keys.size)
  val fallbackColumn = GetIconCol.Fallback.ordinal
  val hasFallbackColumn = columnCount > fallbackColumn
  val rowCount = count
  check(rowCount in 0..keys.size)
  repeat(rowCount) {
    check(moveToNext()) { "Icon cursor ended before all rows were read" }
    val index = getInt(GetIconCol.Index.ordinal)
    check(index in keys.indices && mappings[index] == null)
    val key = keys[index]
    val canonicalKey = if (hasFallbackColumn && getInt(fallbackColumn) == 1) {
      getComponentName(key.packageName)
    } else key
    mappings[index] = LookupMapping(canonicalKey, IconResolver.from(this))
  }
  mappings.asList()
}
