package com.richardluo.globalIconPack.utils

import androidx.collection.LruCache
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskMapTest {
  @Test fun failedAndCancelledLoadsAreRemovedAndCanRetry() {
    runBlocking {
      val cache = LruCache<String, String>(1)
      val tasks = mutableMapOf<String, Deferred<String>>()
      val failure = IllegalStateException("failed")
      val failed = CompletableDeferred<String>().apply { completeExceptionally(failure) }
      val actual = runCatching { cache.getOrPut("icon", tasks) { failed } }.exceptionOrNull()
      assertTrue(actual is IllegalStateException)
      assertEquals(failure.message, actual?.message)
      assertTrue(tasks.isEmpty())

      val cancelled = CompletableDeferred<String>().apply { cancel() }
      assertTrue(runCatching { cache.getOrPut("icon", tasks) { cancelled } }.isFailure)
      assertTrue(tasks.isEmpty())

      assertEquals("ready", cache.getOrPut("icon", tasks) { CompletableDeferred("ready") })
      assertTrue(tasks.isEmpty())
      assertEquals("ready", cache.getOrPut("icon", tasks) { error("Already cached") })
    }
  }

  @Test fun aCancelledWaiterLeavesAnActiveSharedLoadAndItsLaterFailureClearsIt() {
    runBlocking {
      val cache = LruCache<String, String>(1)
      val tasks = mutableMapOf<String, Deferred<String>>()
      val pending = CompletableDeferred<String>()
      val waiter = launch(start = CoroutineStart.UNDISPATCHED) {
        cache.getOrPut("icon", tasks) { pending }
      }
      waiter.cancelAndJoin()
      assertSame(pending, tasks["icon"])
      pending.completeExceptionally(IllegalStateException("failed without a waiter"))
      assertTrue(tasks.isEmpty())
      assertEquals("retried", cache.getOrPut("icon", tasks) { CompletableDeferred("retried") })
    }
  }
}
