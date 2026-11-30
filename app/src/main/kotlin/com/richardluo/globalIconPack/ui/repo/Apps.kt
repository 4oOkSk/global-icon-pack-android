package com.richardluo.globalIconPack.ui.repo

import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import com.richardluo.globalIconPack.MyApplication
import com.richardluo.globalIconPack.iconPack.source.getComponentName
import com.richardluo.globalIconPack.ui.model.AppCompInfo
import com.richardluo.globalIconPack.utils.Logger
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.shareIn

object Apps {
  @OptIn(DelicateCoroutinesApi::class)
  val flow =
    flow {
        val app = MyApplication.context
        var lastApps = Array<List<AppCompInfo>>(2) { emptyList() }
        InstalledAppsMonitor.flow.collect {
          val pm = app.packageManager
          val installed = try {
            pm.getInstalledApplications(PackageManager.MATCH_UNINSTALLED_PACKAGES)
          } catch (e: Exception) {
            // The cross-user query can throw if the system-server bypass is unavailable.
            Logger.logE(e)
            emit(lastApps)
            return@collect
          }

          val groups = Array(2) { mutableListOf<AppCompInfo>() }
          installed.forEach { info ->
            val pkg = info.packageName
            if (pkg.isNullOrEmpty()) {
              Logger.logE("Installed app record has no package name")
              return@forEach
            }
            val compInfo = try {
              AppCompInfo(app, info)
            } catch (e: Exception) {
              Logger.logE(IllegalStateException("Unable to load app label for $pkg", e))
              AppCompInfo(getComponentName(pkg), pkg, info)
            }
            val group = if (info.flags and ApplicationInfo.FLAG_SYSTEM != 0) 1 else 0
            groups[group].add(compInfo)
          }
          lastApps = Array(groups.size) { groups[it].distinct().sortedBy { app -> app.label } }
          emit(lastApps)
        }
      }
      .flowOn(Dispatchers.IO)
      .shareIn(
        GlobalScope,
        started =
          SharingStarted.WhileSubscribed(
            stopTimeoutMillis = 60 * 1000,
            replayExpirationMillis = 60 * 1000,
          ),
        replay = 1,
      )

  suspend fun getAll() = flow.first().let { it[0] + it[1] }

  suspend fun getAllWithShortcuts() =
    getAll().map { it.componentName.packageName }.let { it + it.map { "$it@" } }
}
