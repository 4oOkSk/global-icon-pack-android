package com.richardluo.globalIconPack.iconPack

import android.content.ComponentName
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteDatabaseCorruptException
import java.io.File

interface IconPackStore : AutoCloseable {
  val readableDatabase: SQLiteDatabase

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
      "SELECT entry, pack, id FROM ${iconPackTableName(pack)} WHERE packageName=? AND className=? AND length(entry)>0 LIMIT 1",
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
        "SELECT entry, pack, id, 0 AS fallback FROM ${iconPackTableName(pack)} WHERE packageName=? AND className=? " +
        "UNION ALL " +
        "SELECT entry, pack, id, 1 AS fallback FROM ${iconPackTableName(pack)} WHERE packageName=? AND className='' " +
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
      "SELECT packageName, className, entry, pack, id FROM ${iconPackTableName(pack)} WHERE packageName=? AND length(entry)>0",
      packageNameList,
      parametersPerItem = 1,
    ) {
      add(it)
    }

  companion object {
    internal const val VERSION = 8

    // Never create, repair or migrate a database in a hooked application.
    internal fun openShared(saved: String?): IconPackStore {
      val path = resolveDatabasePath(saved, shared = true)
      val file = File(path)
      require(file.isFile && file.canonicalPath == path) { "Invalid shared database" }
      // The platform's default corruption handler may delete a database even on a read-only open.
      val db = SQLiteDatabase.openDatabase(path, null, SQLiteDatabase.OPEN_READONLY) {
        throw SQLiteDatabaseCorruptException("Corrupt shared icon database")
      }
      try {
        check(db.version == VERSION) { "Shared icon database needs migration" }
        return object : IconPackStore {
          override val readableDatabase = db
          override fun close() = db.close()
        }
      } catch (error: Throwable) {
        db.close()
        throw error
      }
    }
  }
}
