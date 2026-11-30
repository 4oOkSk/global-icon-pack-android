package com.richardluo.globalIconPack.utils

internal fun safeIconScale(scale: Float): Float =
  if (scale.isFinite() && scale > 0f) scale.coerceIn(0.05f, 4f) else 1f

internal fun safeIconBitmapSize(size: Int): Int = size.coerceIn(1, 1_024)
