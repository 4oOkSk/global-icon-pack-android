package com.richardluo.globalIconPack.iconPack.source

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean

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
  // Publish one immutable result per entry. Aliases and repeated hits share it.
  private val positive = ConcurrentHashMap<K, LookupResult>()
  private val negative = ConcurrentHashMap.newKeySet<K>()
  private val negativeOrder = LinkedHashSet<K>()
  private val entries = ConcurrentHashMap<Int, V>()
  private val publicationLock = Any()
  private var nextId = 0

  // Bounded by pendingCapacity, with at most one drain waiting in the executor.
  private val pendingLock = Any()
  private var pending = LinkedHashSet<K>()
  private val scheduled = AtomicBoolean(false)

  fun entry(id: Int): V? = entries[id]

  private fun cached(key: K): LookupResult? =
    positive[key] ?: if (key in negative) LookupResult.NotFound else null

  fun lookupOne(key: K, defer: Boolean): LookupResult {
    cached(key)?.let { return it }
    if (defer) {
      synchronized(pendingLock) { offer(key) }
      schedule()
      return LookupResult.Deferred
    }
    if (keyCost(key) > batchBudget) return LookupResult.Deferred
    return try {
      val row = fetch(listOf(key)) ?: return LookupResult.Deferred
      require(row.size == 1)
      synchronized(publicationLock) { publish(key, row[0]) }
    } catch (error: Exception) {
      onFailure(error)
      LookupResult.Deferred
    }
  }

  fun lookup(keys: List<K>, defer: Boolean): List<LookupResult> {
    val results = ArrayList<LookupResult>(keys.size)
    var misses: LinkedHashSet<K>? = null
    for (key in keys) {
      val hit = cached(key)
      if (hit == null) {
        if (misses == null) misses = LinkedHashSet()
        misses.add(key)
      }
      results.add(hit ?: LookupResult.Deferred)
    }
    if (misses == null) return results
    if (defer) {
      synchronized(pendingLock) {
        for (key in misses) {
          if (pending.size == pendingCapacity) break
          offer(key)
        }
      }
      schedule()
    } else {
      val resolved = mutableMapOf<K, LookupResult>()
      load(misses) { key, result -> resolved[key] = result }
      for (i in results.indices) if (results[i] === LookupResult.Deferred) {
        results[i] = resolved[keys[i]] ?: cached(keys[i]) ?: LookupResult.Deferred
      }
    }
    return results
  }

  private fun offer(key: K) {
    if (pending.size < pendingCapacity && keyCost(key) <= batchBudget) pending.add(key)
  }

  private fun schedule() {
    if (scheduled.get() || synchronized(pendingLock) { pending.isEmpty() } ||
      !scheduled.compareAndSet(false, true)) return
    try {
      executor.execute {
        try {
          val batch = synchronized(pendingLock) { pending.also { pending = LinkedHashSet() } }
          load(batch)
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

  private fun load(keys: Set<K>, onResult: (K, LookupResult) -> Unit = { _, _ -> }) {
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

  private fun batches(keys: Set<K>) = sequence {
    var batch = mutableListOf<K>()
    var remaining = batchBudget
    for (key in keys) {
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
    positive[key]?.let { return it }
    if (row != null) {
      val result = positive[row.key] ?: run {
        val id = nextId++
        entries[id] = row.value
        LookupResult.found(id)
      }.also {
        positive[row.key] = it
        forgetMiss(row.key)
      }
      if (key != row.key) {
        positive[key] = result
        forgetMiss(key)
      }
      return result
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
