package com.richardluo.globalIconPack.iconPack.source

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

internal data class LookupMapping<K, V>(val key: K, val value: V)

/** Publishes complete lookups, and coalesces a bounded number of misses from critical threads. */
internal class LookupCache<K : Any, V : Any>(
  private val executor: Executor,
  private val fetch: (List<K>) -> List<LookupMapping<K, V>?>?,
  private val onFailure: (Exception) -> Unit,
  private val negativeCapacity: Int = 2_048,
  private val pendingCapacity: Int = 1_024,
  private val batchSize: Int = 500,
  private val batchBudget: Int = Int.MAX_VALUE,
  private val keyCost: (K) -> Int = { 1 },
) {
  private val positive = ConcurrentHashMap<K, Int>()
  private val negative = ConcurrentHashMap.newKeySet<K>()
  private val negativeOrder = LinkedHashSet<K>()
  private val entries = ConcurrentHashMap<Int, V>()
  private val publicationLock = Any()
  private var nextId = 0

  // Bounded by pendingCapacity, with at most one drain waiting in the executor.
  private val pending = AtomicReference<Set<K>>(emptySet())
  private val scheduled = AtomicBoolean(false)

  fun entry(id: Int): V? = entries[id]

  private fun cached(key: K): LookupResult? =
    positive[key]?.let(LookupResult::found)
      ?: if (key in negative) LookupResult.NotFound else null

  fun lookup(keys: List<K>, defer: Boolean): List<LookupResult> {
    val results = keys.map(::cached)
    val misses = keys.indices.mapNotNull { if (results[it] == null) keys[it] else null }
    if (misses.isEmpty()) return results.filterNotNull()
    if (defer) {
      enqueue(misses)
      return results.map { it ?: LookupResult.Deferred }
    }
    val resolved = mutableMapOf<K, LookupResult>()
    load(misses) { key, result -> resolved[key] = result }
    return results.mapIndexed { index, result ->
      val key = keys[index]
      result ?: resolved[key] ?: cached(key) ?: LookupResult.Deferred
    }
  }

  private fun enqueue(keys: List<K>) {
    while (true) {
      val previous = pending.get()
      if (previous.size == pendingCapacity) break
      val next = LinkedHashSet(previous)
      for (key in keys) {
        if (keyCost(key) <= batchBudget) next.add(key)
        if (next.size == pendingCapacity) break
      }
      if (next.size == previous.size) break
      if (pending.compareAndSet(previous, next)) break
    }
    schedule()
  }

  private fun schedule() {
    if (pending.get().isEmpty() || !scheduled.compareAndSet(false, true)) return
    try {
      executor.execute {
        try {
          load(pending.getAndSet(emptySet()))
        } finally {
          scheduled.set(false)
          schedule()
        }
      }
    } catch (error: Exception) {
      scheduled.set(false)
      onFailure(error)
    }
  }

  private fun load(keys: Collection<K>, onResult: (K, LookupResult) -> Unit = { _, _ -> }) {
    // Query and decode the cursor before acquiring the publication lock.
    try {
      for (batch in batches(keys)) {
        val rows = fetch(batch) ?: return
        require(rows.size == batch.size)
        synchronized(publicationLock) {
          batch.forEachIndexed { index, key -> onResult(key, publish(key, rows[index])) }
        }
      }
    } catch (error: Exception) {
      onFailure(error)
    }
  }

  private fun batches(keys: Collection<K>) = sequence {
    var batch = mutableListOf<K>()
    var remaining = batchBudget
    for (key in keys.toSet()) {
      if (cached(key) != null) continue
      val cost = keyCost(key)
      if (cost > batchBudget) continue
      if (batch.size == batchSize || cost > remaining) {
        yield(batch)
        batch = mutableListOf()
        remaining = batchBudget
      }
      batch.add(key)
      remaining -= cost
    }
    if (batch.isNotEmpty()) yield(batch)
  }

  private fun publish(key: K, row: LookupMapping<K, V>?): LookupResult {
    positive[key]?.let { return LookupResult.found(it) }
    if (row != null) {
      val id = positive[row.key] ?: (nextId++).also {
        entries[it] = row.value
        positive[row.key] = it
        forgetMiss(row.key)
      }
      positive[key] = id
      forgetMiss(key)
      return LookupResult.found(id)
    } else if (negativeCapacity > 0 && negativeOrder.add(key)) {
      if (negativeOrder.size > negativeCapacity) forgetMiss(negativeOrder.first())
      negative.add(key)
    }
    return LookupResult.NotFound
  }

  private fun forgetMiss(key: K) {
    negative.remove(key)
    negativeOrder.remove(key)
  }
}
