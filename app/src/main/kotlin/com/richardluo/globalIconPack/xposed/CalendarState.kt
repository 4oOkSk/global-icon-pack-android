package com.richardluo.globalIconPack.xposed

import java.lang.reflect.Method
import java.util.Optional
import java.util.concurrent.ConcurrentHashMap

/** Launcher state changed from String to PersistedItemState; preserve unknown OEM types. */
internal class CalendarState(private val onUnsupported: (Class<*>) -> Unit = {}) {
  private val methods = ConcurrentHashMap<Class<*>, Optional<Method>>()

  internal fun methodFor(type: Class<*>): Optional<Method> = methods.computeIfAbsent(type) {
    val method = runCatching {
      it.getDeclaredMethod("withAdditionalValues", Array<String>::class.java)
        .takeIf { candidate -> it.isAssignableFrom(candidate.returnType) }
        ?.apply { isAccessible = true }
    }.getOrNull()
    if (method == null) onUnsupported(it)
    Optional.ofNullable(method)
  }

  fun withDay(state: Any, dayOffset: Int): Any {
    if (state is String) return "$state $dayOffset"
    val method = methodFor(state.javaClass).orElse(null) ?: return state
    return runCatching {
      method.invoke(state, arrayOf(dayOffset.toString()))?.takeIf { state.javaClass.isInstance(it) }
        ?: state
    }.getOrDefault(state)
  }
}
