package com.richardluo.globalIconPack.xposed

import java.lang.ref.WeakReference
import java.time.LocalDate
import java.util.WeakHashMap
import java.util.concurrent.Executor
import java.util.concurrent.RejectedExecutionException

internal class NotificationIconCoordinator<T : Any, V : Any>(
  private val executor: Executor,
  private val load: (Key) -> LoadResult<V>,
  private val post: (T, Runnable) -> Unit,
  private val nowMillis: () -> Long,
  private val today: () -> LocalDate = LocalDate::now,
  private val onFailure: (Throwable) -> Unit = {},
  private val onQueueFull: () -> Unit = {},
) {
  data class IconRequest(val packageName: String, val density: Int)

  data class Key(val request: IconRequest, val resourceGeneration: Int)

  sealed interface LoadResult<out V> {
    data class Found<V>(val value: V, val calendarDay: LocalDate? = null) : LoadResult<V>

    data object NotFound : LoadResult<Nothing>

    data object Deferred : LoadResult<Nothing>
  }

  private class Binding<T>(
    val notificationKey: String,
    val request: IconRequest,
    val currentKey: (T) -> String?,
    val refresh: (T) -> Unit,
  ) {
    var calendar = false
    var deferred = false
  }

  private val lock = Any()
  private val bound = WeakHashMap<T, Binding<T>>()
  private val values = LinkedHashMap<Key, LoadResult.Found<V>>(64, 0.75f, true)
  private val misses = LinkedHashMap<Key, Long>(64, 0.75f, true)
  private val pending = mutableSetOf<Key>()
  private var resourceGeneration = 0
  private var sourceReadyCount = 0L

  // Both callbacks receive the target at invocation time, so neither needs to capture it.
  fun bind(
    target: T,
    notificationKey: String,
    request: IconRequest,
    currentKey: (T) -> String?,
    refresh: (T) -> Unit,
  ) {
    synchronized(lock) { bound[target] = Binding(notificationKey, request, currentKey, refresh) }
  }

  fun unbind(target: T) {
    synchronized(lock) { bound.remove(target) }
  }

  fun get(request: IconRequest, loadInline: Boolean = false, target: T? = null): V? {
    val key: Key
    val readyCount: Long
    synchronized(lock) {
      key = Key(request, resourceGeneration)
      val binding = target?.let(bound::get)?.takeIf { it.request == request }
      values[key]?.let { hit ->
        if (hit.calendarDay == null || hit.calendarDay == today()) {
          binding?.calendar = hit.calendarDay != null
          binding?.deferred = false
          return hit.value
        }
        values.remove(key)
      }
      misses[key]?.let { expires ->
        if (expires > nowMillis()) {
          binding?.deferred = false
          return null
        }
        misses.remove(key)
      }
      readyCount = sourceReadyCount
      if (!pending.add(key)) return null
    }

    if (loadInline) return loadAndPublish(key, readyCount, target)
    try {
      executor.execute { loadAndPublish(key, readyCount, null) }
    } catch (_: RejectedExecutionException) {
      val retry = synchronized(lock) {
        pending.remove(key)
        var hasBinding = false
        if (resourceGeneration == key.resourceGeneration) {
          for (binding in bound.values) {
            if (binding.request != request) continue
            binding.deferred = true
            hasBinding = true
          }
        }
        hasBinding
      }
      if (retry) onQueueFull()
    } catch (e: Throwable) {
      synchronized(lock) { pending.remove(key) }
      onFailure(e)
    }
    return null
  }

  private fun loadAndPublish(key: Key, readyCount: Long, inlineTarget: T?): V? {
    var result: LoadResult<V>? = null
    var refresh = emptyList<Pair<WeakReference<T>, Binding<T>>>()
    try {
      if (synchronized(lock) { key.resourceGeneration == resourceGeneration }) result = load(key)
    } catch (e: Throwable) {
      onFailure(e)
    } finally {
      synchronized(lock) {
        pending.remove(key)
        if (key.resourceGeneration != resourceGeneration) {
          result = null
        } else {
          when (val loaded = result) {
            is LoadResult.Found -> {
              val currentDay = loaded.calendarDay == null || loaded.calendarDay == today()
              if (currentDay) values.putBounded(key, loaded)
              else result = null
              refresh = bindings { target, binding ->
                if (binding.request != key.request) return@bindings false
                binding.calendar = loaded.calendarDay != null
                binding.deferred = false
                !currentDay || target !== inlineTarget
              }
            }
            LoadResult.NotFound -> {
              misses.putBounded(key, nowMillis() + 30_000)
              for (binding in bound.values) {
                if (binding.request == key.request) binding.deferred = false
              }
            }
            LoadResult.Deferred -> {
              refresh = bindings { _, binding ->
                if (binding.request != key.request) return@bindings false
                binding.deferred = true
                readyCount != sourceReadyCount
              }
            }
            null -> Unit
          }
        }
      }
    }
    dispatch(refresh)
    return (result as? LoadResult.Found<V>)?.value
  }

  fun sourceReady() {
    val refresh = synchronized(lock) {
      sourceReadyCount++
      bindings { _, binding -> binding.deferred }
    }
    dispatch(refresh)
  }

  fun retryDeferred() {
    dispatch(synchronized(lock) { bindings { _, binding -> binding.deferred } })
  }

  fun resourcesUpdated(generation: Int) {
    val refresh = synchronized(lock) {
      if (generation <= resourceGeneration) return
      resourceGeneration = generation
      values.clear()
      misses.clear()
      bindings { _, _ -> true }
    }
    dispatch(refresh)
  }

  fun dayChanged() {
    val refresh = synchronized(lock) {
      val day = today()
      values.entries.removeAll { it.value.calendarDay?.let { cached -> cached != day } == true }
      bindings { _, binding -> binding.calendar }
    }
    dispatch(refresh)
  }

  private inline fun bindings(select: (T, Binding<T>) -> Boolean): List<Pair<WeakReference<T>, Binding<T>>> {
    if (bound.isEmpty()) return emptyList()
    return bound.mapNotNull { (target, binding) ->
      if (select(target, binding)) WeakReference(target) to binding else null
    }
  }

  private fun dispatch(refresh: List<Pair<WeakReference<T>, Binding<T>>>) {
    for ((reference, binding) in refresh) {
      val target = reference.get() ?: continue
      runCatching {
        post(target, Runnable {
          runCatching {
            val view = reference.get() ?: return@Runnable
            if (synchronized(lock) { bound[view] === binding } &&
              binding.currentKey(view) == binding.notificationKey
            ) binding.refresh(view)
          }.onFailure(onFailure)
        })
      }.onFailure(onFailure)
    }
  }

  private fun <R> LinkedHashMap<Key, R>.putBounded(key: Key, value: R) {
    put(key, value)
    if (size > 64) remove(keys.first())
  }
}
