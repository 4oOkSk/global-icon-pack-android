package com.richardluo.globalIconPack.iconPack.model

import android.database.Cursor
import android.graphics.drawable.Drawable
import com.richardluo.globalIconPack.iconPack.IconPackStore
import com.richardluo.globalIconPack.iconPack.getBlob
import com.richardluo.globalIconPack.iconPack.getInt
import com.richardluo.globalIconPack.iconPack.getString

class IconResolver(val entry: IconEntry, private val id: Int, private val pack: String) :
  IconEntry by entry {
  override fun equals(other: Any?) = entry == other
  override fun hashCode() = entry.hashCode()

  internal fun resolve(getIcon: (String, String, Int) -> Drawable?): Drawable? =
    entry.getIcon { getIcon(pack, it, id) }

  companion object {
    fun from(c: Cursor): IconResolver {
      val entry = IconEntry.from(c.getBlob(IconPackStore.GetIconCol.Entry))
      val pack = c.getString(IconPackStore.GetIconCol.Pack)
      val id = c.getInt(IconPackStore.GetIconCol.Id)
      return IconResolver(entry, id, pack)
    }
  }
}
