package com.richardluo.globalIconPack.iconPack

import com.richardluo.globalIconPack.AppPref
import com.richardluo.globalIconPack.BuildConfig
import com.richardluo.globalIconPack.MODE_SHARE
import com.richardluo.globalIconPack.Pref
import com.richardluo.globalIconPack.get
import com.richardluo.globalIconPack.utils.AppPreference
import com.richardluo.globalIconPack.utils.Logger.logE
import com.richardluo.globalIconPack.utils.WorldPreference
import com.richardluo.globalIconPack.utils.isAndroidPackageName
import java.io.File

private val databaseFileNamePattern = Regex("[A-Za-z0-9_][A-Za-z0-9_.-]*")

internal fun sharedDatabasePath(path: String, applicationId: String): String? {
  if ('\u0000' in path || !isAndroidPackageName(applicationId)) return null
  val directory = File("/data/misc/$applicationId")
  val file = File(path)
  if (!file.isAbsolute || file.path != path || file.parentFile != directory ||
    !databaseFileNamePattern.matches(file.name))
    return null
  return file.toPath().normalize().takeIf { it.parent == directory.toPath() }?.toString()
}

internal fun resolveDatabasePath(
  saved: String?,
  shared: Boolean,
  applicationId: String = BuildConfig.APPLICATION_ID,
  onInvalid: () -> Unit = { logE("Ignoring invalid saved database path") },
): String {
  require(isAndroidPackageName(applicationId))
  val default = AppPref.PATH.def
  if (shared) {
    if (saved != null) sharedDatabasePath(saved, applicationId)?.let { return it }
    if (saved != null && saved != default) onInvalid()
    return "/data/misc/$applicationId/$default"
  }
  if (saved != null && saved != default) onInvalid()
  return default
}

internal fun appDatabasePath(): String {
  val shared = WorldPreference.getInApp().get(Pref.MODE) == MODE_SHARE
  val saved = AppPreference.getInApp().get(AppPref.PATH)
  val path = resolveDatabasePath(saved, shared)
  if (!shared) return path
  // Migration opens the private copy first if the target still needs root setup.
  val file = File(path)
  return if (file.isFile && file.canRead() && file.canWrite() &&
    file.canonicalPath == path) path else AppPref.PATH.def
}
