package com.richardluo.globalIconPack.utils

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart.UNDISPATCHED
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CoalescingCacheTest {
  @Test fun cancellingTheOwnerStopsProducersAndPreventsLateWrites() = runBlocking {
    val owner = CoroutineScope(coroutineContext + SupervisorJob())
    val entered = CompletableDeferred<Unit>()
    val never = CompletableDeferred<String>()
    val cache = CoalescingCache<String, String>(owner, { null }, { _, _ -> error("late put") }, {})
    withTimeout(3000) {
      val waiter = async { cache.load("key") { entered.complete(Unit); never.await() } }
      entered.await()
      owner.cancel()
      waiter.join()
      assertTrue(waiter.isCancelled)
      assertTrue(runCatching { cache.load("key") { "new" } }.exceptionOrNull() is kotlinx.coroutines.CancellationException)
    }
  }

  private fun exercise(block: suspend CoroutineScope.(CoalescingCache<String, String>) -> Unit) = runBlocking {
    val owner = CoroutineScope(coroutineContext + SupervisorJob())
    val values = mutableMapOf<String, String>()
    val cache = CoalescingCache(owner, values::get, { k, v -> values[k] = v }, values::clear)
    try {
      withTimeout(3000) { block(cache) }
    } finally {
      owner.cancel()
    }
  }

  @Test fun cancellingOneConsumerDoesNotCancelTheSharedProducer() = exercise { cache ->
    val release = CompletableDeferred<String>()
    val first = async(start = UNDISPATCHED) { cache.load("key") { release.await() } }
    val second = async(start = UNDISPATCHED) { cache.load("key") { error("duplicate") } }
    first.cancelAndJoin()
    release.complete("icon")
    assertEquals("icon", second.await())
    assertEquals("icon", cache.load("key") { error("cache miss") })
  }

  @Test fun obsoleteCompletionCannotEvictOrPopulateTheNewGeneration() = exercise { cache ->
    val old = CompletableDeferred<String>()
    val new = CompletableDeferred<String>()
    val first = async(start = UNDISPATCHED) { cache.load("key") { old.await() } }
    cache.clear()
    val second = async(start = UNDISPATCHED) { cache.load("key") { new.await() } }
    old.complete("old")
    assertEquals("old", first.await())
    val third = async(start = UNDISPATCHED) { cache.load("key") { error("duplicate") } }
    new.complete("new")
    assertEquals("new", second.await())
    assertEquals("new", third.await())
  }

  @Test fun failureIsRetriableAndIndependentOfOtherKeys() = exercise { cache ->
    assertTrue(runCatching { cache.load("bad") { error("IO") } }.isFailure)
    assertEquals("ok", cache.load("other") { "ok" })
    assertEquals("retry", cache.load("bad") { "retry" })
  }
}
