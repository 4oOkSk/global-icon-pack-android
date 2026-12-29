package com.richardluo.globalIconPack.ui



internal fun shellQuote(value: String): String {
  require('\u0000' !in value) { "Shell arguments cannot contain NUL" }
  return "'${value.replace("'", "'\\''")}'"
}

internal fun sqliteFiles(path: String) = listOf(path, "$path-journal", "$path-wal", "$path-shm")
