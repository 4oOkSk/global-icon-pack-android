package com.richardluo.globalIconPack.ui.utils

import android.content.SharedPreferences
import androidx.core.content.edit
import com.richardluo.globalIconPack.PrefEntry
import java.util.Collections
import me.zhanghai.compose.preference.MutablePreferences
import me.zhanghai.compose.preference.Preferences

class MapMutablePreferences(map: MutableMap<String, Any> = mutableMapOf()) : MutablePreferences {
  private val map = map.mapValuesTo(mutableMapOf()) { snapshotValue(it.value) }
  @Suppress("UNCHECKED_CAST") override fun <T> get(key: String): T? = map[key] as T?

  override fun asMap(): Map<String, Any> = Collections.unmodifiableMap(map.toMap())

  override fun toMutablePreferences(): MutablePreferences =
    MapMutablePreferences(map.toMutableMap())

  override fun <T> set(key: String, value: T?) {
    if (value != null) {
      map[key] = snapshotValue(value)
    } else {
      map -= key
    }
  }

  override fun clear() {
    map.clear()
  }
}

open class MapPreferences(map: Map<String, Any> = emptyMap()) : Preferences {
  private val map = Collections.unmodifiableMap(map.mapValues { snapshotValue(it.value) })
  @Suppress("UNCHECKED_CAST") override fun <T> get(key: String): T? = map[key] as T?

  override fun asMap(): Map<String, Any> = map

  override fun toMutablePreferences(): MutablePreferences =
    MapMutablePreferences(map.toMutableMap())
}

private fun snapshotValue(value: Any): Any =
  if (value is Set<*>) Collections.unmodifiableSet(value.toSet()) else value

private class InitMapPreferences(map: Map<String, Any> = emptyMap()) : MapPreferences(map)

var SharedPreferences.preferences: Preferences
  get() = @Suppress("UNCHECKED_CAST") InitMapPreferences(all as Map<String, Any>)
  set(value) {
    if (value is InitMapPreferences) return
    edit {
      clear()
      value.asMap().forEach { (key, value) ->
        when (value) {
          is Boolean -> putBoolean(key, value)
          is Int -> putInt(key, value)
          is Long -> putLong(key, value)
          is Float -> putFloat(key, value)
          is String -> putString(key, value)
          is Set<*> -> @Suppress("UNCHECKED_CAST") putStringSet(key, value as Set<String>)
          else -> throw IllegalArgumentException("Unsupported type for value $value")
        }
      }
    }
  }

fun <T> Preferences.get(pair: PrefEntry<T>) = this[pair.key] ?: pair.def
