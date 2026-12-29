package com.richardluo.globalIconPack.ui.repo

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import com.richardluo.globalIconPack.MyApplication
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.shareIn

object InstalledAppsMonitor {
  val flow =
    callbackFlow {
        val app = MyApplication.context
        val packageChangeReceiver =
          object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent?) {
              trySend(Unit)
            }
          }
        app.registerReceiver(
          packageChangeReceiver,
          IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addDataScheme("package")
          },
        )
        packageChangeReceiver.onReceive(app, null)
        awaitClose { app.unregisterReceiver(packageChangeReceiver) }
      }
      .conflate()
      .shareIn(MyApplication.applicationScope, started = SharingStarted.WhileSubscribed(), replay = 1)
}
