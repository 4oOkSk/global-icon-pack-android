package com.richardluo.globalIconPack.iconPack.source

import android.content.ComponentName
import android.graphics.drawable.Drawable
import com.richardluo.globalIconPack.iconPack.model.IconEntry
import io.github.libxposed.api.XposedInterface

class EmptySource : Source {
  override fun lookupId(cn: ComponentName) = LookupResult.NotFound

  override fun getIconEntry(id: Int): IconEntry? = null

  context(xposed: XposedInterface)
  override fun getIconNotAdaptive(
    entry: IconEntry,
    iconDpi: Int,
  ): Drawable? = null

  context(xposed: XposedInterface)
  override fun genIconFrom(baseIcon: Drawable): Drawable = baseIcon

  context(xposed: XposedInterface)
  override fun maskIconFrom(baseIcon: Drawable): Drawable = baseIcon
}
