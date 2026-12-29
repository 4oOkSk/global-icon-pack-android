package com.richardluo.globalIconPack.iconPack

import com.richardluo.globalIconPack.iconPack.model.CalendarIconEntry
import com.richardluo.globalIconPack.iconPack.model.ClockIconEntry
import com.richardluo.globalIconPack.iconPack.model.ClockMetadata
import com.richardluo.globalIconPack.iconPack.model.IconEntry
import com.richardluo.globalIconPack.iconPack.model.IconResolver
import com.richardluo.globalIconPack.iconPack.model.NormalIconEntry
import com.richardluo.globalIconPack.iconPack.source.parseIconPack
import com.richardluo.globalIconPack.ui.copyClosedDatabase
import com.richardluo.globalIconPack.ui.model.IconEntryWithId
import com.richardluo.globalIconPack.utils.componentClass
import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.xmlpull.v1.XmlPullParser
import org.junit.rules.TemporaryFolder

class PersistenceTest {
  @get:Rule val files = TemporaryFolder()

  @Test fun onlyAvailableSuccessfullyParsedPacksMayReplaceRowsEvenWhenEmpty() {
    val xml = XmlPullParser::class.java
    val events = listOf(XmlPullParser.START_TAG, XmlPullParser.END_TAG, XmlPullParser.END_DOCUMENT)
    var index = -1
    val parser = Proxy.newProxyInstance(xml.classLoader, arrayOf(xml)) { _, method, _ ->
      when (method.name) {
        "next" -> events[++index]
        "getEventType" -> events[index]
        "getDepth" -> 1
        "getName" -> "resources"
        else -> error(method.name)
      }
    } as XmlPullParser
    val empty = parseIconPack { it(parser) }
    assertEquals(0, empty.iconEntryMap.size)
    checkPersistable(true, empty.failure)
    assertThrows(IllegalStateException::class.java) { checkPersistable(false, null) }
    val parseFailure = java.io.IOException("truncated appfilter.xml")
    val broken = parseIconPack { throw parseFailure }
    val failure = assertThrows(IllegalStateException::class.java) { checkPersistable(true, broken.failure) }
    assertEquals(parseFailure, failure.cause)
  }

  @Test fun batchMarksOnceInsideTheTransactionAndPublishesOnlyAfterCommit() {
    val events = mutableListOf<String>()
    fun run(count: Int, fail: Boolean = false) = editVariantBatch(
      transaction = { inserted ->
        events += "begin"
        repeat(count) { inserted() }
        if (fail) error("rollback")
        events += "commit"
      },
      markModified = { events += "modified" },
      notifyChanged = { events += "published" },
    )
    run(500)
    assertEquals(listOf("begin", "modified", "commit", "published"), events)
    events.clear()
    run(0)
    assertEquals(listOf("begin", "commit"), events)
    events.clear()
    assertThrows(IllegalStateException::class.java) { run(2, fail = true) }
    assertEquals(listOf("begin", "modified"), events)
  }

  @Test fun invalidPathsUseModeSpecificDefaultsAndNeverCrossInstallations() {
    val id = "com.example.fork"
    val directory = "/data/misc/$id"
    val shared = "$directory/variants.db"
    var errors = 0
    assertEquals(shared, resolveDatabasePath(shared, true, id))
    assertEquals("iconPack.db", resolveDatabasePath(shared, false, id) { errors++ })
    val invalid = listOf("/data/misc/com.example/variants.db", "../x", "$directory/a\u0000.db",
      "$directory/../variants.db", "$directory//variants.db", "$directory/two files.db")
    for (name in invalid) {
      assertEquals("$directory/iconPack.db", resolveDatabasePath(name, true, id) { errors++ })
      assertEquals("iconPack.db", resolveDatabasePath(name, false, id) { errors++ })
    }
    assertEquals(1 + invalid.size * 2, errors)
  }

  @Test fun migrationRejectsLiveWalAndPreservesBothCopies() {
    val source = files.newFile("source.db").apply { writeText("updated") }
    val target = files.newFile("target.db").apply { writeText("previous") }
    val wal = files.newFile("source.db-wal").apply { writeText("pending") }
    assertThrows(IllegalStateException::class.java) { copyClosedDatabase(source, target) }
    assertEquals("previous", target.readText())
    wal.writeText("")
    copyClosedDatabase(source, target)
    assertEquals("updated", source.readText())
    assertEquals("updated", target.readText())
  }

  @Test fun storedRowsDifferentiateMissingPackAndMissingDrawable() {
    val normal = NormalIconEntry("star")
    assertEquals(0, resolveStoredId(normal, false) { error("unavailable") })
    assertEquals(0, resolveStoredId(normal, true) { null })
    assertNull(resolveStoredId(normal, true) { 0 })
    assertEquals(42, resolveStoredId(normal, true) { 42 })
    assertEquals(0, resolveStoredId(CalendarIconEntry("day"), true) { error("dynamic") })
  }

  @Test fun truncatedClockAndUnknownTypeFailOnlyTheirRow() {
    val clock = ClockIconEntry("clock", ClockMetadata(0, 1, 2, 3, 4, 5)).toByteArray()
    var errors = 0
    for (length in clock.indices) assertNull(decodeStoredEntry(clock.copyOf(length)) { errors++ })
    assertNull(decodeStoredEntry(byteArrayOf(-1)) { errors++ })
    assertEquals(clock.size + 1, errors)
    assertEquals(IconEntry.Type.Clock, decodeStoredEntry(clock) { throw it }?.type)
  }

  @Test fun wrappersAndOriginalHaveTheSameIdentityInEitherDirection() {
    val entry = NormalIconEntry("same")
    val wrappers = listOf(entry, IconResolver(entry, 5, "pack"), IconEntryWithId(entry, 12))
    for (a in wrappers) for (b in wrappers) {
      assertEquals(a, b)
      assertEquals(a.hashCode(), b.hashCode())
    }
    assertEquals(1, wrappers.toSet().size)
  }

  @Test fun restoreIncludesShortcutsWithoutExpandingTheirIds() {
    assertEquals(listOf("pkg", "pkg@"), packageAndShortcuts("pkg"))
    assertEquals(listOf("pkg@"), packageAndShortcuts("pkg@"))
    assertEquals(".id/part", componentClass("pkg@", ".id/part"))
    assertEquals("pkg.Main", componentClass("pkg", ".Main"))
  }
}
