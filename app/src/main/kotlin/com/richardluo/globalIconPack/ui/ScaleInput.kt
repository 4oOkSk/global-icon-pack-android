package com.richardluo.globalIconPack.ui

import java.util.Locale

internal fun formatScale(value: Float) = String.format(Locale.US, "%.2f", value)

internal fun parseScale(value: String, range: ClosedFloatingPointRange<Float>) =
  value.replace(',', '.').toFloatOrNull()?.takeIf { it.isFinite() && it in range }
