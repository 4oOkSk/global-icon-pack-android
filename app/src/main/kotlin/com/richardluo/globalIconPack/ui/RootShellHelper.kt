package com.richardluo.globalIconPack.ui

import java.io.File

private val packageNamePattern = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+")
private val databaseFileNamePattern = Regex("[A-Za-z0-9_][A-Za-z0-9_.-]*")

internal fun isAndroidPackageName(value: String) = packageNamePattern.matches(value)

internal fun shellQuote(value: String): String {
  require('\u0000' !in value) { "Shell arguments cannot contain NUL" }
  return "'${value.replace("'", "'\\''")}'"
}

internal fun sharedDatabasePath(path: String, applicationId: String): String? {
  if (!isAndroidPackageName(applicationId)) return null
  val directory = File("/data/misc/$applicationId")
  val file = File(path)
  if (!file.isAbsolute || file.path != path || file.parentFile != directory ||
    !databaseFileNamePattern.matches(file.name))
    return null
  return file.toPath().normalize().takeIf { it.parent == directory.toPath() }?.toString()
}

internal fun sqliteFiles(path: String) = listOf(path, "$path-journal", "$path-wal", "$path-shm")
