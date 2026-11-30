package com.richardluo.globalIconPack.iconPack

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.richardluo.globalIconPack.MyApplication
import com.richardluo.globalIconPack.Pref
import com.richardluo.globalIconPack.get
import com.richardluo.globalIconPack.ui.viewModel.createIconPackCacheWithThemeAware
import com.richardluo.globalIconPack.utils.Logger.logE
import com.richardluo.globalIconPack.utils.SingletonManager.get
import com.richardluo.globalIconPack.utils.WorldPreference
import java.util.concurrent.Executors
import kotlin.getValue

class IconPackUpdateReceiver : BroadcastReceiver() {
  private val iconPackDB by get { IconPackDB(MyApplication.context) }
  private val iconPackCache by get { createIconPackCacheWithThemeAware(MyApplication.context) }

  override fun onReceive(context: Context, intent: Intent) {
    if (intent.action != Intent.ACTION_PACKAGE_REPLACED) return
    val pack = intent.data?.schemeSpecificPart ?: return
    val pending = goAsync()
    try {
      updates.execute {
        try {
          if (pack == WorldPreference.getInApp().get(Pref.ICON_PACK)) {
            iconPackCache.delete(pack)
            iconPackDB.onIconPackChange(iconPackCache[pack])
          }
        } catch (error: Exception) {
          logE(error)
        } finally {
          pending.finish()
        }
      }
    } catch (error: Exception) {
      pending.finish()
      logE(error)
    }
  }

  private companion object {
    val updates = Executors.newSingleThreadExecutor()
  }
}
