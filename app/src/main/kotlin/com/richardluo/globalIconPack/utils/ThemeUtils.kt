package com.richardluo.globalIconPack.utils

import android.app.Application
import android.content.res.Configuration
import android.os.Build
import com.richardluo.globalIconPack.reflect.Resources
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean

data class ThemeSig(val night: Int, val seq: Int)

fun currentThemeSig(context: Application): ThemeSig? {
  val c = context.resources?.configuration ?: return null
  return ThemeSig(
    c.uiMode and Configuration.UI_MODE_NIGHT_MASK,
    Resources.getAssetsSeq(c) ?: 0,
  )
}

class ThemeColorMonitor internal constructor(private val readAssetsSeq: () -> Int?) {
  constructor(context: Application) : this({
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Resources.getAssetsSeq(context.resources)
    else null
  })

  @Volatile private var assetsSeq: Int? = readAssetsSeq()
  private val updating = AtomicBoolean(false)
  private val refreshRequests = ConcurrentLinkedQueue<() -> Unit>()

  fun forceRefresh(doUpdate: () -> Unit) = update({}, doUpdate)

  fun update(doUpdate: () -> Unit) = update(null, doUpdate)

  internal fun update(onRefreshed: (() -> Unit)?, doUpdate: () -> Unit) {
    if (onRefreshed != null) refreshRequests.add(onRefreshed)
    while (refreshRequests.isNotEmpty() || assetsSeq != readAssetsSeq()) {
      // A resource rebuild can need Android locks held by a concurrent caller.
      if (!updating.compareAndSet(false, true)) return
      try {
        val completions = buildList {
          while (true) add(refreshRequests.poll() ?: break)
        }
        try {
          val observedSeq = readAssetsSeq()
          if (completions.isNotEmpty() || assetsSeq != observedSeq) {
            doUpdate()
            assetsSeq = observedSeq
          }
        } catch (error: Throwable) {
          // Retry only on the next request; never spin on a failing resource loader.
          refreshRequests.addAll(completions)
          throw error
        }
        completions.forEach { it() }
      } finally {
        updating.set(false)
      }
      // Recheck after releasing ownership so a caller racing the release can also claim it.
    }
  }
}
