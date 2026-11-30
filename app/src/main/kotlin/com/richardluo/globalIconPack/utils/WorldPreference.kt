@file:Suppress("DEPRECATION")

package com.richardluo.globalIconPack.utils

import android.content.SharedPreferences
import com.richardluo.globalIconPack.BuildConfig
import com.richardluo.globalIconPack.ui.repo.XposedServiceRepo
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.service.XposedService

object WorldPreference {
  private const val NAME = BuildConfig.APPLICATION_ID + "_preferences"
  private val cache = PreferenceCache(NAME)

  context(xposed: XposedInterface)
  fun get(): SharedPreferences = cache.get()

  fun getInApp(xposed: XposedService? = XposedServiceRepo.service.value): SharedPreferences =
    cache.getInApp(xposed)
}

object AppPreference {
  private const val NAME = "app"
  private val cache = PreferenceCache(NAME)

  context(xposed: XposedInterface)
  fun get(): SharedPreferences = cache.get()

  fun getInApp(xposed: XposedService? = XposedServiceRepo.service.value): SharedPreferences =
    cache.getInApp(xposed)
}

private class PreferenceCache(private val name: String) {
  @Volatile private var hookPreferences: SharedPreferences? = null
  private val appLock = Any()
  private var appService: XposedService? = null
  private var appPreferences: SharedPreferences? = null

  context(xposed: XposedInterface)
  fun get(): SharedPreferences = hookPreferences ?: synchronized(this) {
    hookPreferences ?: xposed.getRemotePreferences(name).also { hookPreferences = it }
  }

  fun getInApp(service: XposedService?): SharedPreferences = synchronized(appLock) {
    if (appService !== service) {
      appService = service
      appPreferences = null
    }
    checkNotNull(service) { "Xposed service isn't currently available!" }
    appPreferences ?: service.getRemotePreferences(name).also { appPreferences = it }
  }
}
