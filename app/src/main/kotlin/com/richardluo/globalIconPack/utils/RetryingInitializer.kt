package com.richardluo.globalIconPack.utils

import java.util.concurrent.atomic.AtomicBoolean

/** One initialization at a time; callers never wait for another thread's disk access or IPC. */
internal class RetryingInitializer<T : Any>(
  private val nowMillis: () -> Long,
  private val execute: (Runnable) -> Unit,
  private val retryDelayMillis: Long = 5_000,
) {
  @Volatile private var value: T? = null
  @Volatile private var retryAt = 0L
  private val loading = AtomicBoolean(false)
  private val readyListeners = LinkedHashSet<() -> Unit>()

  /** Registers for the first successful publication. A value already published needs no callback. */
  fun addOnReadyListener(listener: () -> Unit): () -> Unit {
    val registration = { listener() }
    synchronized(readyListeners) {
      if (value != null) return {}
      readyListeners.add(registration)
    }
    return { synchronized(readyListeners) { readyListeners.remove(registration) } }
  }

  fun peek(): T? = value

  fun get(defer: Boolean, onFailure: (Throwable) -> Unit, create: () -> T?): T? {
    value?.let { return it }
    if (nowMillis() < retryAt || !loading.compareAndSet(false, true)) return null
    // Another initializer may have finished between the first read and the claim.
    if (value != null || nowMillis() < retryAt) {
      loading.set(false)
      return value
    }
    val task = Runnable {
      var listeners = emptyList<() -> Unit>()
      try {
        val result = create()
        if (result != null) synchronized(readyListeners) {
          value = result
          listeners = readyListeners.toList()
          readyListeners.clear()
        }
      } catch (error: Throwable) {
        onFailure(error)
      } finally {
        if (value == null) retryAt = nowMillis() + retryDelayMillis
        loading.set(false)
      }
      listeners.forEach { listener -> runCatching(listener).onFailure(onFailure) }
    }
    if (defer) {
      try {
        execute(task)
      } catch (error: Throwable) {
        retryAt = nowMillis() + retryDelayMillis
        loading.set(false)
        onFailure(error)
      }
    } else task.run()
    return value
  }
}
