package com.richardluo.globalIconPack.iconPack

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.StrictMode
import android.util.Log
import androidx.core.net.toUri
import com.richardluo.globalIconPack.BuildConfig
import com.richardluo.globalIconPack.utils.Logger.TAG
import com.richardluo.globalIconPack.utils.SingletonManager.tryGet
import com.richardluo.globalIconPack.utils.asType
import com.richardluo.globalIconPack.utils.getOrNull
import com.richardluo.globalIconPack.utils.retryLazy
import com.richardluo.globalIconPack.utils.unflattenFromString

class IconPackProvider : ContentProvider() {
  companion object {
    const val AUTHORITIES = "${BuildConfig.APPLICATION_ID}.IconPackProvider"
    val ICON = "content://$AUTHORITIES/ICON".toUri()
    val FALLBACK = "content://$AUTHORITIES/FALLBACK".toUri()
  }

  private val iconPackDB: IconPackDB? by retryLazy {
    tryGet {
      runCatching { IconPackDB(context?.applicationContext.asType() ?: return@runCatching null) }
        .getOrNull { Log.e(TAG, "", it) }
    }
  }

  override fun onCreate() = true

  override fun query(
    uri: Uri,
    projection: Array<out String>?,
    selection: String?,
    selectionArgs: Array<out String>?,
    sortOrder: String?,
  ): Cursor? {
    val args: Array<out String?> = selectionArgs ?: return null
    when (uri) {
      FALLBACK -> if (args.size != 1) return null
      ICON -> if (args.size !in 3..(2 + MAX_ICON_QUERY_KEYS)) return null
      else -> return null
    }
    val pack = args[0] ?: return null
    if (!isValidIconPackName(pack)) return null
    val components = if (uri == ICON) {
      (2 until args.size).map { args[it]?.let(::unflattenFromString) ?: return null }
    } else emptyList()
    return strictModeAllowThreadDiskReads {
      runCatching {
        val db = iconPackDB ?: return null
        synchronized(db) {
          if (!db.isKnownPack(pack)) return null
          if (uri == FALLBACK) db.getFallbackSettings(pack)
          else db.getIcon(pack, components, args[1].toBoolean())
        }
      }
        .getOrNull { Log.e(TAG, "", it) }
    }
  }

  override fun getType(uri: Uri): String? = null

  override fun insert(uri: Uri, values: ContentValues?): Uri? = null

  override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

  override fun update(
    uri: Uri,
    values: ContentValues?,
    selection: String?,
    selectionArgs: Array<out String>?,
  ): Int = 0
}

internal const val MAX_ICON_QUERY_KEYS = 500

private inline fun <T> strictModeAllowThreadDiskReads(block: () -> T): T {
  val oldPolicy = StrictMode.allowThreadDiskReads()
  return try {
    block()
  } finally {
    StrictMode.setThreadPolicy(oldPolicy)
  }
}
