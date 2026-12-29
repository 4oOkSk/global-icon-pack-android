package com.richardluo.globalIconPack.ui.viewModel

import android.app.Application
import android.content.ComponentName
import android.content.SharedPreferences
import android.content.pm.PackageManager
import androidx.lifecycle.viewModelScope
import com.richardluo.globalIconPack.MODE_PROVIDER
import com.richardluo.globalIconPack.MODE_SHARE
import com.richardluo.globalIconPack.Pref
import com.richardluo.globalIconPack.R
import com.richardluo.globalIconPack.iconPack.BootReceiver
import com.richardluo.globalIconPack.iconPack.IconPackDB
import com.richardluo.globalIconPack.iconPack.IconPackUpdateReceiver
import com.richardluo.globalIconPack.iconPack.KeepAliveService
import com.richardluo.globalIconPack.ui.DatabaseMigration
import com.richardluo.globalIconPack.ui.repo.IconPackApps
import com.richardluo.globalIconPack.ui.utils.ContextVM
import com.richardluo.globalIconPack.ui.utils.ILoadable
import com.richardluo.globalIconPack.ui.utils.Loadable
import com.richardluo.globalIconPack.ui.utils.MapPreferences
import com.richardluo.globalIconPack.ui.utils.get
import com.richardluo.globalIconPack.ui.utils.preferences
import com.richardluo.globalIconPack.ui.utils.runCatchingToast
import com.richardluo.globalIconPack.utils.Logger
import com.richardluo.globalIconPack.utils.SingletonManager.get
import com.richardluo.globalIconPack.utils.WorldPreference
import com.richardluo.globalIconPack.utils.XposedServiceRepo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.zhanghai.compose.preference.Preferences

class MainVM(context: Application) : ContextVM(context), ILoadable by Loadable() {
  private val iconPackDB by get { IconPackDB(context) }
  private val migration = DatabaseMigration(context, { iconPackDB }, ::updateDB)
  // Hold a strong reference to icon pack cache so it never gets recycled before MainVM is destroyed
  private val iconPackCache = get { createIconPackCacheWithThemeAware(context) }.value
  val prefFlow = MutableStateFlow<Preferences>(MapPreferences())
  private val _savedIconPack = MutableStateFlow<String?>(null)
  val savedIconPack = _savedIconPack.asStateFlow()

  val sharedPrefFlow =
    XposedServiceRepo.service
      .map { service ->
        if (service == null) {
          _savedIconPack.value = null
          return@map null
        }
        runCatching {
          WorldPreference.getInApp(service).also { shared ->
            val snapshot = shared.preferences
            prefFlow.value = snapshot
            _savedIconPack.value = snapshot.get(Pref.ICON_PACK)
          }
        }.onFailure {
          Logger.logE(it)
          _savedIconPack.value = null
        }.getOrNull()
      }
      .stateIn(viewModelScope, SharingStarted.Eagerly, null)

  init {
    viewModelScope.launch {
      sharedPrefFlow.collectLatest { shared ->
        shared ?: return@collectLatest
        var applied: Pair<String, String>? = null
        var recoveringFromShare = false
        prefFlow.collect { pref ->
          val mode = pref.get(Pref.MODE)
          val pack = pref.get(Pref.ICON_PACK)
          val selection = mode to pack
          if (selection == applied) {
            savePreferences(shared, pref)
            return@collect
          }
          runLoading {
            val result = runCatchingToast(context, message = {
              if (mode == MODE_SHARE) "${context.getString(R.string.general_error_onShareMode)} ${it.message}"
              else it.toString()
            }) {
              withContext(Dispatchers.IO) {
                when (mode) {
                  MODE_SHARE -> {
                    migration.selectSharedDatabase(pack)
                    configureMode(mode)
                  }
                  MODE_PROVIDER -> {
                    val cleanupFailure = try {
                      migration.selectPrivateDatabase(recoveringFromShare)
                    } finally {
                      if (recoveringFromShare) configureMode(MODE_PROVIDER)
                    }
                    if (!recoveringFromShare) configureMode(mode)
                    runCatchingToast(context) { updateDB(pack) }
                    if (cleanupFailure != null) throw IllegalStateException(
                      context.getString(R.string.migration_restrict_error),
                      cleanupFailure,
                    )
                  }
                  else -> configureMode(mode)
                }
              }
            }
            when {
              result.isSuccess || (mode == MODE_PROVIDER && recoveringFromShare) -> {
                recoveringFromShare = false
                applied = selection
                savePreferences(shared, pref)
              }
              mode == MODE_SHARE -> {
                recoveringFromShare = true
                replaceMode(mode, MODE_PROVIDER)
              }
              else -> {
                val saved = shared.preferences
                val previousMode = applied?.first ?: saved.get(Pref.MODE)
                val previousPack = applied?.second ?: saved.get(Pref.ICON_PACK)
                if (mode != previousMode) {
                  applied = null
                  replaceMode(mode, previousMode)
                } else if (pack != previousPack) {
                  prefFlow.update {
                    if (it.get(Pref.ICON_PACK) != pack || it.get(Pref.MODE) != mode) it
                    else it.toMutablePreferences().apply { set(Pref.ICON_PACK.key, previousPack) }
                  }
                }
              }
            }
          }
        }
      }
    }
  }

  private fun savePreferences(shared: SharedPreferences, preferences: Preferences) {
    shared.preferences = preferences
    _savedIconPack.value = preferences.get(Pref.ICON_PACK)
  }

  private fun replaceMode(expected: String, replacement: String) {
    if (expected == replacement) return
    prefFlow.update {
      if (it.get(Pref.MODE) != expected) it
      else it.toMutablePreferences().apply { set(Pref.MODE.key, replacement) }
    }
  }

  private fun configureMode(mode: String) {
    val provider = mode == MODE_PROVIDER
    if (provider) KeepAliveService.startForeground(context)
    else KeepAliveService.stopForeground(context)
    setComponent(BootReceiver::class.java, provider)
    setComponent(IconPackUpdateReceiver::class.java, provider || mode == MODE_SHARE)
  }

  private fun setComponent(component: Class<*>, enable: Boolean) {
    context.packageManager.setComponentEnabledSetting(
      ComponentName(context, component),
      if (enable) PackageManager.COMPONENT_ENABLED_STATE_ENABLED
      else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
      PackageManager.DONT_KILL_APP,
    )
  }

  private fun updateDB(pack: String) {
    if (pack.isEmpty()) return
    iconPackCache.delete(pack)
    val iconPack = iconPackCache[pack]
    val installed = IconPackApps.getInstalledPackagesForCleanup()
    if (installed == null || pack !in installed) iconPackDB.onIconPackChange(iconPack)
    else iconPackDB.onIconPackChange(iconPack, installed)
  }
}
