package com.richardluo.globalIconPack.iconPack.source

import android.app.Application
import android.content.ComponentName
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.graphics.drawable.Drawable
import android.os.Looper
import com.richardluo.globalIconPack.AppPref
import com.richardluo.globalIconPack.BuildConfig
import com.richardluo.globalIconPack.iconPack.IconPackDB
import com.richardluo.globalIconPack.iconPack.IconPackDB.GetIconCol
import com.richardluo.globalIconPack.iconPack.model.FallbackSettings
import com.richardluo.globalIconPack.iconPack.model.IconEntry
import com.richardluo.globalIconPack.iconPack.model.IconPackConfig
import com.richardluo.globalIconPack.iconPack.model.IconResolver
import com.richardluo.globalIconPack.iconPack.model.ResourceOwner
import com.richardluo.globalIconPack.iconPack.model.defaultIconPackConfig
import com.richardluo.globalIconPack.iconPack.useFirstRow
import com.richardluo.globalIconPack.utils.AppPreference
import com.richardluo.globalIconPack.utils.Logger.logE
import com.richardluo.globalIconPack.utils.isInBinderCall
import io.github.libxposed.api.XposedInterface
import java.util.concurrent.Executors

class ShareSource(
  context: Application,
  xposed: XposedInterface,
  pack: String,
  config: IconPackConfig = defaultIconPackConfig,
) : Source, ResourceOwner(context, pack) {
  companion object {
    const val DATABASE_PATH = "/data/misc/${BuildConfig.APPLICATION_ID}/iconPack.db"
  }

  private val iconPackAsFallback = config.iconPackAsFallback

  private val db = context(xposed) {
    IconPackDB(
      context,
      AppPreference.get().getString(AppPref.PATH.key, DATABASE_PATH) ?: DATABASE_PATH,
      SQLiteDatabase.OPEN_READONLY,
    )
  }
  private val prefetchExecutor = Executors.newSingleThreadExecutor { task ->
    Thread(task, "GIP-SharedIcons").apply { isDaemon = true }
  }
  private val lookups = LookupCache(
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

  override fun updateResources() = refreshAfterConfiguration {}

  override fun getResourceGeneration() = resourceGeneration()

  private fun mustDeferQuery() = isInBinderCall() || Looper.myLooper() == Looper.getMainLooper()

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
