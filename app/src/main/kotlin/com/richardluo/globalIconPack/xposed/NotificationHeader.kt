package com.richardluo.globalIconPack.xposed

import android.app.Notification
import android.content.Context
import android.graphics.drawable.Icon
import android.os.Build
import android.widget.RemoteViews
import com.richardluo.globalIconPack.utils.Logger.logD
import com.richardluo.globalIconPack.utils.Logger.logE
import com.richardluo.globalIconPack.utils.classOf
import com.richardluo.globalIconPack.utils.field
import com.richardluo.globalIconPack.utils.hook
import com.richardluo.globalIconPack.utils.hookCompat
import com.richardluo.globalIconPack.utils.isCriticalThread
import io.github.libxposed.api.XposedInterface

context(xposed: XposedInterface)
internal fun NotificationIcons.hookHeader() {
  if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
  val cachingIcon = classOf("com.android.internal.widget.CachingIconView") ?: return
  val colorSetter = runCatching {
    cachingIcon.getMethod("setOriginalIconColor", Int::class.javaPrimitiveType)
  }.getOrNull() ?: return
  if (colorSetter.returnType != Void.TYPE || colorSetter.annotations.none {
      it.annotationClass.java.name == "android.view.RemotableViewMethod"
    }) return
  val clazz = Notification.Builder::class.java
  val context = clazz.field("mContext") ?: return
  val bind = clazz.declaredMethods.singleOrNull {
    it.name == "bindSmallIcon" && it.returnType == Void.TYPE &&
      it.parameterTypes.size == 2 && it.parameterTypes[0] == RemoteViews::class.java &&
      it.parameterTypes[1].name == "android.app.Notification\$StandardTemplateParams"
  } ?: return
  bind.apply { isAccessible = true }.hookCompat {
    after {
      runCatching {
        val appContext = context.get(thisObject) as? Context ?: return@runCatching
        val views = args[0] as? RemoteViews ?: return@runCatching
        if (!isAndroidFrameworkResId(views.layoutId)) return@runCatching
        val icon = icons.get(iconRequest(appContext, appContext.packageName), !isCriticalThread())
          ?: return@runCatching
        // Android 17's NotificationRowIconView routes setImageIcon through its provider and
        // keeps any selected app or bridged icon. Only its small-icon path uses this Icon.
        views.setImageViewIcon(android.R.id.icon, Icon.createWithBitmap(icon))
        // Notification.COLOR_INVALID cancels the standard template's small-icon coloring.
        views.setInt(android.R.id.icon, "setOriginalIconColor", 1)
      }.onFailure { logE(it) }
    }
  }
  logD { "Notification header hook: $bind" }
}
