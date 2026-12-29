package com.richardluo.globalIconPack

import android.annotation.SuppressLint
import android.app.Application
import android.os.Build
import com.richardluo.globalIconPack.utils.XposedServiceRepo
import com.topjohnwu.superuser.Shell
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.lsposed.hiddenapibypass.HiddenApiBypass

class MyApplication : Application() {
  companion object {
    val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @SuppressLint("StaticFieldLeak")
    lateinit var context: Application
      private set

    init {
      Shell.setDefaultBuilder(Shell.Builder.create().setFlags(Shell.FLAG_MOUNT_MASTER))
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) HiddenApiBypass.addHiddenApiExemptions("")
    }
  }

  override fun onCreate() {
    super.onCreate()
    context = this
    XposedServiceRepo.register()
  }
}
