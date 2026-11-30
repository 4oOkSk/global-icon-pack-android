package com.richardluo.globalIconPack.xposed

import com.richardluo.globalIconPack.iconPack.source.LookupResult
import com.richardluo.globalIconPack.iconPack.source.LookupStatus
import com.richardluo.globalIconPack.utils.highByte
import com.richardluo.globalIconPack.utils.withHighByte
import com.richardluo.globalIconPack.xposed.ReplaceIcon.Companion.ANDROID_DEFAULT
import com.richardluo.globalIconPack.xposed.ReplaceIcon.Companion.IN_SC
import com.richardluo.globalIconPack.xposed.ReplaceIcon.Companion.NOT_IN_SC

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
