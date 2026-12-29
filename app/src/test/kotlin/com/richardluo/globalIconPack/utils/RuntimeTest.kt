package com.richardluo.globalIconPack.utils

import com.richardluo.globalIconPack.iconPack.model.CalendarIconEntry
import com.richardluo.globalIconPack.iconPack.model.NormalIconEntry
import com.richardluo.globalIconPack.ui.legacyShareSummary
import com.richardluo.globalIconPack.ui.viewModel.bitmapKiB
import com.richardluo.globalIconPack.ui.viewModel.packIconKey
import java.time.LocalDate
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit.SECONDS
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RuntimeTest {
  @Test fun legacyShareHintsRetainTheirTranslationAndDisplayTheSelectedPath() {
    val path = "/data/misc/com.example.fork/iconPack.db"
    assertEquals("Here: $path.", legacyShareSummary("Here: /data/misc/com.\u200Brichardluo.globalIconPack.", path))
    assertEquals("DB: $path!", legacyShareSummary("DB: /data/mieć/com.richardluo.globalIconPack/iconPack.db!", path))
    assertEquals("DB\n$path", legacyShareSummary("DB", path))
  }

  @Test fun hookFailuresAreIsolatedAndReportedOnce() {
    val failures = mutableListOf<Throwable>()
    runSafe({ failures.add(it) }) { error("optional hook") }
    var nextHook = false
    runSafe({ failures.add(it) }) { nextHook = true }
    assertTrue(nextHook)
    assertEquals("optional hook", failures.single().message)
  }

  @Test fun peekCannotStartAnInitializer() {
    var launches = 0
    val init = RetryingInitializer<String>({ 1L }, { launches++; it.run() })
    assertNull(init.peek())
    assertEquals(0, launches)
    init.get(true, { throw it }) { "ready" }
    assertEquals("ready", init.peek())
    assertEquals(1, launches)
  }

  @Test fun resettingAnInFlightLazyNeverPublishesItsObsoleteResult() {
    val entered = CountDownLatch(1)
    val release = CountDownLatch(1)
    val calls = AtomicInteger()
    val value = resettableLazy {
      val id = calls.incrementAndGet()
      if (id == 1) {
        entered.countDown()
        assertTrue(release.await(5, SECONDS))
      }
      id
    }
    val pool = Executors.newSingleThreadExecutor()
    try {
      val first = pool.submit<Int> { value.get() }
      assertTrue(entered.await(2, SECONDS))
      value.reset()
      assertEquals(2, value.get())
      release.countDown()
      assertEquals(1, first.get(2, SECONDS))
      assertEquals(2, value.get())
    } finally {
      release.countDown()
      pool.shutdownNow()
    }
  }

  @Test fun memoryCostRoundsUpAndOnlyCalendarsDependOnTheDate() {
    assertEquals(listOf(1, 1, 1, 2, 2097152), listOf(0, 1, 1024, 1025, Int.MAX_VALUE).map(::bitmapKiB))
    assertEquals("pack/icon/Normal/day", packIconKey(NormalIconEntry("day"), "pack"))
    assertTrue(packIconKey(CalendarIconEntry("day"), "pack").endsWith("/${LocalDate.now()}"))
  }
}
