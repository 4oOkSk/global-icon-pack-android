package com.richardluo.globalIconPack.iconPack

import android.app.Application
import android.content.ComponentName
import android.content.ContentValues
import android.content.pm.PackageManager
import android.database.Cursor
import android.database.MatrixCursor
import android.database.MergeCursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteDatabase.OpenParams
import android.database.sqlite.SQLiteException
import android.os.Build
import android.util.Log
import androidx.compose.ui.util.fastJoinToString
import com.richardluo.globalIconPack.AppPref
import com.richardluo.globalIconPack.get
import com.richardluo.globalIconPack.iconPack.model.FallbackSettings
import com.richardluo.globalIconPack.iconPack.model.IconEntry
import com.richardluo.globalIconPack.iconPack.model.IconEntry.Type
import com.richardluo.globalIconPack.ui.model.IconPack
import com.richardluo.globalIconPack.ui.viewModel.createIconPackCacheWithThemeAware
import com.richardluo.globalIconPack.utils.AppPreference
import com.richardluo.globalIconPack.utils.Logger.TAG
import com.richardluo.globalIconPack.utils.SQLiteOpenHelper
import com.richardluo.globalIconPack.utils.SingletonManager
import com.richardluo.globalIconPack.utils.flowTrigger
import com.richardluo.globalIconPack.utils.getOrPutNullable
import com.richardluo.globalIconPack.utils.tryEmit
import java.io.ByteArrayInputStream
import java.io.DataInputStream
import kotlinx.coroutines.flow.Flow

internal fun isValidIconPackName(pack: String) =
  pack.isNotEmpty() && !pack.startsWith('.') && !pack.endsWith('.') && ".." !in pack &&
    pack.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '_' || it == '.' }

internal fun iconPackTableName(pack: String): String {
  require(isValidIconPackName(pack)) { "Invalid icon pack name" }
  return "\"pack/$pack\""
}

internal fun iconQueryBatchSize(parametersPerItem: Int): Int {
  require(parametersPerItem in 1..900)
  return minOf(500, 900 / parametersPerItem)
}

class IconPackDB(
  private val context: Application,
  path: String = AppPreference.getInApp().get(AppPref.PATH),
  openFlags: Int = SQLiteDatabase.OPEN_READWRITE,
) :
  SQLiteOpenHelper(
    context.createDeviceProtectedStorageContext(),
    path,
    8,
    0,
    OpenParams.Builder().setOpenFlags(openFlags).apply {
      // Android 8.1 defaults to TRUNCATE. Keep a rollback journal for read-only sharing.
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) setJournalMode("DELETE")
    },
  ) {
  val iconsUpdateFlow: Flow<*>
    field = flowTrigger()

  val modifiedUpdateFlow: Flow<*>
    field = flowTrigger()

  init {
    when (openFlags) {
      SQLiteDatabase.OPEN_READONLY ->
        if (!readable()) throw Exception("DB file can not be read: $path")
      else -> if (!writable()) throw Exception("DB file can not be read and write: $path")
    }
  }

  override fun onCreate(db: SQLiteDatabase) = db.ensureTable()

  fun onIconPackChange(iconPack: IconPack, installedPacks: Set<String>) {
    var updated = false
    writeTransaction {
      ensureTable()
      update(installedPacks)
      updated = update(iconPack)
    }
    if (updated) onIconsUpdated(iconPack.pack)
  }

  fun onIconPackChange(iconPack: IconPack) {
    var updated = false
    writeTransaction {
      ensureTable()
      updated = update(iconPack)
    }
    if (updated) onIconsUpdated(iconPack.pack)
  }

  private fun onIconsUpdated(pack: String) {
    Log.i(TAG, "Database: $pack updated")
    iconsUpdateFlow.tryEmit()
  }

  private fun SQLiteDatabase.ensureTable() {
    execSQL(
      "CREATE TABLE IF NOT EXISTS 'iconPack' (pack TEXT PRIMARY KEY NOT NULL, fallback BLOB NOT NULL, updateAt NUMERIC NOT NULL, modified INTEGER NOT NULL DEFAULT FALSE)"
    )
    ensureClearedPackagesTable()
  }

  private fun SQLiteDatabase.ensureClearedPackagesTable() {
    execSQL(
      "CREATE TABLE IF NOT EXISTS iconPackClearedPackage (pack TEXT NOT NULL, packageName TEXT NOT NULL, PRIMARY KEY (pack, packageName))"
    )
  }

  private fun SQLiteDatabase.update(installedPacks: Set<String>) {
    rawQuery("SELECT pack FROM iconPack", null).useMap { it.getString(0) }
      .filterNot { it in installedPacks }
      .forEach { pack ->
        delete("iconPack", "pack=?", arrayOf(pack))
        delete("iconPackClearedPackage", "pack=?", arrayOf(pack))
      }
    packTables().filterNot { it in installedPacks }.forEach { execSQL("DROP TABLE ${pt(it)}") }
  }

  private fun SQLiteDatabase.update(iconPack: IconPack): Boolean {
    val pack = iconPack.pack
    // Update pack
    val packTable = pt(pack)
    // Check update time
    val lastUpdateTime = runCatching {
      context.packageManager.getPackageInfo(pack, 0)
    }
      .getOrNull()
      ?.lastUpdateTime
    if (lastUpdateTime == null) {
      Log.i(TAG, "can not get lastUpdateTime for $pack")
      return false
    }
    // Is modified
    val modified =
      rawQuery("select DISTINCT updateAt, modified from iconPack where pack=?", arrayOf(pack))
        .useFirstRow {
          if (lastUpdateTime < it.getLong(0)) return false
          it.getInt(1) != 0
        } == true
    // Create tables
    execSQL(
      "CREATE TABLE IF NOT EXISTS $packTable (packageName TEXT NOT NULL, className TEXT NOT NULL, entry BLOB NOT NULL, pack TEXT NOT NULL DEFAULT '', id INTEGER NOT NULL DEFAULT 0)"
    )
    execSQL(
      "CREATE UNIQUE INDEX IF NOT EXISTS '${pack}_componentName' ON $packTable (packageName, className)"
    )
    execSQL("CREATE INDEX IF NOT EXISTS '${pack}_packageName' ON $packTable (packageName)")
    if (!modified) delete(packTable, "length(entry)>0", null)
    // Insert icons
    val clearedPackages = rawQuery(
      "SELECT packageName FROM iconPackClearedPackage WHERE pack=?",
      arrayOf(pack),
    ).useMap { it.getString(0) }.toSet()
    insertIcons(this, pack, iconPack.iconEntryMap.asIterable(), clearedPackages)
    // Update id
    updateIconId(this, iconPack)
    // Insert fallback
    insertFallbackSettings(this, pack, FallbackSettings(iconPack.info))
    return true
  }

  fun getFallbackSettings(pack: String) =
    readableDatabase.query(
      "iconPack",
      arrayOf("fallback"),
      "pack=?",
      arrayOf(pack),
      null,
      null,
      null,
      "1",
    )

  fun isKnownPack(pack: String): Boolean = isValidIconPackName(pack) &&
    readableDatabase.rawQuery("SELECT 1 FROM iconPack WHERE pack=?", arrayOf(pack))
      .useFirstRow { true } == true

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
      db.insert(
        "iconPack",
        null,
        ContentValues().apply {
          put("pack", pack)
          put("fallback", fs.toByteArray())
          put("updateAt", System.currentTimeMillis())
        },
      )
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

  fun isPackModified(pack: String) =
    readableDatabase
      .query("iconPack", arrayOf("modified"), "pack=?", arrayOf(pack), null, null, null, "1")
      .useFirstRow { it.getInt(0) != 0 } == true

  enum class GetIconCol {
    Index,
    Entry,
    Pack,
    Id,
    Fallback,
  }

  private fun getIconExact(pack: String, cnList: List<ComponentName>) =
    readableDatabase.rawQueryList(
      "SELECT entry, pack, id FROM ${pt(pack)} WHERE packageName=? AND className=? AND length(entry)>0 LIMIT 1",
      cnList,
      parametersPerItem = 2,
    ) {
      add(it.packageName)
      add(it.className)
    }

  private fun getIconFallback(pack: String, cnList: List<ComponentName>) =
    readableDatabase.rawQueryList(
      // Filter after choosing the exact row so a tombstone also suppresses package fallback.
      "SELECT * FROM ( " +
        "SELECT entry, pack, id, 0 AS fallback FROM ${pt(pack)} WHERE packageName=? AND className=? " +
        "UNION ALL " +
        "SELECT entry, pack, id, 1 AS fallback FROM ${pt(pack)} WHERE packageName=? AND className='' " +
        "ORDER BY fallback LIMIT 1) WHERE length(entry)>0",
      cnList,
      parametersPerItem = 3,
    ) {
      add(it.packageName)
      add(it.className)
      add(it.packageName)
    }

  fun getIcon(pack: String, cnList: List<ComponentName>, fallback: Boolean = false) =
    if (fallback) getIconFallback(pack, cnList) else getIconExact(pack, cnList)

  enum class GetAllIconsCol {
    Index,
    PackageName,
    ClassName,
    Entry,
    Pack,
    Id,
  }

  fun getAllIcons(pack: String, packageNameList: List<String>) =
    readableDatabase.rawQueryList(
      "SELECT packageName, className, entry, pack, id FROM ${pt(pack)} WHERE packageName=? AND length(entry)>0",
      packageNameList,
      parametersPerItem = 1,
    ) {
      add(it)
    }

  private fun insertIcons(
    db: SQLiteDatabase,
    pack: String,
    icons: Iterable<Map.Entry<ComponentName, IconEntry>>,
    clearedPackages: Set<String> = emptySet(),
  ) {
    db.compileStatement(
      "INSERT OR IGNORE INTO ${pt(pack)} (packageName, className, entry) VALUES(?, ?, ?)"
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

  private fun getId(type: Type, name: String, iconPack: IconPack): Int? {
    return iconPack
      .getDrawableId(
        when (type) {
          Type.Normal,
          Type.Clock -> name
          else -> return 0
        }
      )
      .takeIf { it != 0 }
  }

  private fun updateIconId(db: SQLiteDatabase, iconPack: IconPack, packageName: String? = null) {
    val iconPackCache = SingletonManager.get { createIconPackCacheWithThemeAware(context) }.value
    val packTable = pt(iconPack.pack)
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
          val id = if (entryPack == null) 0 else DataInputStream(ByteArrayInputStream(c.getBlob(1))).use {
            getId(Type.entries[it.readByte().toInt()], it.readUTF(), entryPack)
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

  fun insertOrUpdateIcon(
    pack: String,
    cn: ComponentName,
    entry: IconEntry,
    entryIconPack: IconPack,
  ) {
    val entryPack = entryIconPack.pack
    val packTable = pt(pack)
    val id = getId(entry.type, entry.name, entryIconPack) ?: return
    writeTransaction {
      val rowId = insertWithOnConflict(
        packTable,
        null,
        ContentValues().apply {
          put("packageName", cn.packageName)
          put("className", cn.className)
          put("entry", entry.toByteArray())
          put("pack", if (entryPack == pack) "" else entryPack)
          put("id", id)
        },
        SQLiteDatabase.CONFLICT_REPLACE,
      )
      check(rowId != -1L) { "Could not save icon variant" }
      setModified(pack, true)
    }
    iconsUpdateFlow.tryEmit()
    modifiedUpdateFlow.tryEmit()
  }

  fun deleteIcon(pack: String, cn: ComponentName) {
    writeTransaction {
      val tombstone = ContentValues().apply {
        put("packageName", cn.packageName)
        put("className", cn.className)
        put("entry", ByteArray(0))
      }
      val rowId = insertWithOnConflict(pt(pack), null, tombstone, SQLiteDatabase.CONFLICT_REPLACE)
      check(rowId != -1L) { "Could not save original icon selection" }
      setModified(pack, true)
    }
    iconsUpdateFlow.tryEmit()
    modifiedUpdateFlow.tryEmit()
  }

  fun restorePack(iconPack: IconPack) {
    writeTransaction {
      val pack = iconPack.pack
      ensureClearedPackagesTable()
      delete("iconPackClearedPackage", "pack=?", arrayOf(pack))
      delete(pt(pack), null, null)
      insertIcons(this, pack, iconPack.iconEntryMap.asIterable())
      updateIconId(this, iconPack)
      setModified(pack, false)
    }
    iconsUpdateFlow.tryEmit()
    modifiedUpdateFlow.tryEmit()
  }

  fun restorePackForPackage(iconPack: IconPack, packageName: String) {
    writeTransaction {
      val pack = iconPack.pack
      ensureClearedPackagesTable()
      delete("iconPackClearedPackage", "pack=? AND packageName=?", arrayOf(pack, packageName))
      delete(pt(pack), "packageName=?", arrayOf(packageName))
      insertIcons(
        this,
        pack,
        iconPack.iconEntryMap.filter { it.key.packageName == packageName }.asIterable(),
      )
      updateIconId(this, iconPack, packageName)
    }
    iconsUpdateFlow.tryEmit()
  }

  fun clearPackage(iconPack: IconPack, packageName: String) {
    val pack = iconPack.pack
    val packages = if (packageName.endsWith('@')) listOf(packageName) else
      listOf(packageName, "$packageName@")
    writeTransaction {
      ensureClearedPackagesTable()
      for (name in packages) {
        execSQL("INSERT OR IGNORE INTO iconPackClearedPackage (pack, packageName) VALUES(?, ?)", arrayOf(pack, name))
        delete(pt(pack), "packageName=?", arrayOf(name))
      }
      setModified(pack, true)
    }
    iconsUpdateFlow.tryEmit()
    modifiedUpdateFlow.tryEmit()
  }

  inline fun transaction(crossinline block: IconPackDB.() -> Unit) = writeTransaction {
    block()
  }

  @PublishedApi
  internal inline fun writeTransaction(crossinline block: SQLiteDatabase.() -> Unit) =
    // The database can be moved between storage locations while the app is running.
    synchronized(this) { writableDatabase.transaction { block() } }

  private fun pt(pack: String) = iconPackTableName(pack)

  private fun SQLiteDatabase.packTables(): List<String> =
    rawQuery("SELECT name FROM sqlite_master WHERE type='table' AND name GLOB ?", arrayOf("pack/*"))
      .useMap { it.getString(0).removePrefix("pack/") }
      .filter(::isValidIconPackName)

  private inline fun installedIconPack(load: () -> IconPack): IconPack? = try {
    load()
  } catch (error: PackageManager.NameNotFoundException) {
    Log.w(TAG, "Icon pack resources are unavailable", error)
    null
  }

  override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
    if (oldVersion < 7) {
      val error = SQLiteException("Icon pack database version $oldVersion is incompatible. Version 7 or newer is required.")
      Log.e(TAG, "Icon pack database upgrade failed", error)
      throw error
    } else if (oldVersion < 8) {
      val iconPackCache = SingletonManager.get { createIconPackCacheWithThemeAware(context) }.value
      db.packTables().forEach { pack ->
        db.execSQL("ALTER TABLE ${pt(pack)} ADD COLUMN id INTEGER NOT NULL DEFAULT 0")
        installedIconPack { iconPackCache[pack] }?.let { updateIconId(db, it) }
      }
    }
  }
}

inline fun SQLiteDatabase.transaction(crossinline block: SQLiteDatabase.() -> Unit) {
  beginTransaction()
  try {
    block()
    setTransactionSuccessful()
  } catch (e: Exception) {
    Log.e(TAG, "", e)
    throw e
  } finally {
    endTransaction()
  }
}

private fun <T> SQLiteDatabase.rawQueryList(
  singleSql: String,
  argList: List<T>,
  parametersPerItem: Int,
  indexColumn: String = "index",
  expandArg: MutableList<String>.(T) -> Unit,
): Cursor {
  if (indexColumn.isEmpty()) throw Exception("Empty index column name!")
  if (argList.isEmpty()) return MatrixCursor(arrayOf())
  var index = 0
  val cursors = mutableListOf<Cursor>()
  try {
    for (batch in argList.chunked(iconQueryBatchSize(parametersPerItem))) {
      val sql =
        batch.fastJoinToString(" UNION ALL ") {
          "SELECT ${index++} AS '$indexColumn', * FROM ($singleSql)"
        }
      val args = buildList { for (item in batch) expandArg(item) }
      check(args.size == batch.size * parametersPerItem)
      cursors.add(rawQuery(sql, args.toTypedArray()))
    }
    return MergeCursor(cursors.toTypedArray())
  } catch (error: Exception) {
    cursors.forEach { it.close() }
    throw error
  }
}

inline fun <reified T : Enum<T>> getAsColumnArray() =
  T::class.java.enumConstants!!.let { entries -> Array(entries.size) { entries[it].name } }

fun Cursor.getBlob(enum: Enum<*>): ByteArray = getBlob(enum.ordinal)

fun Cursor.getLong(enum: Enum<*>): Long = getLong(enum.ordinal)

fun Cursor.getString(enum: Enum<*>): String = getString(enum.ordinal)

fun Cursor.getInt(enum: Enum<*>): Int = getInt(enum.ordinal)

inline fun <T> Cursor.useFirstRow(block: (Cursor) -> T) = use {
  if (moveToFirst()) block(this) else null
}

inline fun Cursor.useEachRow(block: (Cursor) -> Unit) = use {
  if (moveToFirst())
    do {
      block(this)
    } while (moveToNext())
}

inline fun <T> Cursor.useMap(block: (Cursor) -> T): List<T> = use {
  buildList {
    if (moveToFirst()) {
      do {
        add(block(this@useMap))
      } while (moveToNext())
    }
  }
}

inline fun <reified T> Cursor.useMapToArray(
  size: Int,
  indexColumn: Int = 0,
  block: (Int, Cursor) -> T,
) =
  arrayOfNulls<T?>(size).apply {
    useEachRow {
      val id = it.getInt(indexColumn)
      set(id, block(id, it))
    }
  }

inline fun <reified T> Cursor.useMapToArray(
  size: Int,
  indexEnum: Enum<*>,
  block: (Int, Cursor) -> T,
) = useMapToArray(size, indexEnum.ordinal, block)
