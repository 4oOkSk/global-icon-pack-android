package com.richardluo.globalIconPack.iconPack

import android.app.Application
import android.content.ComponentName
import android.content.ContentValues
import android.content.pm.PackageManager
import android.database.sqlite.SQLiteDatabase
import android.util.Log
import com.richardluo.globalIconPack.iconPack.model.FallbackSettings
import com.richardluo.globalIconPack.iconPack.model.IconEntry
import com.richardluo.globalIconPack.iconPack.source.IconPackInfo
import com.richardluo.globalIconPack.ui.model.IconPack
import com.richardluo.globalIconPack.ui.viewModel.createIconPackCacheWithThemeAware
import com.richardluo.globalIconPack.utils.Logger.TAG
import com.richardluo.globalIconPack.utils.SingletonManager
import com.richardluo.globalIconPack.utils.getOrPutNullable

internal fun SQLiteDatabase.ensureTable() {
  execSQL(
    "CREATE TABLE IF NOT EXISTS 'iconPack' (pack TEXT PRIMARY KEY NOT NULL, fallback BLOB NOT NULL, updateAt NUMERIC NOT NULL, modified INTEGER NOT NULL DEFAULT FALSE)"
  )
  ensureClearedPackagesTable()
}

internal fun SQLiteDatabase.ensureClearedPackagesTable() {
  execSQL(
    "CREATE TABLE IF NOT EXISTS iconPackClearedPackage (pack TEXT NOT NULL, packageName TEXT NOT NULL, PRIMARY KEY (pack, packageName))"
  )
}

internal fun SQLiteDatabase.removeUninstalledPacks(installedPacks: Set<String>) {
  rawQuery("SELECT pack FROM iconPack", null).useMap { it.getString(0) }
    .filterNot { it in installedPacks }
    .forEach { pack ->
      delete("iconPack", "pack=?", arrayOf(pack))
      delete("iconPackClearedPackage", "pack=?", arrayOf(pack))
    }
  packTables().filterNot { it in installedPacks }.forEach { execSQL("DROP TABLE ${iconPackTableName(it)}") }
}

internal fun SQLiteDatabase.updatePack(context: Application, iconPack: IconPack): Boolean {
  val pack = iconPack.pack
  val packTable = iconPackTableName(pack)
  val lastUpdateTime = runCatching {
    context.packageManager.getPackageInfo(pack, 0)
  }
    .getOrNull()
    ?.lastUpdateTime
  if (lastUpdateTime == null) {
    Log.i(TAG, "can not get lastUpdateTime for $pack")
    return false
  }
  val modified =
    rawQuery("select DISTINCT updateAt, modified from iconPack where pack=?", arrayOf(pack))
      .useFirstRow {
        if (lastUpdateTime < it.getLong(0)) return false
        it.getInt(1) != 0
      } == true
  val info = iconPack.requirePersistable()
  execSQL(
    "CREATE TABLE IF NOT EXISTS $packTable (packageName TEXT NOT NULL, className TEXT NOT NULL, entry BLOB NOT NULL, pack TEXT NOT NULL DEFAULT '', id INTEGER NOT NULL DEFAULT 0)"
  )
  execSQL(
    "CREATE UNIQUE INDEX IF NOT EXISTS '${pack}_componentName' ON $packTable (packageName, className)"
  )
  execSQL("CREATE INDEX IF NOT EXISTS '${pack}_packageName' ON $packTable (packageName)")
  if (!modified) delete(packTable, "length(entry)>0", null)
  val clearedPackages = rawQuery(
    "SELECT packageName FROM iconPackClearedPackage WHERE pack=?",
    arrayOf(pack),
  ).useMap { it.getString(0) }.toSet()
  insertIcons(this, pack, info.iconEntryMap.asIterable(), clearedPackages)
  updateIconId(context, this, iconPack)
  insertFallbackSettings(this, pack, FallbackSettings(info))
  return true
}

private fun insertFallbackSettings(db: SQLiteDatabase, pack: String, fs: FallbackSettings) {
  if (
    db.query("iconPack", null, "pack=?", arrayOf(pack), null, null, null, "1").use {
      it.count > 0
    }
  )
    db.update(
      "iconPack",
      ContentValues().apply {
        put("fallback", fs.toByteArray())
        put("updateAt", System.currentTimeMillis())
      },
      "pack=?",
      arrayOf(pack),
    )
  else
    db.insertOrThrow(
      "iconPack",
      null,
      ContentValues().apply {
        put("pack", pack)
        put("fallback", fs.toByteArray())
        put("updateAt", System.currentTimeMillis())
      },
    )
}

internal fun insertIcons(
  db: SQLiteDatabase,
  pack: String,
  icons: Iterable<Map.Entry<ComponentName, IconEntry>>,
  clearedPackages: Set<String> = emptySet(),
) {
  db.compileStatement(
    "INSERT OR IGNORE INTO ${iconPackTableName(pack)} (packageName, className, entry) VALUES(?, ?, ?)"
  ).use { insertIcon ->
    for (icon in icons) {
      val cn = icon.key
      if (cn.packageName in clearedPackages) continue
      insertIcon.bindString(1, cn.packageName)
      insertIcon.bindString(2, cn.className)
      insertIcon.bindBlob(3, icon.value.toByteArray())
      insertIcon.execute()
    }
  }
}

internal fun updateIconId(
  context: Application,
  db: SQLiteDatabase,
  iconPack: IconPack,
  packageName: String? = null,
) {
  val iconPackCache = SingletonManager.get { createIconPackCacheWithThemeAware(context) }.value
  val packTable = iconPackTableName(iconPack.pack)
  val staleRowIds = mutableListOf<Long>()
  val entryPacks = mutableMapOf<String, IconPack?>("" to iconPack)
  db.compileStatement("UPDATE $packTable SET id=? WHERE ROWID=?").use { updateId ->
    db
      .query(
        packTable,
        arrayOf("ROWID", "entry", "pack"),
        if (packageName == null) "length(entry)>0" else "packageName=? AND length(entry)>0",
        packageName?.let { arrayOf(it) },
        null,
        null,
        null,
      )
      .useEachRow { c ->
        val rowId = c.getLong(0)
        val entryPackName = c.getString(2)
        val entryPack = entryPacks.getOrPutNullable(entryPackName) {
          installedIconPack { iconPackCache[entryPackName] }
        }
        // Keep variants from a temporarily unavailable pack and resolve by name when it returns.
        val entry = decodeStoredEntry(c.getBlob(1)) { error ->
          Log.w(TAG, "Skipping corrupt icon entry at row $rowId", error)
        } ?: return@useEachRow
        val id = resolveStoredId(entry, entryPack?.isAvailable == true) {
          entryPack?.drawableIdIfAvailable(it)
        }
        if (id == null) {
          // Deleting during iteration would shrink the result set on the next CursorWindow fill.
          staleRowIds.add(rowId)
        } else {
          updateId.bindLong(1, id.toLong())
          updateId.bindLong(2, rowId)
          updateId.execute()
        }
      }
  }
  if (staleRowIds.isNotEmpty()) {
    db.compileStatement("DELETE FROM $packTable WHERE ROWID=?").use { deleteId ->
      for (rowId in staleRowIds) {
        deleteId.bindLong(1, rowId)
        deleteId.execute()
      }
    }
  }
}

internal fun SQLiteDatabase.packTables(): List<String> =
  rawQuery("SELECT name FROM sqlite_master WHERE type='table' AND name GLOB ?", arrayOf("pack/*"))
    .useMap { it.getString(0).removePrefix("pack/") }
    .filter(::isValidIconPackName)

internal inline fun installedIconPack(load: () -> IconPack): IconPack? = try {
  load().takeIf { it.isAvailable }
} catch (error: PackageManager.NameNotFoundException) {
  Log.w(TAG, "Icon pack resources are unavailable", error)
  null
}

internal fun IconPack.requirePersistable(): IconPackInfo = info.also {
  checkPersistable(isAvailable, it.failure)
}

internal fun checkPersistable(available: Boolean, failure: Exception?) {
  check(available) { "The base icon pack is unavailable" }
  if (failure != null) throw IllegalStateException("Unable to read appfilter.xml", failure)
}
