package com.richardluo.globalIconPack.iconPack

import com.richardluo.globalIconPack.iconPack.source.LookupCache
import com.richardluo.globalIconPack.iconPack.source.LookupMapping
import com.richardluo.globalIconPack.iconPack.source.LookupResult
import com.richardluo.globalIconPack.iconPack.source.LookupStatus
import java.util.ArrayDeque
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit.SECONDS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class LookupCacheTest {
  @Test fun singleAndBatchHitsReuseThePublishedResultIncludingAliases() {
    var calls = 0
    val cache = LookupCache<String, String>(
      executor = { error("cached lookup scheduled a prefetch") },
      fetch = { keys ->
        calls++
        keys.map { if (it == "missing") null else LookupMapping("app/", "fallback") }
      },
      onFailure = { throw AssertionError(it) },
    )
    val published = cache.lookupOne("app/activity", false)
    assertEquals("fallback", cache.entry(published.id!!))
    assertSame(published, cache.lookupOne("app/", true))
    assertSame(published, cache.lookupOne("app/activity", false))
    assertSame(LookupResult.NotFound, cache.lookupOne("missing", false))
    val batch = cache.lookup(listOf("app/", "missing", "app/activity"), true)
    assertSame(published, batch[0])
    assertSame(LookupResult.NotFound, batch[1])
    assertSame(published, batch[2])
    assertEquals(2, calls)
  }

  @Test fun singleLookupsCoalesceAtCapacityAndSwapBeforeFetching() {
    val queued = ArrayDeque<Runnable>()
    val batches = mutableListOf<List<Int>>()
    lateinit var cache: LookupCache<Int, Int>
    cache = LookupCache(
      executor = { queued.add(it) },
      fetch = { keys ->
        if (batches.isEmpty()) cache.lookupOne(2000, true)
        batches.add(keys)
        keys.map { if (it == 2) null else LookupMapping(it, it) }
      },
      onFailure = { throw AssertionError(it) },
    )
    repeat(1100) { cache.lookupOne(it, true); cache.lookupOne(it, true) }
    assertEquals(1, queued.size)
    queued.remove().run()
    assertEquals((0..1023).toList(), batches.flatten())
    queued.remove().run()
    assertEquals(listOf(2000), batches.last())
    assertEquals(LookupResult.NotFound, cache.lookupOne(2, false))
    val all = cache.lookup(listOf(4, 2, 4), true)
    assertEquals(listOf(4, null, 4), all.map { it.id?.let(cache::entry) })
    assertEquals(0, queued.size)
    assertEquals(1050, cache.lookupOne(1050, false).id?.let(cache::entry))
  }

  @Test fun criticalLookupsUsePublishedHitsAndPrefetchOnlyMisses() {
    val queued = ArrayDeque<Runnable>()
    val queries = mutableListOf<List<String>>()
    val cache = LookupCache(
      executor = { queued.addLast(it) },
      fetch = { keys: List<String> ->
        queries.add(keys)
        keys.map { if (it == "missing") null else LookupMapping(it, "entry:$it") }
      },
      onFailure = { throw AssertionError(it) },
    )
    val initial = cache.lookup(listOf("activity", "missing"), defer = false)
    val activity = initial[0]
    assertEquals(LookupStatus.FOUND, activity.status)
    assertEquals("entry:activity", cache.entry(activity.id!!))
    assertEquals(LookupResult.NotFound, initial[1])

    assertEquals(
      listOf(activity, LookupResult.Deferred, LookupResult.NotFound, LookupResult.Deferred),
      cache.lookup(listOf("activity", "new", "missing", "new"), defer = true),
    )
    cache.lookup(listOf("new", "other"), defer = true)
    assertEquals(1, queries.size)
    assertEquals(1, queued.size)
    queued.removeFirst().run()
    assertEquals(listOf("new", "other"), queries.last())
    assertEquals(LookupStatus.FOUND, cache.lookup(listOf("new"), defer = true).single().status)
    assertEquals(0, queued.size)
  }

  @Test fun transientFailureStaysDeferredAndAConfirmedMissIsBounded() {
    var unavailable = true
    val cache = LookupCache<String, String>(
      executor = {},
      fetch = { keys -> if (unavailable) null else keys.map { null } },
      onFailure = { throw AssertionError(it) },
      negativeCapacity = 2,
    )

    assertEquals(LookupResult.Deferred, cache.lookup(listOf("one"), defer = false).single())
    unavailable = false
    assertEquals(List(3) { LookupResult.NotFound }, cache.lookup(listOf("one", "two", "three"), false))
    assertEquals(
      listOf(LookupResult.Deferred, LookupResult.NotFound, LookupResult.NotFound),
      cache.lookup(listOf("one", "two", "three"), defer = true),
    )
  }

  @Test fun batchLimitsAndPartialFailuresPreserveResultOrder() {
    val batches = mutableListOf<List<String>>()
    val cache = LookupCache(
      executor = {},
      fetch = { keys: List<String> ->
        batches.add(keys)
        if ("wait" in keys) null else keys.map { LookupMapping(it, it) }
      },
      onFailure = { throw AssertionError(it) },
      batchSize = 2,
      batchBudget = 6,
      keyCost = String::length,
    )

    val results = cache.lookup(listOf("a", "b", "a", "long", "wait", "next", "oversized"), false)
    assertEquals(listOf(listOf("a", "b"), listOf("long"), listOf("wait")), batches)
    assertEquals(results[0], results[2])
    assertEquals(listOf("a", "b", "a", "long"), results.take(4).map { cache.entry(it.id!!) })
    assertEquals(List(3) { LookupResult.Deferred }, results.drop(4))
    assertNull(cache.entry(-1))
  }

  @Test fun aliasesShareThePublishedIdWithoutInferringAMappingForOtherActivities() {
    val cache = LookupCache(
      executor = {},
      fetch = { keys: List<String> ->
        keys.map { if (it == "app/activity") LookupMapping("app/", "fallback") else null }
      },
      onFailure = { throw AssertionError(it) },
    )

    val activity = cache.lookup(listOf("app/activity"), defer = false).single()
    assertEquals(listOf(activity, LookupResult.Deferred), cache.lookup(listOf("app/", "app/deleted"), true))
    assertEquals(LookupResult.NotFound, cache.lookup(listOf("app/deleted"), defer = false).single())
  }

  @Test fun prefetchCapsTheNumberOfPendingKeys() {
    val queued = ArrayDeque<Runnable>()
    val queries = mutableListOf<List<String>>()
    val cache = LookupCache(
      executor = { queued.addLast(it) },
      fetch = { keys: List<String> ->
        queries.add(keys)
        keys.map { LookupMapping(it, it) }
      },
      onFailure = { throw AssertionError(it) },
      pendingCapacity = 2,
    )

    val keys = listOf("first", "first", "second", "third")
    assertEquals(List(keys.size) { LookupResult.Deferred }, cache.lookup(keys, defer = true))
    queued.removeFirst().run()
    assertEquals(listOf(listOf("first", "second")), queries)
    assertEquals(LookupResult.Deferred, cache.lookup(listOf("third"), defer = true).single())
    queued.removeFirst().run()
    assertEquals(listOf("third"), queries.last())
  }

  @Test fun criticalLookupsReturnWhileAnotherThreadIsInsideTheBackend() {
    val threads = Executors.newFixedThreadPool(2)
    val entered = CountDownLatch(1)
    val release = CountDownLatch(1)
    val cache = LookupCache(
      executor = threads,
      fetch = { keys: List<String> ->
        if ("blocked" in keys) {
          entered.countDown()
          assertTrue(release.await(5, SECONDS))
        }
        keys.map { if (it == "missing") null else LookupMapping(it, it) }
      },
      onFailure = { throw AssertionError(it) },
    )

    try {
      val warm = cache.lookup(listOf("warm", "missing"), defer = false)
      val background = threads.submit<List<LookupResult>> {
        cache.lookup(listOf("blocked"), defer = false)
      }
      assertTrue(entered.await(2, SECONDS))
      val critical = threads.submit<List<LookupResult>> {
        cache.lookup(listOf("warm", "missing", "another"), defer = true)
      }
      assertEquals(warm + LookupResult.Deferred, critical.get(2, SECONDS))
      release.countDown()
      assertEquals(LookupStatus.FOUND, background.get(2, SECONDS).single().status)
    } finally {
      release.countDown()
      threads.shutdownNow()
    }
  }
}
