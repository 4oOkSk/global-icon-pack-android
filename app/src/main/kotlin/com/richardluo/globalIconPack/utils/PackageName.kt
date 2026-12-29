package com.richardluo.globalIconPack.utils

private val packageNamePattern = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+")

internal fun isAndroidPackageName(value: String) = packageNamePattern.matches(value)
