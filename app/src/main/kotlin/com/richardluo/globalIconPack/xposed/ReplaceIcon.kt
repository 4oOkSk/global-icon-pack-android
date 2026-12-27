package com.richardluo.globalIconPack.xposed

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.ActivityManager
import android.app.ActivityManager.RecentTaskInfo
import android.app.ActivityManager.RunningTaskInfo
import android.app.TaskInfo
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.ComponentInfo
import android.content.pm.LauncherApps
import android.content.pm.PackageInfo
import android.content.pm.PackageItemInfo
import android.content.pm.ProviderInfo
import android.content.pm.ResolveInfo
import android.content.pm.ServiceInfo
import android.content.pm.ShortcutInfo
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Parcel
import android.os.Parcelable
import androidx.core.graphics.drawable.toDrawable
import com.richardluo.globalIconPack.iconPack.getSC
import com.richardluo.globalIconPack.iconPack.source.LookupResult
import com.richardluo.globalIconPack.iconPack.source.LookupStatus
import com.richardluo.globalIconPack.iconPack.source.Source
import com.richardluo.globalIconPack.iconPack.source.getComponentName
import com.richardluo.globalIconPack.reflect.ApplicationPackageManager
import com.richardluo.globalIconPack.reflect.ActivityThread
import com.richardluo.globalIconPack.reflect.BaseIconFactory
import com.richardluo.globalIconPack.reflect.Resources.getDrawableForDensityM
import com.richardluo.globalIconPack.reflect.booleanIconOption
import com.richardluo.globalIconPack.reflect.drawAdaptiveIconMethod
import com.richardluo.globalIconPack.utils.HookBuilder
import com.richardluo.globalIconPack.utils.IconHelper
import com.richardluo.globalIconPack.utils.Logger.logD
import com.richardluo.globalIconPack.utils.MonochromeDrawable
import com.richardluo.globalIconPack.utils.UnClipAdaptiveIconDrawable
import com.richardluo.globalIconPack.utils.allConstructors
import com.richardluo.globalIconPack.utils.allMethods
import com.richardluo.globalIconPack.utils.asType
import com.richardluo.globalIconPack.utils.classOf
import com.richardluo.globalIconPack.utils.field
import com.richardluo.globalIconPack.utils.getAs
import com.richardluo.globalIconPack.utils.highByte
import com.richardluo.globalIconPack.utils.hook
import com.richardluo.globalIconPack.utils.hookCompat
import com.richardluo.globalIconPack.utils.isHighByte
import com.richardluo.globalIconPack.utils.method
import com.richardluo.globalIconPack.utils.proceed
import com.richardluo.globalIconPack.utils.runSafe
import com.richardluo.globalIconPack.utils.withHighByte
import com.richardluo.globalIconPack.xposed.ReplaceIcon.Companion.ANDROID_DEFAULT
import com.richardluo.globalIconPack.xposed.ReplaceIcon.Companion.IN_SC
import com.richardluo.globalIconPack.xposed.ReplaceIcon.Companion.NOT_IN_SC
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModuleInterface
import java.util.Collections
import java.util.WeakHashMap

// Resource id always starts with 0x7f, use it to indicate that this is an icon
// Assume the icon res id is only used in getDrawable()
class ReplaceIcon(
  private val shortcut: Boolean,
  private val forceActivityIconForTask: Boolean,
  private val taskIconScale: Float,
  private val forceMonochrome: Boolean,
) : Hook {
  companion object {
    const val IN_SC = 0x6f000000
    const val NOT_IN_SC = 0x6e000000
    const val ANDROID_DEFAULT = 0x7f000000
    const val SC_DEFAULT = 0x00000000
  }

  context(xposed: XposedInterface)
  override fun onHookPixelLauncher(param: XposedModuleInterface.PackageReadyParam) {
    runSafe {
      // Replace icon in task description
      val taskIconCache = classOf("com.android.quickstep.TaskIconCache", param) ?: return@runSafe
      val getIconM =
        taskIconCache.method(
          "getIcon",
          ActivityManager.TaskDescription::class.java,
          Int::class.javaPrimitiveType,
        ) ?: return@runSafe

      if (forceActivityIconForTask) getIconM.hook { null }
      else {
        val tdBitmapSet = Collections.synchronizedSet(Collections.newSetFromMap<Bitmap>(WeakHashMap()))
        getIconM.hookCompat {
          after {
            tdBitmapSet.add(result.asType() ?: return@after)
          }
        }
        taskIconCache.allMethods("getBitmapInfo").filter {
          it.returnType.name == "com.android.launcher3.icons.BitmapInfo" &&
            it.parameterTypes.toList() == listOf(
              Drawable::class.java, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType,
              Boolean::class.javaPrimitiveType,
            )
        }.hookCompat {
          before {
            val drawable = args[0].asType<BitmapDrawable>() ?: return@before
            if (tdBitmapSet.contains(drawable.bitmap)) {
              val background =
                args[2].asType<Int>()?.let { Color.valueOf(it).toDrawable() }
                  ?: Color.TRANSPARENT.toDrawable()
              getSC()?.run {
                args[0] = genIconFrom(IconHelper.makeAdaptive(drawable, background, taskIconScale))
              }
            }
          }
        }
      }
    }

    hookIconFactory(param)
  }

  context(xposed: XposedInterface)
  override fun onHookSystemUI(param: XposedModuleInterface.PackageReadyParam) = hookIconFactory(param)

  context(xposed: XposedInterface)
  override fun onHookSettings(param: XposedModuleInterface.PackageReadyParam) = hookIconFactory(param)

  context(xposed: XposedInterface)
  private fun hookIconFactory(param: XposedModuleInterface.PackageReadyParam) {
    val lawnchair = isLawnchairPackage(param.packageName)
    // Lawnchair's shader fills black and clips to the launcher mask before compositing the layers.
    BaseIconFactory.getClass(param)?.drawAdaptiveIconMethod()?.hookCompat {
      before {
        val drawable = args[1] as? AdaptiveIconDrawable ?: return@before
        val canvas = args[0] as? Canvas ?: return@before
        val icon = drawable as? UnClipAdaptiveIconDrawable ?: run {
          if (!lawnchair) return@before
          // Calendar and clock can be rewrapped. Require both layers of the same GIP icon.
          val layer = drawable.foreground as? IconHelper.ScaleDrawable ?: return@before
          val original = layer.originalIcon ?: return@before
          if (original.foreground !== layer || original.background !== drawable.background) return@before
          original.bounds = drawable.bounds
          original
        }
        icon.draw(canvas)
        result = null
      }
    }

    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.BAKLAVA) return
    val fullBleed = BaseIconFactory.getIconOptionsClass(param)?.booleanIconOption("drawFullBleed")
      ?: return
    BaseIconFactory.getCreateBadgedIconBitmapMethods(param).hook {
      if (args[0] !is UnClipAdaptiveIconDrawable) return@hook proceed()
      val options = args[1] ?: return@hook proceed()
      // A null Boolean inherits the factory default. Preserve it if the caller reuses the options.
      val previous = fullBleed.get(options)
      try {
        fullBleed.set(options, false)
        proceed()
      } finally {
        fullBleed.set(options, previous)
      }
    }
  }

  context(xposed: XposedInterface)
  override fun onHookApp(param: XposedModuleInterface.PackageReadyParam) {
    // Find the drawable corresponding to the replaced icon.
    // The indexes point at the icon resource id and the density in the hooked method arguments,
    // densityIndex is null when the method takes no density.
    fun HookBuilder.replaceMarkedIconHook(resIdIndex: Int, densityIndex: Int?) {
      before {
        // Both hooked methods can sit in the same call chain, so proceeding from the outer one
        // runs the inner one. Let only the outermost generate an icon, otherwise the fallback
        // back, upon and mask would be applied twice.
        if (replacingIcon.get() == true) return@before
        val resId = args[resIdIndex] as? Int ?: return@before
        replacingIcon.set(true)
        try {
          if (resId == android.R.drawable.sym_def_app_icon) {
            result = proceed<Drawable?>()?.let { getSC()?.genIconFrom(it) ?: it }
            return@before
          }
          result =
            when (resId.highByte()) {
              IN_SC -> {
                val density = densityIndex?.let { args[it] as? Int } ?: 0
                getSC()?.getIcon(resId.withHighByte(SC_DEFAULT), density)
              }
              NOT_IN_SC -> {
                args[resIdIndex] = resId.withHighByte(ANDROID_DEFAULT)
                var drawable = proceedWithArgs<Drawable?>()

                if (
                  forceMonochrome &&
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    drawable is AdaptiveIconDrawable
                )
                  drawable.monochrome?.let { mono ->
                    val resources =
                      (thisObject as? Resources) ?: ActivityThread.currentApplication()?.resources
                    if (resources != null) drawable = MonochromeDrawable(resources, mono)
                  }

                drawable?.let { getSC()?.genIconFrom(it) ?: it }
              }
              else -> return@before
            }
        } finally {
          replacingIcon.set(false)
        }
      }
    }

    getDrawableForDensityM?.hookCompat { replaceMarkedIconHook(0, 1) }

    // Since API 37 ApplicationPackageManager resolves item icons through getDrawableInternal()
    // instead of Resources.getDrawableForDensity(), so the marked res id never reaches the hook
    // above and every icon outside the launcher falls back to sym_def_app_icon.
    ApplicationPackageManager.getDrawableInternalMethods.hookCompat {
      replaceMarkedIconHook(1, null)
    }

    // ArchivedAppIcon
    ApplicationPackageManager.clazz?.allMethods("getArchivedAppIcon")?.filter {
      it.returnType == Drawable::class.java && it.parameterTypes.toList() == listOf(String::class.java)
    }?.hookCompat {
      before {
        val packageName = args[0] as? String ?: return@before
        val sc = getSC() ?: return@before
        val lookup = sc.lookupId(getComponentName(packageName))
        if (lookup.status == LookupStatus.DEFERRED) return@before
        result = lookup.id?.let { sc.getIcon(it, 0) }
          ?: proceed<Drawable?>()?.let { sc.genIconFrom(it) }
      }
    }

    hookSingleReplaceIcon()
    hookBatchReplaceIcon()
    hookPackageInfoCommonUtils()

    // Generate shortcut icon
    if (shortcut)
      LauncherApps::class.java.allMethods("getShortcutIconDrawable").filter {
        it.returnType == Drawable::class.java &&
          it.parameterTypes.toList() == listOf(ShortcutInfo::class.java, Int::class.javaPrimitiveType)
      }.hookCompat {
        before {
          val shortcut = args[0] as? ShortcutInfo ?: return@before
          val density = args[1] as? Int ?: return@before
          val sc = getSC() ?: return@before
          val lookup = sc.lookupId(getComponentName(shortcut))
          if (lookup.status == LookupStatus.DEFERRED) return@before
          result = lookup.id?.let { sc.getIcon(it, density) }
            ?: proceed<Drawable?>()?.let { sc.genIconFrom(it) }
        }
      }
  }

  context(xposed: XposedInterface)
  private fun hookSingleReplaceIcon() {
    fun HookBuilder.replaceIconHook() {
      after {
        runBlockReplaceIconResId {
          val info = thisObject as? PackageItemInfo ?: return@runBlockReplaceIconResId
          info.packageName ?: return@runBlockReplaceIconResId
          if (info is ComponentInfo) {
            val copied = args.firstOrNull() as? ComponentInfo
            copied?.let(originalComponentIcons::get)?.let { originalComponentIcons[info] = it }
          }
          val sc = getSC() ?: return@runBlockReplaceIconResId
          replaceIconInItemInfo(info, sc.lookupId(getComponentName(info)), sc)
          logD("Single replaced: ${info.packageName}/${info.name}")
        }
      }
    }

    ApplicationInfo::class.java.allConstructors().hookCompat(HookBuilder::replaceIconHook)
    ActivityInfo::class.java.allConstructors().hookCompat(HookBuilder::replaceIconHook)
    ServiceInfo::class.java.allConstructors().hookCompat(HookBuilder::replaceIconHook)
    ProviderInfo::class.java.allConstructors().hookCompat(HookBuilder::replaceIconHook)
    ResolveInfo::class.java.allConstructors().hookCompat {
      after {
        runBlockReplaceIconResId {
          replaceIconInResolveInfo(thisObject.asType() ?: return@runBlockReplaceIconResId)
        }
      }
    }
    PackageInfo::class.java.allConstructors().hookCompat {
      before {
        runBlockReplaceIconResId {
          result = proceed()
          val info = thisObject as? PackageInfo ?: return@runBlockReplaceIconResId
          val sc = getSC() ?: return@runBlockReplaceIconResId
          replaceIconInItemInfos(packageInfoTransform(info), sc)
          logD("Batch replaced PackageInfo: ${info.packageName}")
        }
      }
    }
  }

  context(xposed: XposedInterface)
  private fun hookBatchReplaceIcon() {
    Parcel::class.java.allMethods("readTypedList").filter {
      it.returnType == Void.TYPE &&
        it.parameterTypes.toList() == listOf(List::class.java, Parcelable.Creator::class.java)
    }.hookCompat {
      batchReplaceIconHook(
        { args.getOrNull(1)?.let { batchReplacerMap[it] } },
        { args[0].asType() },
      )
    }
    Parcel::class.java.allMethods("createTypedArray").filter {
      it.returnType.isArray && it.parameterTypes.toList() == listOf(Parcelable.Creator::class.java)
    }.hookCompat {
      batchReplaceIconHook(
        { args.getOrNull(0)?.let { batchReplacerMap[it] } },
        { result.asType<Array<Any?>>()?.asIterable() },
      )
    }
    hookParceledListSlice()
  }

  context(xposed: XposedInterface)
  private fun hookPackageInfoCommonUtils() {
    val packageInfoCommonUtils =
      classOf("com.android.internal.pm.parsing.PackageInfoCommonUtils") ?: return
    packageInfoCommonUtils.allMethods("generate").filter {
      it.returnType == PackageInfo::class.java
    }.hookCompat {
      before {
        runBlockReplaceIconResId {
          result = proceed()
          val info = result as? PackageInfo ?: return@runBlockReplaceIconResId
          val sc = getSC() ?: return@runBlockReplaceIconResId
          replaceIconInItemInfos(packageInfoTransform(info), sc)
          logD("Batch replaced PackageInfo: ${info.packageName}")
        }
      }
    }

    fun HookBuilder.replaceIconHook() {
      after {
        runBlockReplaceIconResId {
          val info = result as? PackageItemInfo ?: return@runBlockReplaceIconResId
          info.packageName ?: return@runBlockReplaceIconResId
          val sc = getSC() ?: return@runBlockReplaceIconResId
          replaceIconInItemInfo(info, sc.lookupId(getComponentName(info)), sc)
          logD("Single replaced: ${info.packageName}/${info.name}")
        }
      }
    }

    packageInfoCommonUtils
      .allMethods("generateApplicationInfo")
      .filter { it.returnType == ApplicationInfo::class.java }
      .hookCompat(HookBuilder::replaceIconHook)
    packageInfoCommonUtils
      .allMethods("generateActivityInfo")
      .filter { it.returnType == ActivityInfo::class.java }
      .hookCompat(HookBuilder::replaceIconHook)
    packageInfoCommonUtils
      .allMethods("generateServiceInfo")
      .filter { it.returnType == ServiceInfo::class.java }
      .hookCompat(HookBuilder::replaceIconHook)
    packageInfoCommonUtils
      .allMethods("generateProviderInfo")
      .filter { it.returnType == ProviderInfo::class.java }
      .hookCompat(HookBuilder::replaceIconHook)
  }

  context(xposed: XposedInterface)
  private fun hookParceledListSlice() {
    val baseParceledListSlice = classOf("android.content.pm.BaseParceledListSlice") ?: return
    val parceledListSlice = classOf("android.content.pm.ParceledListSlice") ?: return
    val mListF = baseParceledListSlice.field("mList") ?: return
    val replacer = ThreadLocal.withInitial<BatchReplacer?> { null }
    baseParceledListSlice.allConstructors().hookCompat {
      before {
        runBlockReplaceIconResId {
          replacer.set(null)
          try {
            result = proceed()
            val list = mListF.getAs<List<Any?>?>(thisObject) ?: return@runBlockReplaceIconResId
            val curReplacer =
              replacer.get()
                ?: batchReplacerMap[list.getOrNull(0)?.javaClass?.field("CREATOR")?.getAs()]
                ?: return@runBlockReplaceIconResId
            // ParceledListSlice also carries unrelated data, e.g. process exit history during
            // app startup. Only initialize the icon source after identifying an icon-bearing type.
            val sc = getSC() ?: return@runBlockReplaceIconResId
            curReplacer(list.asSequence(), sc)
            logD("Batch replaced ParceledListSlice: " + list.size)
          } finally {
            replacer.remove()
          }
        }
      }
    }
    // BaseParceledListSlice constructor will call ParceledListSlice.readParcelableCreator
    parceledListSlice.allMethods("readParcelableCreator").filter {
      it.returnType == Parcelable.Creator::class.java &&
        it.parameterTypes.toList() == listOf(Parcel::class.java, ClassLoader::class.java)
    }.hookCompat {
      after {
        val curReplacer = batchReplacerMap[result] ?: return@after
        replacer.set(curReplacer)
      }
    }
  }
}

private val originalComponentIcons = Collections.synchronizedMap(WeakHashMap<ComponentInfo, Int>())

private fun replaceIconInItemInfo(info: PackageItemInfo, lookup: LookupResult, sc: Source) {
  if (lookup.status == LookupStatus.DEFERRED) return

  // Bypass quick settings tile icon
  if (
    info is ServiceInfo && info.permission == android.Manifest.permission.BIND_QUICK_SETTINGS_TILE
  )
    return

  val original = info.icon
  val marked = markedIconId(original, lookup)
  if (marked != original) {
    if (info is ComponentInfo && !original.isHighByte(IN_SC) && !original.isHighByte(NOT_IN_SC)) {
      originalComponentIcons[info] = original
    }
    info.icon = marked
  }

  // Populate clock metadata
  lookup.id?.let { sc.getIconEntry(it) }?.addExtraTo(info, info.icon)
}

private typealias BatchReplacer = (seq: Sequence<Any?>, sc: Source) -> Unit

private val blockReplaceIconResId = ThreadLocal.withInitial { false }

// Keeps the drawable hooks from nesting, see replaceMarkedIconHook()
private val replacingIcon = ThreadLocal.withInitial { false }

private inline fun runBlockReplaceIconResId(crossinline block: () -> Unit) {
  if (blockReplaceIconResId.get() == true) return
  val previous = blockReplaceIconResId.get()
  blockReplaceIconResId.set(true)
  try {
    block()
  } finally {
    blockReplaceIconResId.set(previous)
  }
}

context(xposed: XposedInterface)
private inline fun HookBuilder.batchReplaceIconHook(
  crossinline getReplacer: HookBuilder.ChainProxy.() -> BatchReplacer?,
  crossinline getList: HookBuilder.ChainProxy.() -> Iterable<Any?>?,
) {
  before {
    val replacer = getReplacer() ?: return@before
    runBlockReplaceIconResId {
      val sc = getSC() ?: return@runBlockReplaceIconResId
      result = proceed()
      val list = getList() ?: return@runBlockReplaceIconResId
      replacer(list.asSequence(), sc)
      logD("Batch replaced: " + list.count())
    }
  }
}

private val iconResourceIdF by lazy {
  ResolveInfo::class.java.field("iconResourceId")?.takeIf { it.type == Int::class.javaPrimitiveType }
}

private fun replaceIconInResolveInfo(ri: ResolveInfo) {
  val component = ri.getComponentInfo() ?: return
  val icon = component.icon
  if (!icon.isHighByte(IN_SC) && !icon.isHighByte(NOT_IN_SC)) return
  val original = originalComponentIcons[component]
    ?: if (icon.isHighByte(NOT_IN_SC)) icon.withHighByte(ANDROID_DEFAULT) else icon
  val hasResolvePackage = ri.resolvePackageName != null
  val resourceField = iconResourceIdF
  if (hasResolvePackage && resourceField == null) return
  val iconResourceId = resourceField?.getInt(ri) ?: 0
  if (hasExplicitResolveIcon(hasResolvePackage, ri.icon, iconResourceId, original, icon)) return
  if (!hasResolvePackage) resourceField?.setInt(ri, icon)
  ri.icon = icon
}

private fun replaceIconInItemInfos(seq: Sequence<PackageItemInfo>, sc: Source) {
  val items = seq.filter { it.packageName != null }.toList()
  if (items.isEmpty()) return
  val lookups = sc.lookupIds(items.map { getComponentName(it) })
  items.forEachIndexed { i, info ->
    replaceIconInItemInfo(info, lookups.getOrNull(i) ?: LookupResult.Deferred, sc)
  }
}

private fun ResolveInfo.getComponentInfo(): ComponentInfo? {
  if (activityInfo != null) return activityInfo
  if (serviceInfo != null) return serviceInfo
  if (providerInfo != null) return providerInfo
  return null
}

private fun itemInfosTransform(seq: Sequence<Any?>) = seq.mapNotNull {
  it.asType<PackageItemInfo>()
}

private fun componentInfosTransform(seq: Sequence<Any?>) =
  itemInfosTransform(seq) + seq.mapNotNull { it.asType<ComponentInfo>()?.applicationInfo }

private fun packageInfoTransform(pi: PackageInfo) = sequence {
  pi.applicationInfo?.let { yield(it) }
  pi.activities?.let { yieldAll(componentInfosTransform(it.asSequence())) }
  pi.services?.let { yieldAll(componentInfosTransform(it.asSequence())) }
  pi.providers?.let { yieldAll(componentInfosTransform(it.asSequence())) }
}

private fun resolveInfoReplacer(seq: Sequence<Any?>, sc: Source) {
  val riSeq = seq.mapNotNull { it.asType<ResolveInfo>() }
  replaceIconInItemInfos(componentInfosTransform(riSeq.map { it.getComponentInfo() }), sc)
  riSeq.forEach(::replaceIconInResolveInfo)
}

private val batchReplacerMap =
  buildMap<Parcelable.Creator<*>, BatchReplacer> {
    fun setWithCreator(parcelableC: Class<*>, replacer: BatchReplacer) {
      set(parcelableC.field("CREATOR")?.getAs() ?: return, replacer)
    }

    fun setWithCreatorItemInfo(
      parcelableC: Class<*>,
      transform: (Sequence<Any?>) -> Sequence<PackageItemInfo>,
    ) {
      setWithCreator(parcelableC) { seq, sc -> replaceIconInItemInfos(transform(seq), sc) }
    }

    setWithCreatorItemInfo(ApplicationInfo::class.java, ::itemInfosTransform)
    setWithCreatorItemInfo(ActivityInfo::class.java, ::componentInfosTransform)
    setWithCreatorItemInfo(ServiceInfo::class.java, ::componentInfosTransform)
    setWithCreatorItemInfo(ProviderInfo::class.java, ::componentInfosTransform)

    setWithCreator(ResolveInfo::class.java, ::resolveInfoReplacer)

    setWithCreatorItemInfo(PackageInfo::class.java) { seq ->
      seq.mapNotNull { it.asType<PackageInfo>() }.flatMap { pi -> packageInfoTransform(pi) }
    }

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
      runSafe {
        val topActivityInfoF = TaskInfo::class.java.field("topActivityInfo") ?: return@runSafe
        fun taskInfoTransform(seq: Sequence<Any?>) =
          componentInfosTransform(seq.mapNotNull { it?.let { topActivityInfoF.get(it) } })

        setWithCreatorItemInfo(RunningTaskInfo::class.java, ::taskInfoTransform)
        setWithCreatorItemInfo(RecentTaskInfo::class.java, ::taskInfoTransform)
      }

    runSafe {
      val launcherActivityInfo =
        classOf("android.content.pm.LauncherActivityInfoInternal") ?: return@runSafe
      val mActivityInfoF = launcherActivityInfo.field("mActivityInfo") ?: return@runSafe
      setWithCreatorItemInfo(launcherActivityInfo) { list ->
        componentInfosTransform(list.mapNotNull { it?.let { mActivityInfoF.get(it) } })
      }
    }

    runSafe {
      val launchActivityItem =
        classOf("android.app.servertransaction.LaunchActivityItem") ?: return@runSafe
      val mInfoF = launchActivityItem.field("mInfo") ?: return@runSafe
      setWithCreatorItemInfo(launchActivityItem) { list ->
        componentInfosTransform(list.mapNotNull { it?.let { mInfoF.get(it) } })
      }
    }

    setWithCreator(AccessibilityServiceInfo::class.java) { list, sc ->
      resolveInfoReplacer(
        list.mapNotNull { it.asType<AccessibilityServiceInfo>()?.resolveInfo },
        sc,
      )
    }
  }
