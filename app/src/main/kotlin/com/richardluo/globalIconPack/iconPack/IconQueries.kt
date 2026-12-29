package com.richardluo.globalIconPack.iconPack

import android.database.Cursor
import android.database.MatrixCursor
import android.database.MergeCursor
import android.database.sqlite.SQLiteDatabase
import android.util.Log
import com.richardluo.globalIconPack.utils.Logger.TAG
import com.richardluo.globalIconPack.utils.isAndroidPackageName

internal fun isValidIconPackName(pack: String) = pack == "android" || isAndroidPackageName(pack)

internal fun iconPackTableName(pack: String): String {
  require(isValidIconPackName(pack)) { "Invalid icon pack name" }
  return "\"pack/$pack\""
}

internal fun iconQueryBatchSize(parametersPerItem: Int): Int {
  require(parametersPerItem in 1..900)
  return minOf(500, 900 / parametersPerItem)
}

internal inline fun <T> SQLiteDatabase.transaction(crossinline block: SQLiteDatabase.() -> T): T {
  beginTransaction()
  try {
    val result = block()
    setTransactionSuccessful()
    return result
  } catch (e: Exception) {
    Log.e(TAG, "", e)
    throw e
  } finally {
    endTransaction()
  }
}

internal fun <T> SQLiteDatabase.rawQueryList(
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
        batch.joinToString(" UNION ALL ") {
          "SELECT ${index++} AS '$indexColumn', * FROM ($singleSql)"
        }
      val args = buildList { for (item in batch) expandArg(item) }
      check(args.size == batch.size * parametersPerItem)
      cursors.add(rawQuery(sql, args.toTypedArray()))
    }
    return if (cursors.size == 1) cursors.single() else MergeCursor(cursors.toTypedArray())
  } catch (error: Exception) {
    cursors.forEach { it.close() }
    throw error
  }
}

fun Cursor.getBlob(enum: Enum<*>): ByteArray = getBlob(enum.ordinal)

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
