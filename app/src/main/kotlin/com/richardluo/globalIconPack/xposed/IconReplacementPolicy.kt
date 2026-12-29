package com.richardluo.globalIconPack.xposed

import com.richardluo.globalIconPack.iconPack.source.LookupResult
import com.richardluo.globalIconPack.iconPack.source.LookupStatus
import com.richardluo.globalIconPack.utils.highByte
import com.richardluo.globalIconPack.utils.withHighByte
import com.richardluo.globalIconPack.xposed.ReplaceIcon.Companion.ANDROID_DEFAULT
import com.richardluo.globalIconPack.xposed.ReplaceIcon.Companion.IN_SC
import com.richardluo.globalIconPack.xposed.ReplaceIcon.Companion.NOT_IN_SC
import java.util.IdentityHashMap

/** Components stay distinct; only shared application objects are updated once per batch. */
internal inline fun <T : Any> Sequence<T>.collectIconTargets(
  hasPackage: (T) -> Boolean,
  application: (T) -> T?,
): List<T> {
  val items = ArrayList<T>()
  val seen = IdentityHashMap<T, Unit>()
  for (item in this) {
    if (!hasPackage(item)) continue
    val app = application(item)
    if (item !== app) items.add(item)
    if (app != null && hasPackage(app) && seen.put(app, Unit) == null) items.add(app)
  }
  return items
}

internal fun markedIconId(original: Int, lookup: LookupResult): Int = when (lookup.status) {
  LookupStatus.FOUND -> lookup.id?.withHighByte(IN_SC) ?: original
  LookupStatus.NOT_FOUND ->
    if (original.highByte() == ANDROID_DEFAULT) original.withHighByte(NOT_IN_SC) else original
  LookupStatus.DEFERRED -> original
}

internal fun hasExplicitResolveIcon(
  hasResolvePackage: Boolean,
  icon: Int,
  iconResourceId: Int,
  originalComponentIcon: Int,
  componentIcon: Int,
): Boolean {
  fun differsFromComponent(id: Int) = id != 0 && id != originalComponentIcon && id != componentIcon
  return (hasResolvePackage && iconResourceId != 0) ||
    differsFromComponent(icon) || differsFromComponent(iconResourceId)
}
