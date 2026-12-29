package com.richardluo.globalIconPack.xposed

import android.app.Notification
import android.graphics.drawable.Drawable
import android.graphics.drawable.Icon
import android.os.Build
import android.service.notification.StatusBarNotification
import android.view.View
import com.richardluo.globalIconPack.utils.Logger.logD
import com.richardluo.globalIconPack.utils.Logger.logE
import com.richardluo.globalIconPack.utils.classOf
import com.richardluo.globalIconPack.utils.deoptimize
import com.richardluo.globalIconPack.utils.field
import com.richardluo.globalIconPack.utils.hook
import com.richardluo.globalIconPack.utils.hookCompat
import com.richardluo.globalIconPack.utils.isCriticalThread
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModuleInterface
import java.lang.ref.WeakReference
import java.lang.reflect.Modifier

context(xposed: XposedInterface)
internal fun NotificationIcons.hookStatusBar(param: XposedModuleInterface.PackageReadyParam) {
  if (Build.VERSION.SDK_INT < 28) return
  val clazz = classOf("com.android.systemui.statusbar.StatusBarIconView", param) ?: return
  val notification = clazz.field("mNotification") ?: return
  val conversation = clazz.field("mShowsConversation") ?: return
  val doze = clazz.field("mDozeAmount")
  val statusIcon = classOf("com.android.internal.statusbar.StatusBarIcon")?.field("icon") ?: return
  // Optimized SystemUI builds can retain only the boolean overload.
  val refresh = runCatching { clazz.getDeclaredMethod("updateDrawable") }.getOrElse {
    clazz.getDeclaredMethod("updateDrawable", Boolean::class.javaPrimitiveType)
  }.apply { isAccessible = true }
  val getIcon = clazz.declaredMethods.singleOrNull {
    it.name == "getIcon" && !Modifier.isStatic(it.modifiers) &&
      it.parameterTypes.map { type -> type.name } ==
        listOf("com.android.internal.statusbar.StatusBarIcon") &&
      Drawable::class.java.isAssignableFrom(it.returnType)
  } ?: return
  getIcon.apply { isAccessible = true }.hookCompat {
    after {
      // Never let a broken pack, changed field or drawable crash System UI.
      runCatching {
        val view = thisObject as? View ?: return@runCatching
        icons.unbind(view)
        if (conversation.get(view) == true) return@runCatching
        val sbn = notification.get(view) as? StatusBarNotification ?: return@runCatching
        // Conversation avatars can be bound before mShowsConversation is updated.
        val shown = statusIcon.get(args[0]) as? Icon ?: return@runCatching
        val small = sbn.notification.smallIcon ?: return@runCatching
        if (shown.type != Icon.TYPE_RESOURCE || small.type != Icon.TYPE_RESOURCE ||
          shown.resId != small.resId || shown.resPackage != small.resPackage) return@runCatching
        val request = iconRequest(view.context, sbn.packageName)
        icons.bind(view, sbn.key, request, { target ->
          (notification.get(target) as? StatusBarNotification)?.key
            ?.takeIf { conversation.get(target) != true }
        }) { target ->
          if (refresh.parameterCount == 0) refresh.invoke(target)
          else refresh.invoke(target, true)
        }
        val bitmap = icons.get(request, !isCriticalThread(), view)
        if (bitmap != null) {
          // Keep the policy on this drawable: recycled views and conversation avatars never
          // inherit a disabled tint. SystemUI still supplies its normal filters during doze.
          val reference = WeakReference(view)
          result = ColorIconDrawable(view.resources, bitmap) {
            runCatching {
              reference.get()?.let { doze?.getFloat(it)?.let { amount -> amount > 0f } }
            }.getOrNull() ?: true
          }
        }
      }.onFailure { logE(it) }
    }
  }
  // These callers can contain an inlined getIcon() in optimized SystemUI APKs.
  refresh.deoptimize()
  clazz.declaredMethods.filter {
    it.name == "set" && it.parameterTypes.map { type -> type.name } ==
      listOf("com.android.internal.statusbar.StatusBarIcon")
  }.forEach { it.deoptimize() }
  logD { "Notification status icon hook: $getIcon" }
}
