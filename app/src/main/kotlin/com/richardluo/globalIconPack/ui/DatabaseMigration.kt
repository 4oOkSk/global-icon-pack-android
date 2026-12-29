package com.richardluo.globalIconPack.ui

import android.app.Application
import android.os.Process
import android.system.Os
import android.system.OsConstants
import androidx.core.content.edit
import com.richardluo.globalIconPack.AppPref
import com.richardluo.globalIconPack.BuildConfig
import com.richardluo.globalIconPack.get
import com.richardluo.globalIconPack.iconPack.IconPackDB
import com.richardluo.globalIconPack.iconPack.resolveDatabasePath
import com.richardluo.globalIconPack.iconPack.sharedDatabasePath
import com.richardluo.globalIconPack.ui.utils.throwOnFail
import com.richardluo.globalIconPack.utils.AppPreference
import com.richardluo.globalIconPack.utils.Logger
import com.topjohnwu.superuser.Shell
import java.io.File
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.StandardOpenOption.WRITE

internal class DatabaseMigration(
  context: Application,
  private val database: () -> IconPackDB,
  private val updateDB: (String) -> Unit,
) {
  private val privateDatabaseFile by lazy {
    context.createDeviceProtectedStorageContext().getDatabasePath(AppPref.PATH.def)
  }

  private fun validatedSharePath(path: String?) =
    path?.let { sharedDatabasePath(it, BuildConfig.APPLICATION_ID) }

  fun selectSharedDatabase(pack: String) {
    val appPref = AppPreference.getInApp()
    val raw = appPref.get(AppPref.PATH)
    val saved = validatedSharePath(raw)
    val target = resolveDatabasePath(raw, shared = true)
    val db = database()
    synchronized(db) {
      val previous = db.databaseName
      try {
        resetSharePermissions(target)
        val targetFile = File(target)
        if (previous != target) {
          val copyPrivate = previous == AppPref.PATH.def && privateDatabaseFile.isFile &&
            (raw == AppPref.PATH.def || !targetFile.isFile)
          if (copyPrivate) checkpointDatabase(db)
          db.migrate(target) { source ->
            if (copyPrivate) copyClosedDatabase(source, targetFile)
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

  fun selectPrivateDatabase(recoveringFromShare: Boolean): Throwable? {
    val appPref = AppPreference.getInApp()
    val saved = validatedSharePath(appPref.get(AppPref.PATH))
    val db = database()
    return synchronized(db) {
      val previous = db.databaseName
      val shared = validatedSharePath(previous) ?: saved
      try {
        if (shared != null && previous != shared) {
          val file = File(shared)
          if (file.isFile && file.canonicalPath == shared) {
            if (!file.canRead() || !file.canWrite()) resetSharePermissions(shared)
            db.migrate(shared) {}
          }
        }
        val sourceName = db.databaseName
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
            if (copyShare) copyClosedDatabase(source, privateDatabaseFile)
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
}

internal fun copyClosedDatabase(source: File, target: File) {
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
