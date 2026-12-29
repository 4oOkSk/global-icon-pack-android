package com.richardluo.globalIconPack.utils

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async

/** Each key shares one producer. A cleared or failed task cannot publish into a later generation. */
internal class CoalescingCache<K : Any, V : Any>(
  private val scope: CoroutineScope,
  private val get: (K) -> V?,
  private val put: (K, V) -> Unit,
  private val evictAll: () -> Unit,
) {
  private val tasks = mutableMapOf<K, Deferred<V>>()

  suspend fun load(key: K, produce: suspend () -> V): V {
    val task = synchronized(tasks) {
      get(key)?.let { return it }
      tasks[key] ?: create(key, produce)
    }
    return task.await()
  }

  private fun create(key: K, produce: suspend () -> V): Deferred<V> {
    lateinit var task: Deferred<V>
    task = scope.async(start = CoroutineStart.LAZY) {
      val value = produce()
      synchronized(tasks) { if (tasks[key] === task) put(key, value) }
      value
    }
    tasks[key] = task
    task.invokeOnCompletion {
      synchronized(tasks) { if (tasks[key] === task) tasks.remove(key) }
    }
    return task
  }

  fun clear() = synchronized(tasks) {
    tasks.clear()
    evictAll()
  }
}
