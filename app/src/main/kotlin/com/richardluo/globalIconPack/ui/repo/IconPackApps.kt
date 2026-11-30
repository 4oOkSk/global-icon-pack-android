package com.richardluo.globalIconPack.ui.repo

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import com.richardluo.globalIconPack.MyApplication
import com.richardluo.globalIconPack.ui.isAndroidPackageName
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
import kotlinx.coroutines.withContext

data class IconPackApp(val label: String, val icon: Drawable)

object IconPackApps {
  private val themeActions = listOf(
    "app.lawnchair.icons.THEMED_ICON",
    "org.adw.ActivityStarter.THEMES",
    "com.novalauncher.THEME",
    "org.adw.launcher.THEMES",
  )

  @OptIn(DelicateCoroutinesApi::class)
  val flow =
    flow {
        val pm = MyApplication.context.packageManager
        val applicationsByAction = mutableMapOf<String, List<ApplicationInfo>>()
        InstalledAppsMonitor.flow.collect {
          themeActions.forEach { action ->
            queryApplications(pm, action)?.let { applicationsByAction[action] = it }
          }
          emit(
            applicationsByAction.values.flatten().distinctBy { it.packageName }
              .mapNotNull { app ->
                val pkg = app.packageName
                val label = try {
                  app.loadLabel(pm).toString()
                } catch (e: Exception) {
                  Logger.logE(IllegalStateException("Unable to load icon pack label for $pkg", e))
                  pkg
                }
                val icon = try {
                  app.loadIcon(pm)
                } catch (e: Exception) {
                  Logger.logE(IllegalStateException("Unable to load icon pack icon for $pkg", e))
                  runCatching { pm.defaultActivityIcon }.onFailure(Logger::logE).getOrNull()
                }
                icon?.let { pkg to IconPackApp(label, it) }
              }
              .toMap()
          )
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

  suspend fun get() = flow.first()

  suspend fun isInstalledIconPack(pkg: String) = withContext(Dispatchers.IO) {
    if (!isAndroidPackageName(pkg)) return@withContext false
    val pm = MyApplication.context.packageManager
    themeActions.any { action ->
      queryApplications(pm, action, pkg)?.any { it.packageName == pkg } == true
    }
  }

  // A partial package query must never be taken as evidence that a pack was uninstalled.
  fun getInstalledPackagesForCleanup(): Set<String>? =
    try {
      MyApplication.context.packageManager.getInstalledApplications(0)
        .mapTo(mutableSetOf()) { checkNotNull(it.packageName) }
    } catch (e: Exception) {
      Logger.logE(e)
      null
    }

  private fun queryApplications(pm: PackageManager, action: String, pkg: String? = null) =
    try {
      pm.queryIntentActivities(Intent(action).setPackage(pkg), 0).mapNotNull { result ->
        val app = result.activityInfo?.applicationInfo
        if (app == null || !isAndroidPackageName(app.packageName.orEmpty())) {
          Logger.logE("Invalid application record for $action")
          null
        } else app
      }
    } catch (e: Exception) {
      Logger.logE(IllegalStateException("Unable to query icon packs for $action", e))
      null
    }
}
