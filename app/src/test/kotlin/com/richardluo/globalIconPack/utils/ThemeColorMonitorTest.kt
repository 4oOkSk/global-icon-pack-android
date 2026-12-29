package com.richardluo.globalIconPack.utils

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit.SECONDS
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeColorMonitorTest {
  @Test fun forceAndFailureKeepCallbacksUntilTheNextSuccessfulPublication() {
    val monitor = ThemeColorMonitor { null }
    var rebuilds = 0
    var callbacks = 0
    monitor.forceRefresh { rebuilds++ }
    assertThrows(IllegalStateException::class.java) {
      monitor.update({ callbacks++ }) { rebuilds++; error("unavailable") }
    }
    assertEquals(0, callbacks)
    assertEquals(2, rebuilds)
    monitor.update { rebuilds++ }
    monitor.update { error("must not repeat") }
    assertEquals(3, rebuilds)
    assertEquals(1, callbacks)
  }

  @Test fun fallbackLoadingCanReenterResourceUpdate() {
    var sequence = 1
    val monitor = ThemeColorMonitor { sequence }
    var rebuilds = 0
    sequence = 2
    monitor.update {
      rebuilds++
      monitor.update { error("Fallback loading must not start another rebuild") }
    }
    monitor.update { rebuilds++ }
    assertEquals(1, rebuilds)
    sequence = 3
    monitor.update { rebuilds++ }
    assertEquals(2, rebuilds)
  }

  @Test fun failedRebuildCanBeRetried() {
    var sequence = 1
    val monitor = ThemeColorMonitor { sequence }
    sequence = 2
    assertThrows(IllegalStateException::class.java) {
      monitor.update { error("Resource temporarily unavailable") }
    }
    var rebuilt = false
    monitor.update { rebuilt = true }
    assertEquals(true, rebuilt)
    monitor.update { error("Successful rebuild must not repeat") }
  }

  @Test fun concurrentCallerDoesNotWaitAndLatestConfigurationPublishesWithoutAnotherCall() {
    val sequence = AtomicInteger(1)
    val monitor = ThemeColorMonitor { sequence.get() }
    val entered = CountDownLatch(1)
    val release = CountDownLatch(1)
    val pool = Executors.newFixedThreadPool(2)
    val published = mutableListOf<Int>()
    sequence.set(2)
    try {
      val worker = pool.submit {
        monitor.update {
          val snapshot = sequence.get()
          if (snapshot == 2) {
            entered.countDown()
            assertTrue(release.await(5, SECONDS))
          }
          published.add(snapshot)
        }
      }
      assertTrue(entered.await(2, SECONDS))
      sequence.set(3)
      pool.submit {
        monitor.update { error("Must keep published resources while a rebuild is pending") }
      }.get(2, SECONDS)
      release.countDown()
      worker.get(2, SECONDS)
      assertEquals(listOf(2, 3), published)
      monitor.update { error("Latest sequence must be committed") }
    } finally {
      release.countDown()
      pool.shutdownNow()
    }
  }

  @Test fun configurationCompletionFollowsPublicationEvenWithoutAnAssetsSequenceChange() {
    val monitor = ThemeColorMonitor { null }
    val calls = mutableListOf<String>()

    monitor.update({ calls.add("first listener") }) {
      calls.add("first rebuild")
      if (calls.size == 1) {
        monitor.update({ calls.add("second listener") }) { error("Another refresh is active") }
      }
    }

    assertEquals(listOf("first rebuild", "first listener", "first rebuild", "second listener"), calls)
  }
}
