package com.richardluo.globalIconPack.ui.utils

import android.content.Context
import android.util.Log
import android.widget.Toast
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.SaverScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.richardluo.globalIconPack.utils.Logger.TAG
import com.topjohnwu.superuser.Shell
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

@Composable fun <T> StateFlow<T>.getValue() = collectAsStateWithLifecycle().value

@Composable fun <T> Flow<T>.getValue(init: T) = collectAsStateWithLifecycle(init).value

suspend inline fun <R> runCatchingToast(
  context: Context,
  crossinline message: (Throwable) -> String = { it.toString() },
  onFailure: (Throwable) -> Unit = {},
  block: suspend () -> R,
) =
  try {
      Result.success(block())
    } catch (e: CancellationException) {
      throw e
    } catch (e: Throwable) {
      Result.failure(e)
    }
    .onFailure {
      Log.e(TAG, "", it)
      withContext(Dispatchers.Main) {
        Toast.makeText(context, message(it), Toast.LENGTH_LONG).show()
      }
      onFailure(it)
    }

inline fun <R> runCatchingToastOnMain(
  context: Context,
  crossinline message: (Throwable) -> String = { it.toString() },
  block: () -> R,
) =
  runCatching(block).onFailure {
    Log.e(TAG, "", it)
    Toast.makeText(context, message(it), Toast.LENGTH_LONG).show()
  }

val Shell.Result.msg: String
  get() = "code: $code err: ${err.joinToString("\n")} out: ${out.joinToString("\n")}"

fun Shell.Result.throwOnFail(prefixMsg: String) {
  if (!isSuccess) throw Exception("$prefixMsg: $msg")
}

class ConsumablePadding(
  var start: Dp = 0.dp,
  var top: Dp = 0.dp,
  var end: Dp = 0.dp,
  var bottom: Dp = 0.dp,
) {
  fun consumeTop() = PaddingValues(top = top).also { top = 0.dp }

  fun consumeBottom() = PaddingValues(bottom = bottom).also { bottom = 0.dp }

  fun consumeBottomValue() = bottom.also { bottom = 0.dp }

  fun consume() =
    PaddingValues(start, top, end, bottom).also {
      start = 0.dp
      top = 0.dp
      end = 0.dp
      bottom = 0.dp
    }
}

fun PaddingValues.consumable() =
  ConsumablePadding(
    start = calculateStartPadding(LayoutDirection.Ltr),
    top = calculateTopPadding(),
    end = calculateEndPadding(LayoutDirection.Ltr),
    bottom = calculateBottomPadding(),
  )

fun PaddingValues.newPadding(block: ConsumablePadding.() -> Unit) =
  consumable().apply(block).consume()

fun <T, K, V> mapSaver(
  save: SaverScope.(value: T) -> Map<K, V>,
  restore: (Map<K, V>) -> T?,
): Saver<T, out Any> =
  @Suppress("UNCHECKED_CAST")
  listSaver(
    save = {
      mutableListOf<Any?>().apply {
        save(it).forEach { entry ->
          add(entry.key)
          add(entry.value)
        }
      }
    },
    restore = { list ->
      val map = mutableMapOf<K, V>()
      check(list.size.rem(2) == 0) { "non-zero remainder" }
      var index = 0
      while (index < list.size) {
        val key = list[index] as K
        val value = list[index + 1] as V
        map[key] = value
        index += 2
      }
      restore(map)
    },
  )

fun <K, V, M : Map<K, V>> mapSaver(toOriginal: (Map<K, V>) -> M) =
  mapSaver(save = { it }, restore = { toOriginal(it) })

fun <K, V> Map<K, V>.toMutableStateMap() = SnapshotStateMap<K, V>().also { it.putAll(this.toMap()) }
