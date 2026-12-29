package com.richardluo.globalIconPack.iconPack

import android.app.Application
import android.content.ComponentName
import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteDatabase.OpenParams
import android.database.sqlite.SQLiteException
import android.os.Build
import android.util.Log
import com.richardluo.globalIconPack.ui.model.IconPack
import com.richardluo.globalIconPack.ui.viewModel.createIconPackCacheWithThemeAware
import com.richardluo.globalIconPack.utils.Logger.TAG
import com.richardluo.globalIconPack.utils.SQLiteOpenHelper
import com.richardluo.globalIconPack.utils.SingletonManager
import com.richardluo.globalIconPack.utils.flowTrigger
import com.richardluo.globalIconPack.utils.tryEmit
import kotlinx.coroutines.flow.Flow

class IconPackDB(
  private val context: Application,
) : SQLiteOpenHelper(
    context.createDeviceProtectedStorageContext(),
    appDatabasePath(),
    IconPackStore.VERSION,
    OpenParams.Builder().setOpenFlags(SQLiteDatabase.OPEN_READWRITE).apply {
      // Android 8.1 defaults to TRUNCATE. Keep a rollback journal for read-only sharing.
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) setJournalMode("DELETE")
    },
  ), IconPackStore {
  val iconsUpdateFlow: Flow<*>
    field = flowTrigger()

  val modifiedUpdateFlow: Flow<*>
    field = flowTrigger()

  init {
    check(writable()) { "Icon database is not writable" }
  }

  override fun onCreate(db: SQLiteDatabase) = db.ensureTable()

  fun onIconPackChange(iconPack: IconPack, installedPacks: Set<String>? = null) {
    if (!iconPack.isAvailable) {
      Log.w(TAG, "Skipping unavailable base icon pack ${iconPack.pack}")
      return
    }
    val updated = writeTransaction {
      ensureTable()
      if (installedPacks != null) removeUninstalledPacks(installedPacks)
      updatePack(context, iconPack)
    }
    if (updated) onIconsUpdated(iconPack.pack)
  }

  private fun onIconsUpdated(pack: String) {
    Log.i(TAG, "Database: $pack updated")
    iconsUpdateFlow.tryEmit()
  }

  fun setPackModified(pack: String, modified: Boolean = true) {
    writeTransaction { setModified(pack, modified) }
    modifiedUpdateFlow.tryEmit()
  }

  private fun SQLiteDatabase.setModified(pack: String, modified: Boolean) {
    update(
      "iconPack",
      ContentValues().apply { put("modified", modified) },
      "pack=?",
      arrayOf(pack),
    )
  }

  internal fun editVariants(pack: String, block: VariantWriter.() -> Unit) = editVariantBatch(
    transaction = { onInsert ->
      writeTransaction {
        compileStatement(
          "INSERT OR REPLACE INTO ${iconPackTableName(pack)} (packageName, className, entry, pack, id) VALUES(?, ?, ?, ?, ?)"
        ).use { statement -> VariantWriter(pack, statement, onInsert).block() }
      }
    },
    markModified = { writableDatabase.setModified(pack, true) },
    notifyChanged = ::notifyVariantsChanged,
  )

  fun deleteIcon(pack: String, cn: ComponentName) {
    writeTransaction {
      val tombstone = ContentValues().apply {
        put("packageName", cn.packageName)
        put("className", cn.className)
        put("entry", ByteArray(0))
      }
      val rowId = insertWithOnConflict(iconPackTableName(pack), null, tombstone, SQLiteDatabase.CONFLICT_REPLACE)
      check(rowId != -1L) { "Could not save original icon selection" }
      setModified(pack, true)
    }
    notifyVariantsChanged()
  }

  fun restorePack(iconPack: IconPack) {
    val info = iconPack.requirePersistable()
    writeTransaction {
      val pack = iconPack.pack
      ensureClearedPackagesTable()
      delete("iconPackClearedPackage", "pack=?", arrayOf(pack))
      delete(iconPackTableName(pack), null, null)
      insertIcons(this, pack, info.iconEntryMap.asIterable())
      updateIconId(context, this, iconPack)
      setModified(pack, false)
    }
    notifyVariantsChanged()
  }

  fun restorePackForPackage(iconPack: IconPack, packageName: String) {
    val info = iconPack.requirePersistable()
    val pack = iconPack.pack
    writeTransaction {
      ensureClearedPackagesTable()
      for (name in packageAndShortcuts(packageName)) {
        delete("iconPackClearedPackage", "pack=? AND packageName=?", arrayOf(pack, name))
        delete(iconPackTableName(pack), "packageName=?", arrayOf(name))
        val entries = info.iconEntryMap.entries.filter { it.key.packageName == name }
        insertIcons(this, pack, entries)
        updateIconId(context, this, iconPack, name)
      }
    }
    iconsUpdateFlow.tryEmit()
  }

  fun clearPackage(iconPack: IconPack, packageName: String) {
    val pack = iconPack.pack
    val packages = packageAndShortcuts(packageName)
    writeTransaction {
      ensureClearedPackagesTable()
      for (name in packages) {
        execSQL("INSERT OR IGNORE INTO iconPackClearedPackage (pack, packageName) VALUES(?, ?)", arrayOf(pack, name))
        delete(iconPackTableName(pack), "packageName=?", arrayOf(name))
      }
      setModified(pack, true)
    }
    notifyVariantsChanged()
  }

  private fun notifyVariantsChanged() {
    iconsUpdateFlow.tryEmit()
    modifiedUpdateFlow.tryEmit()
  }

  private inline fun <T> writeTransaction(crossinline block: SQLiteDatabase.() -> T): T =
    // The database can be moved between storage locations while the app is running.
    synchronized(this) { writableDatabase.transaction { block() } }

  override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
    if (oldVersion < 7) {
      val error = SQLiteException("Icon pack database version $oldVersion is incompatible. Version 7 or newer is required.")
      Log.e(TAG, "Icon pack database upgrade failed", error)
      throw error
    } else if (oldVersion < 8) {
      val iconPackCache = SingletonManager.get { createIconPackCacheWithThemeAware(context) }.value
      db.packTables().forEach { pack ->
        db.execSQL("ALTER TABLE ${iconPackTableName(pack)} ADD COLUMN id INTEGER NOT NULL DEFAULT 0")
        installedIconPack { iconPackCache[pack] }?.let { updateIconId(context, db, it) }
      }
    }
  }
}
