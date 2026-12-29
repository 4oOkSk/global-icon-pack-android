package com.richardluo.globalIconPack.iconPack

import android.content.ComponentName
import android.database.sqlite.SQLiteStatement
import com.richardluo.globalIconPack.iconPack.model.IconEntry
import com.richardluo.globalIconPack.iconPack.model.IconEntry.Type
import com.richardluo.globalIconPack.ui.model.IconPack

internal fun packageAndShortcuts(name: String) =
  if (name.endsWith('@')) listOf(name) else listOf(name, "$name@")

internal fun decodeStoredEntry(data: ByteArray, onError: (Exception) -> Unit): IconEntry? =
  try {
    IconEntry.from(data)
  } catch (error: Exception) {
    onError(error)
    null
  }

// Zero retains a name-only mapping. Only a confirmed missing resource is stale.
internal inline fun resolveStoredId(entry: IconEntry, available: Boolean, find: (String) -> Int?): Int? {
  if (!available || entry.type == Type.Calendar) return 0
  val id = find(entry.name) ?: return 0
  return id.takeIf { it != 0 }
}

/** Only a committed batch with at least one successful insert publishes a change. */
internal inline fun editVariantBatch(
  transaction: (onInsert: () -> Unit) -> Unit,
  crossinline markModified: () -> Unit,
  notifyChanged: () -> Unit,
) {
  var changed = false
  transaction {
    if (!changed) markModified()
    changed = true
  }
  if (changed) notifyChanged()
}

internal class VariantWriter(
  private val pack: String,
  private val statement: SQLiteStatement,
  private val onInsert: () -> Unit,
) {
  fun save(cn: ComponentName, entry: IconEntry, source: IconPack): Boolean {
    if (!source.isAvailable) return false
    val id = if (entry.type == Type.Calendar) 0
      else source.drawableIdIfAvailable(entry.name)?.takeIf { it != 0 } ?: return false
    statement.bindString(1, cn.packageName)
    statement.bindString(2, cn.className)
    statement.bindBlob(3, entry.toByteArray())
    statement.bindString(4, if (source.pack == pack) "" else source.pack)
    statement.bindLong(5, id.toLong())
    check(statement.executeInsert() != -1L) { "Could not save icon variant" }
    onInsert()
    return true
  }
}
