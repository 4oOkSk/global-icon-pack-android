package com.richardluo.globalIconPack.ui.viewModel

import android.app.Application
import android.content.ComponentName
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Process
import android.system.Os
import android.system.OsConstants
import androidx.core.content.edit
import androidx.lifecycle.viewModelScope
import com.richardluo.globalIconPack.AppPref
import com.richardluo.globalIconPack.BuildConfig
import com.richardluo.globalIconPack.MODE_PROVIDER
import com.richardluo.globalIconPack.MODE_SHARE
import com.richardluo.globalIconPack.Pref
import com.richardluo.globalIconPack.R
import com.richardluo.globalIconPack.get
import com.richardluo.globalIconPack.iconPack.BootReceiver
import com.richardluo.globalIconPack.iconPack.IconPackDB
import com.richardluo.globalIconPack.iconPack.IconPackUpdateReceiver
import com.richardluo.globalIconPack.iconPack.KeepAliveService
import com.richardluo.globalIconPack.iconPack.source.ShareSource
import com.richardluo.globalIconPack.ui.repo.IconPackApps
import com.richardluo.globalIconPack.ui.repo.XposedServiceRepo
import com.richardluo.globalIconPack.ui.sharedDatabasePath
import com.richardluo.globalIconPack.ui.shellQuote
import com.richardluo.globalIconPack.ui.sqliteFiles
import com.richardluo.globalIconPack.utils.AppPreference
import com.richardluo.globalIconPack.utils.ContextVM
import com.richardluo.globalIconPack.utils.ILoadable
import com.richardluo.globalIconPack.utils.Loadable
import com.richardluo.globalIconPack.utils.Logger
import com.richardluo.globalIconPack.utils.MapPreferences
import com.richardluo.globalIconPack.utils.SingletonManager.get
import com.richardluo.globalIconPack.utils.WorldPreference
import com.richardluo.globalIconPack.utils.preferences
import com.richardluo.globalIconPack.utils.runCatchingToast
import com.richardluo.globalIconPack.utils.throwOnFail
import com.topjohnwu.superuser.Shell
import java.io.File
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.StandardOpenOption.WRITE
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.zhanghai.compose.preference.Preferences

class MainVM(context: Application) : ContextVM(context), ILoadable by Loadable() {
  private val iconPackDB by get {
    val savedPath = AppPreference.getInApp().get(AppPref.PATH)
    val path = validatedSharePath(savedPath)
    IconPackDB(context, path?.takeIf { File(it).canRead() && File(it).canWrite() } ?: AppPref.PATH.def)
  }
  private val privateDatabaseFile by lazy {
    context.createDeviceProtectedStorageContext().getDatabasePath(AppPref.PATH.def)
  }
  // Hold a strong reference to icon pack cache so it never gets recycled before MainVM is destroyed
  private val iconPackCache = get { createIconPackCacheWithThemeAware(context) }.value
  val prefFlow = MutableStateFlow<Preferences>(MapPreferences())
  private val _savedIconPack = MutableStateFlow<String?>(null)
  val savedIconPack = _savedIconPack.asStateFlow()

  val sharedPrefFlow =
    XposedServiceRepo.service
      .map { service ->
        if (service == null) {
          _savedIconPack.value = null
          return@map null
        }
        runCatching {
          WorldPreference.getInApp(service).also { shared ->
            val snapshot = shared.preferences
            prefFlow.value = snapshot
            _savedIconPack.value = snapshot.get(Pref.ICON_PACK)
          }
        }.onFailure {
          Logger.logE(it)
          _savedIconPack.value = null
        }.getOrNull()
      }
      .stateIn(viewModelScope, SharingStarted.Eagerly, null)

  init {
    viewModelScope.launch {
      sharedPrefFlow.collectLatest { shared ->
        shared ?: return@collectLatest
        var applied: Pair<String, String>? = null
        var recoveringFromShare = false
        prefFlow.collect { pref ->
          val mode = pref.get(Pref.MODE)
          val pack = pref.get(Pref.ICON_PACK)
          val selection = mode to pack
          if (selection == applied) {
            savePreferences(shared, pref)
            return@collect
          }
          runLoading {
            val result = runCatchingToast(context, message = {
              if (mode == MODE_SHARE) "${context.getString(R.string.general_error_onShareMode)} ${it.message}"
              else it.toString()
            }) {
              withContext(Dispatchers.IO) {
                when (mode) {
                  MODE_SHARE -> {
                    selectSharedDatabase(pack)
                    configureMode(mode)
                  }
                  MODE_PROVIDER -> {
                    val cleanupFailure = try {
                      selectPrivateDatabase(recoveringFromShare)
                    } finally {
                      if (recoveringFromShare) configureMode(MODE_PROVIDER)
                    }
                    if (!recoveringFromShare) configureMode(mode)
                    runCatchingToast(context) { updateDB(pack) }
                    if (cleanupFailure != null) throw IllegalStateException(
                      "The private database is active, but the old copy could not be restricted.",
                      cleanupFailure,
                    )
                  }
                  else -> configureMode(mode)
                }
              }
            }
            when {
              result.isSuccess || (mode == MODE_PROVIDER && recoveringFromShare) -> {
                recoveringFromShare = false
                applied = selection
                savePreferences(shared, pref)
              }
              mode == MODE_SHARE -> {
                recoveringFromShare = true
                replaceMode(mode, MODE_PROVIDER)
              }
              else -> {
                val saved = shared.preferences
                val previousMode = applied?.first ?: saved.get(Pref.MODE)
                val previousPack = applied?.second ?: saved.get(Pref.ICON_PACK)
                if (mode != previousMode) {
                  applied = null
                  replaceMode(mode, previousMode)
                } else if (pack != previousPack) {
                  prefFlow.update {
                    if (it.get(Pref.ICON_PACK) != pack || it.get(Pref.MODE) != mode) it
                    else it.toMutablePreferences().apply { set(Pref.ICON_PACK.key, previousPack) }
                  }
                }
              }
            }
          }
        }
      }
    }
  }

  private fun savePreferences(shared: SharedPreferences, preferences: Preferences) {
    shared.preferences = preferences
    _savedIconPack.value = preferences.get(Pref.ICON_PACK)
  }

  private fun replaceMode(expected: String, replacement: String) {
    if (expected == replacement) return
    prefFlow.update {
      if (it.get(Pref.MODE) != expected) it
      else it.toMutablePreferences().apply { set(Pref.MODE.key, replacement) }
    }
  }

  private fun validatedSharePath(path: String?) =
    path?.let { sharedDatabasePath(it, BuildConfig.APPLICATION_ID) }

  private fun selectSharedDatabase(pack: String) {
    val appPref = AppPreference.getInApp()
    val saved = validatedSharePath(appPref.get(AppPref.PATH))
    val target = saved ?: checkNotNull(validatedSharePath(ShareSource.DATABASE_PATH))
    val db = iconPackDB
    synchronized(db) {
      val previous = checkNotNull(db.databaseName)
      try {
        resetSharePermissions(target)
        val targetFile = File(target)
        if (previous != target) {
          val copyPrivate = previous == AppPref.PATH.def && privateDatabaseFile.isFile &&
            (saved == null || !targetFile.isFile)
          if (copyPrivate) checkpointDatabase(db)
          db.migrate(target) { source ->
            if (copyPrivate) copyClosedDatabase(checkNotNull(source), targetFile)
          }
        }
        db.writableDatabase
        updateDB(pack)
        resetSharePermissions(target)
        check(targetFile.canRead() && targetFile.canWrite()) {
          "Unable to read and write the shared database."
        }
        appPref.edit { putString(AppPref.PATH.key, target) }
      } catch (e: Exception) {
        if (db.databaseName != previous) db.migrate(previous) {}
        if (saved == null) runCatching { lockSharedDirectory(target) }.onFailure(Logger::logE)
        throw e
      }
    }
  }

  private fun selectPrivateDatabase(recoveringFromShare: Boolean): Throwable? {
    val appPref = AppPreference.getInApp()
    val saved = validatedSharePath(appPref.get(AppPref.PATH))
    val db = iconPackDB
    return synchronized(db) {
      val previous = checkNotNull(db.databaseName)
      val shared = validatedSharePath(previous) ?: saved
      try {
        if (shared != null && previous != shared) {
          val file = File(shared)
          if (file.isFile && file.canonicalPath == shared) {
            if (!file.canRead() || !file.canWrite()) resetSharePermissions(shared)
            db.migrate(shared) {}
          }
        }
        val sourceName = checkNotNull(db.databaseName)
        if (sourceName != AppPref.PATH.def) {
          val copyShare = validatedSharePath(sourceName)?.let { path ->
            val file = File(path)
            check(file.canonicalPath == path && !Files.isSymbolicLink(file.toPath())) {
              "Invalid shared database location."
            }
            Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS)
          } == true
          if (copyShare) checkpointDatabase(db)
          db.migrate(AppPref.PATH.def) { source ->
            if (copyShare) copyClosedDatabase(checkNotNull(source), privateDatabaseFile)
          }
        }
        db.writableDatabase
        val permissionFailure = shared?.let {
          runCatching { lockSharedDirectory(it) }.exceptionOrNull()
        }
        if (permissionFailure != null && !recoveringFromShare) throw permissionFailure
        appPref.edit { remove(AppPref.PATH.key) }
        permissionFailure
      } catch (e: Exception) {
        if (db.databaseName != previous) db.migrate(previous) {}
        throw e
      }
    }
  }

  private fun checkpointDatabase(db: IconPackDB) {
    db.writableDatabase.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use {
      check(it.moveToFirst() && it.getInt(0) == 0) { "The database is busy. Try again." }
    }
  }

  private fun copyClosedDatabase(source: File, target: File) {
    check(listOf("-journal", "-wal").none { File(source.path + it).length() > 0 }) {
      "The database still has pending changes. Try again."
    }
    val directory = checkNotNull(target.parentFile)
    check(directory.isDirectory || directory.mkdirs())
    val temp = Files.createTempFile(directory.toPath(), ".icon-pack-", ".db")
    try {
      Files.copy(source.toPath(), temp, REPLACE_EXISTING)
      FileChannel.open(temp, WRITE).use { it.force(true) }
      sqliteFiles(target.path).drop(1).forEach { Files.deleteIfExists(File(it).toPath()) }
      Files.move(temp, target.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
    } finally {
      Files.deleteIfExists(temp)
    }
  }

  private fun resetSharePermissions(path: String) {
    val db = checkNotNull(validatedSharePath(path))
    val parent = shellQuote(checkNotNull(File(db).parent))
    val files = sqliteFiles(db).joinToString(" ", transform = ::shellQuote)
    val owner = shellQuote("${Process.myUid()}:${Process.myUid()}")
    // Use the first sharing label available in the running SELinux policy.
    val commands = $$"""
      (set -e
      test ! -L $$parent
      mkdir -p $$parent
      test "$(readlink -f $$parent)" = $$parent
      chown $$owner $$parent
      chmod 0755 $$parent
      context=
      for t in gip_file lsposed_file xposed_data magisk_file; do
        if echo -n "u:object_r:$t:s0" > /sys/fs/selinux/context 2>/dev/null; then
          context="u:object_r:$t:s0"
          break
        fi
      done
      if [ -n "$context" ]; then chcon "$context" $$parent; fi
      for file in $$files; do
        test ! -L "$file"
        if [ -e "$file" ]; then
          test -f "$file"
          test "$(stat -c %h "$file")" = 1
          chown $$owner "$file"
          chmod 0644 "$file"
          if [ -n "$context" ]; then chcon "$context" "$file"; fi
        fi
      done)
    """.trimIndent()
    Shell.cmd(commands).exec().throwOnFail("Database permission setting failed")
  }

  private fun lockSharedDirectory(path: String) {
    val db = checkNotNull(validatedSharePath(path))
    val directory = checkNotNull(File(db).parentFile)
    // Protect the retained copy by removing access to the app's shared directory.
    if (Files.isDirectory(directory.toPath(), NOFOLLOW_LINKS) && directory.canonicalFile == directory) {
      val restricted = runCatching {
        Os.chmod(directory.path, OsConstants.S_IRWXU)
        sqliteFiles(db).forEach { file ->
          val target = File(file).toPath()
          if (Files.exists(target, NOFOLLOW_LINKS)) {
            val stat = Os.lstat(file)
            check(OsConstants.S_ISREG(stat.st_mode) && stat.st_nlink == 1L)
            Os.chmod(file, OsConstants.S_IRUSR or OsConstants.S_IWUSR)
          }
        }
      }
      if (restricted.isSuccess) return
    }
    val parent = shellQuote(directory.path)
    val files = sqliteFiles(db).joinToString(" ", transform = ::shellQuote)
    val commands = $$"""
      (set -e
      test ! -L $$parent
      if [ -e $$parent ]; then
        test -d $$parent
        test "$(readlink -f $$parent)" = $$parent
        chmod 0700 $$parent
        for file in $$files; do
          test ! -L "$file"
          if [ -e "$file" ]; then
            test -f "$file"
            test "$(stat -c %h "$file")" = 1
            chmod 0600 "$file"
          fi
        done
      fi)
    """.trimIndent()
    Shell.cmd(commands)
      .exec().throwOnFail("Unable to restrict the shared database directory")
  }

  private fun configureMode(mode: String) {
    val provider = mode == MODE_PROVIDER
    if (provider) KeepAliveService.startForeground(context)
    else KeepAliveService.stopForeground(context)
    startOnBoot(provider)
    updateDBIfPackUpdated(provider || mode == MODE_SHARE)
  }

  private fun startOnBoot(enable: Boolean = true) {
    context.packageManager.setComponentEnabledSetting(
      ComponentName(context, BootReceiver::class.java),
      if (enable) PackageManager.COMPONENT_ENABLED_STATE_ENABLED
      else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
      PackageManager.DONT_KILL_APP,
    )
  }

  private fun updateDBIfPackUpdated(enable: Boolean = true) {
    context.packageManager.setComponentEnabledSetting(
      ComponentName(context, IconPackUpdateReceiver::class.java),
      if (enable) PackageManager.COMPONENT_ENABLED_STATE_ENABLED
      else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
      PackageManager.DONT_KILL_APP,
    )
  }

  private fun updateDB(pack: String) {
    if (pack.isEmpty()) return
    iconPackCache.delete(pack)
    val iconPack = iconPackCache[pack]
    val installed = IconPackApps.getInstalledPackagesForCleanup()
    if (installed == null || pack !in installed) iconPackDB.onIconPackChange(iconPack)
    else iconPackDB.onIconPackChange(iconPack, installed)
  }
}
