package com.richardluo.globalIconPack.xposed

import com.richardluo.globalIconPack.xposed.NotificationIconCoordinator.IconRequest
import com.richardluo.globalIconPack.xposed.NotificationIconCoordinator.Key
import com.richardluo.globalIconPack.xposed.NotificationIconCoordinator.LoadResult
import java.time.LocalDate
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.FutureTask
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationIconCoordinatorTest {
  private class View(var key: String, var rendered: String? = null, var refreshes: Int = 0)

  private val request = IconRequest("test.app", 320)
  private val posted = ArrayDeque<Runnable>()
  private var time = 0L
  private var day = LocalDate.of(2026, 11, 29)

  private fun coordinator(
    loader: Executor = Executor { it.run() },
    load: (Key) -> LoadResult<String>,
  ) = NotificationIconCoordinator<View, String>(loader, load, { _, task -> posted.addLast(task) },
    { time }, { day })

  private fun bind(
    icons: NotificationIconCoordinator<View, String>,
    view: View,
    iconRequest: IconRequest = request,
  ) {
    icons.bind(view, view.key, iconRequest, View::key) { target ->
      target.refreshes++
      target.rendered = icons.get(iconRequest, target = target)
    }
  }

  private fun runPosted() {
    while (posted.isNotEmpty()) posted.removeFirst().run()
  }

  @Test fun inlineWorkerAndNonblockingCallerShareTheSamePendingKey() {
    val queued = ArrayDeque<Runnable>()
    val entered = CountDownLatch(1)
    val release = CountDownLatch(1)
    val calls = AtomicInteger()
    val icons = coordinator(Executor { queued.addLast(it) }) {
      calls.incrementAndGet()
      entered.countDown()
      assertTrue(release.await(5, TimeUnit.SECONDS))
      LoadResult.Found("bitmap")
    }
    val worker = FutureTask { icons.get(request, loadInline = true) }
    Thread(worker).start()
    try {
      assertTrue(entered.await(5, TimeUnit.SECONDS))
      assertNull(icons.get(request))
      assertTrue(queued.isEmpty())
    } finally {
      release.countDown()
    }
    assertEquals("bitmap", worker.get(5, TimeUnit.SECONDS))
    assertEquals("bitmap", icons.get(request))
    assertEquals(1, calls.get())
  }

  @Test fun inlineWorkerDoesNotDuplicateAQueuedLoad() {
    val queued = ArrayDeque<Runnable>()
    val icons = coordinator(Executor { queued.addLast(it) }) { LoadResult.Found("bitmap") }
    assertNull(icons.get(request))
    assertNull(icons.get(request, loadInline = true))
    assertEquals(1, queued.size)
    queued.removeFirst().run()
    assertEquals("bitmap", icons.get(request))
  }

  @Test fun aFullQueueReleasesTheRejectedKeyForAnotherRequest() {
    val executor = ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, ArrayBlockingQueue(1))
    val entered = CountDownLatch(1)
    val release = CountDownLatch(1)
    val retry = IconRequest("rejected.app", 320)
    val calls = AtomicInteger()
    val icons = coordinator(executor) { key ->
      if (key.request == request) {
        entered.countDown()
        assertTrue(release.await(5, TimeUnit.SECONDS))
      }
      if (key.request == retry) calls.incrementAndGet()
      LoadResult.Found(key.request.packageName)
    }
    try {
      assertNull(icons.get(request))
      assertTrue(entered.await(5, TimeUnit.SECONDS))
      assertNull(icons.get(IconRequest("queued.app", 320)))
      assertNull(icons.get(retry))
      assertEquals(1, executor.queue.size)
      assertEquals(0, calls.get())
      assertEquals("rejected.app", icons.get(retry, loadInline = true))
      assertEquals(1, calls.get())
    } finally {
      release.countDown()
      executor.shutdown()
      assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS))
    }
  }

  @Test fun confirmedMissingMappingIsCachedForAShortTime() {
    var loads = 0
    val icons = coordinator {
      loads++
      LoadResult.NotFound
    }
    assertNull(icons.get(request, loadInline = true))
    assertNull(icons.get(request, loadInline = true))
    assertEquals(1, loads)
    time += 30_000
    assertNull(icons.get(request, loadInline = true))
    assertEquals(2, loads)
  }

  @Test fun unavailableSourceAndDeferredLookupCanRetryWhenTheSourceBecomesReady() {
    var source: LoadResult<String>? = null
    var loads = 0
    val icons = coordinator {
      loads++
      source ?: LoadResult.Deferred
    }
    val view = View("first")
    bind(icons, view)
    assertNull(icons.get(request, target = view))
    source = LoadResult.Deferred
    assertNull(icons.get(request, target = view))
    assertEquals(2, loads)
    assertEquals(0, view.refreshes)

    source = LoadResult.Found("ready")
    icons.sourceReady()
    runPosted()
    assertEquals("ready", view.rendered)
    assertEquals(3, loads)
  }

  @Test fun aReadySignalDuringLoadIsStillDeliveredToDeferredBindings() {
    val queued = ArrayDeque<Runnable>()
    val view = View("first")
    var source = false
    val icons = coordinator(Executor { queued.addLast(it) }) {
      if (source) LoadResult.Found("ready") else LoadResult.Deferred
    }
    bind(icons, view)
    icons.get(request, target = view)
    icons.sourceReady()
    queued.removeFirst().run()
    source = true
    runPosted()
    queued.removeFirst().run()
    runPosted()
    assertEquals("ready", view.rendered)
  }

  @Test fun aProviderRestartCanRetryWithoutRepublishingTheSource() {
    var providerAvailable = false
    val view = View("first")
    val icons = coordinator {
      if (providerAvailable) LoadResult.Found("ready") else LoadResult.Deferred
    }
    bind(icons, view)
    assertNull(icons.get(request, target = view))
    providerAvailable = true
    icons.retryDeferred()
    runPosted()
    assertEquals("ready", view.rendered)
  }

  @Test fun resourceGenerationInvalidatesHitsAndMissesAndRefreshesBoundViews() {
    val mapped = View("mapped")
    val missing = View("missing")
    val missingRequest = IconRequest("missing.app", 320)
    val loads = mutableListOf<Key>()
    val icons = coordinator { key ->
      loads += key
      if (key.resourceGeneration == 0 && key.request == missingRequest) LoadResult.NotFound
      else LoadResult.Found("generation ${key.resourceGeneration}")
    }
    bind(icons, mapped)
    bind(icons, missing, missingRequest)
    assertEquals("generation 0", icons.get(request, loadInline = true, target = mapped))
    assertNull(icons.get(missingRequest, loadInline = true, target = missing))
    icons.resourcesUpdated(1)
    runPosted()
    assertEquals("generation 1", mapped.rendered)
    assertEquals("generation 1", missing.rendered)
    assertEquals(listOf(0, 0, 1, 1), loads.map(Key::resourceGeneration).sorted())
  }

  @Test fun anInFlightLoadCannotPublishIntoANewerResourceGeneration() {
    lateinit var icons: NotificationIconCoordinator<View, String>
    icons = coordinator { key ->
      if (key.resourceGeneration == 0) icons.resourcesUpdated(1)
      LoadResult.Found("generation ${key.resourceGeneration}")
    }
    assertNull(icons.get(request, loadInline = true))
    assertEquals("generation 1", icons.get(request, loadInline = true))
  }

  @Test fun aViewReusedForAnotherNotificationIgnoresAnOldCallback() {
    val icons = coordinator { LoadResult.Found("bitmap") }
    val view = View("old")
    bind(icons, view)
    icons.get(request, target = view)
    view.key = "new"
    runPosted()
    assertNull(view.rendered)
    assertEquals(0, view.refreshes)
  }

  @Test fun rebindingTheSameNotificationKeyAlsoInvalidatesPreviousCallbacks() {
    val icons = coordinator { LoadResult.Found("bitmap") }
    val view = View("key")
    bind(icons, view)
    icons.get(request, target = view)
    bind(icons, view)
    runPosted()
    assertEquals(0, view.refreshes)
  }

  @Test fun changingTheDayOnlyRefreshesCalendarArtwork() {
    val calendar = View("calendar")
    val regular = View("regular")
    val regularRequest = IconRequest("regular.app", 320)
    val icons = coordinator { key ->
      if (key.request == request) LoadResult.Found(day.toString(), day)
      else LoadResult.Found("regular")
    }
    bind(icons, calendar)
    bind(icons, regular, regularRequest)
    assertEquals("2026-11-29", icons.get(request, loadInline = true, target = calendar))
    assertEquals("regular", icons.get(regularRequest, loadInline = true, target = regular))
    day = day.plusDays(1)
    icons.dayChanged()
    runPosted()
    assertEquals("2026-11-30", calendar.rendered)
    assertEquals(0, regular.refreshes)
    assertEquals("regular", icons.get(regularRequest))
  }
}
