package com.richardluo.globalIconPack.ui

import com.richardluo.globalIconPack.iconPack.sharedDatabasePath
import com.richardluo.globalIconPack.utils.isAndroidPackageName
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class RootShellHelperTest {
  @Test
  fun acceptsAndroidPackageNames() {
    listOf("com.google.android.apps.nexuslauncher", "com.Example_2.icons", "a.b").forEach {
      assertTrue(it, isAndroidPackageName(it))
    }
  }

  @Test
  fun rejectsMalformedPackageNamesAndShellMetacharacters() {
    listOf(
      "", "launcher", ".com.launcher", "com.launcher.", "com..launcher", "com.1launcher",
      "com._launcher", "com.launch-er", "com.launcher ", " com.launcher", "com.launcher\n",
      "com.launcher\ncom.other", "com.launcher;id", "com.launcher\$(id)", "com.'launcher'",
      "com/launcher", "com.启动器",
    ).forEach { assertFalse(it, isAndroidPackageName(it)) }
  }

  @Test
  fun quotesEachShellArgumentIncludingEmbeddedApostrophes() {
    assertEquals("''", shellQuote(""))
    assertEquals("'two words'", shellQuote("two words"))
    assertEquals("'it'\\''s \$HOME; id'", shellQuote("it's \$HOME; id"))
    assertEquals("'one\ntwo'", shellQuote("one\ntwo"))
    assertThrows(IllegalArgumentException::class.java) { shellQuote("bad\u0000arg") }
  }

  @Test
  fun allowsOnlyAFileDirectlyInsideTheRuntimeAppDirectory() {
    val applicationId = "com.richardluo.globalIconPack.fork"
    val directory = "/data/misc/$applicationId"
    val allowed = "$directory/iconPack.db"
    assertEquals(allowed, sharedDatabasePath(allowed, applicationId))
    assertEquals("$directory/variants_2.db", sharedDatabasePath("$directory/variants_2.db", applicationId))
    listOf(
      "iconPack.db", directory, "$allowed/", "$directory//iconPack.db", "$directory/.",
      "$directory/..", "$directory/./iconPack.db", "$directory/../iconPack.db",
      "$directory/sub/iconPack.db", "$directory/other;id", "$directory/other\nfile",
      "$directory/with space.db", "/data/local/tmp/iconPack.db", "$directory.other/iconPack.db",
      "/data/misc/com.richardluo.globalIconPack/iconPack.db",
    ).forEach { assertNull(it, sharedDatabasePath(it, applicationId)) }
    assertNull(sharedDatabasePath(allowed, "../$applicationId"))
  }

  @Test
  fun includesOnlyTheDatabaseAndItsKnownSQLiteSidecars() {
    val path = "/data/misc/com.example.icons/iconPack.db"
    assertEquals(listOf(path, "$path-journal", "$path-wal", "$path-shm"), sqliteFiles(path))
  }
}
