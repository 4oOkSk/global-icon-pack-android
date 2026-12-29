package com.richardluo.globalIconPack.xposed

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.ActivityManager.RecentTaskInfo
import android.app.ActivityManager.RunningTaskInfo
import android.app.TaskInfo
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.ComponentInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageItemInfo
import android.content.pm.ProviderInfo
import android.content.pm.ResolveInfo
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Parcel
import android.os.Parcelable
import com.richardluo.globalIconPack.iconPack.getSC
import com.richardluo.globalIconPack.iconPack.source.LookupResult
import com.richardluo.globalIconPack.iconPack.source.LookupStatus
import com.richardluo.globalIconPack.iconPack.source.Source
import com.richardluo.globalIconPack.iconPack.source.getComponentName
import com.richardluo.globalIconPack.utils.HookBuilder
import com.richardluo.globalIconPack.utils.Logger.logD
import com.richardluo.globalIconPack.utils.allConstructors
import com.richardluo.globalIconPack.utils.allMethods
import com.richardluo.globalIconPack.utils.asType
import com.richardluo.globalIconPack.utils.classOf
import com.richardluo.globalIconPack.utils.exactMethods
import com.richardluo.globalIconPack.utils.field
import com.richardluo.globalIconPack.utils.getAs
import com.richardluo.globalIconPack.utils.hookCompat
import com.richardluo.globalIconPack.utils.isHighByte
import com.richardluo.globalIconPack.utils.proceed
import com.richardluo.globalIconPack.utils.runSafe
import com.richardluo.globalIconPack.utils.withHighByte
import com.richardluo.globalIconPack.xposed.ReplaceIcon.Companion.ANDROID_DEFAULT
import com.richardluo.globalIconPack.xposed.ReplaceIcon.Companion.IN_SC
import com.richardluo.globalIconPack.xposed.ReplaceIcon.Companion.NOT_IN_SC
import io.github.libxposed.api.XposedInterface
import java.util.Collections
import java.util.WeakHashMap

private const val VERBOSE_REPLACE_LOG = false

internal object ParcelIconHooks {
  context(xposed: XposedInterface)
  fun install() {
    hookSingleReplaceIcon()
    hookBatchReplaceIcon()
    hookPackageInfoCommonUtils()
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
          if (VERBOSE_REPLACE_LOG) logD { "Single replaced: ${info.packageName}/${info.name}" }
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
          if (VERBOSE_REPLACE_LOG) logD { "Batch replaced PackageInfo: ${info.packageName}" }
        }
      }
    }
  }

  context(xposed: XposedInterface)
  private fun hookBatchReplaceIcon() {
    Parcel::class.java.exactMethods(
      "readTypedList", Void.TYPE, List::class.java, Parcelable.Creator::class.java,
    ).hookCompat {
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
          if (VERBOSE_REPLACE_LOG) logD { "Batch replaced PackageInfo: ${info.packageName}" }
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
          if (VERBOSE_REPLACE_LOG) logD { "Single replaced: ${info.packageName}/${info.name}" }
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
                ?: list.firstOrNull()?.let { classReplacers[it.javaClass] }
                ?: return@runBlockReplaceIconResId
            // ParceledListSlice also carries unrelated data, e.g. process exit history during
            // app startup. Only initialize the icon source after identifying an icon-bearing type.
            val sc = getSC() ?: return@runBlockReplaceIconResId
            curReplacer(list.asSequence(), sc)
            if (VERBOSE_REPLACE_LOG) logD { "Batch replaced ParceledListSlice: " + list.size }
          } finally {
            replacer.remove()
          }
        }
      }
    }
    // BaseParceledListSlice constructor will call ParceledListSlice.readParcelableCreator
    parceledListSlice.exactMethods(
      "readParcelableCreator", Parcelable.Creator::class.java, Parcel::class.java, ClassLoader::class.java,
    ).hookCompat {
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

private inline fun runBlockReplaceIconResId(crossinline block: () -> Unit) {
  if (blockReplaceIconResId.get() == true) return
  blockReplaceIconResId.set(true)
  try {
    block()
  } finally {
    blockReplaceIconResId.set(false)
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
      if (VERBOSE_REPLACE_LOG) logD { "Batch replaced: " + list.count() }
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
  val items = seq.collectIconTargets({ it.packageName != null }) { info ->
    if (info is ApplicationInfo) info else (info as? ComponentInfo)?.applicationInfo
  }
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

private fun packageInfoTransform(pi: PackageInfo) = sequence {
  pi.applicationInfo?.let { yield(it) }
  pi.activities?.let { yieldAll(itemInfosTransform(it.asSequence())) }
  pi.services?.let { yieldAll(itemInfosTransform(it.asSequence())) }
  pi.providers?.let { yieldAll(itemInfosTransform(it.asSequence())) }
}

private fun resolveInfoReplacer(seq: Sequence<Any?>, sc: Source) {
  val resolves = ArrayList<ResolveInfo>()
  replaceIconInItemInfos(seq.mapNotNull {
    val ri = it as? ResolveInfo ?: return@mapNotNull null
    resolves.add(ri)
    ri.getComponentInfo()
  }, sc)
  resolves.forEach(::replaceIconInResolveInfo)
}

private val classReplacers = mutableMapOf<Class<*>, BatchReplacer>()

private val batchReplacerMap =
  buildMap<Parcelable.Creator<*>, BatchReplacer> {
    fun setWithCreator(parcelableC: Class<*>, replacer: BatchReplacer) {
      set(parcelableC.field("CREATOR")?.getAs() ?: return, replacer)
      classReplacers[parcelableC] = replacer
    }

    fun setWithCreatorItemInfo(
      parcelableC: Class<*>,
      transform: (Sequence<Any?>) -> Sequence<PackageItemInfo>,
    ) {
      setWithCreator(parcelableC) { seq, sc -> replaceIconInItemInfos(transform(seq), sc) }
    }

    setWithCreatorItemInfo(ApplicationInfo::class.java, ::itemInfosTransform)
    setWithCreatorItemInfo(ActivityInfo::class.java, ::itemInfosTransform)
    setWithCreatorItemInfo(ServiceInfo::class.java, ::itemInfosTransform)
    setWithCreatorItemInfo(ProviderInfo::class.java, ::itemInfosTransform)

    setWithCreator(ResolveInfo::class.java, ::resolveInfoReplacer)

    setWithCreatorItemInfo(PackageInfo::class.java) { seq ->
      seq.mapNotNull { it.asType<PackageInfo>() }.flatMap { pi -> packageInfoTransform(pi) }
    }

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
      runSafe {
        val topActivityInfoF = TaskInfo::class.java.field("topActivityInfo") ?: return@runSafe
        fun taskInfoTransform(seq: Sequence<Any?>) =
          itemInfosTransform(seq.mapNotNull { it?.let { topActivityInfoF.get(it) } })

        setWithCreatorItemInfo(RunningTaskInfo::class.java, ::taskInfoTransform)
        setWithCreatorItemInfo(RecentTaskInfo::class.java, ::taskInfoTransform)
      }

    runSafe {
      val launcherActivityInfo =
        classOf("android.content.pm.LauncherActivityInfoInternal") ?: return@runSafe
      val mActivityInfoF = launcherActivityInfo.field("mActivityInfo") ?: return@runSafe
      setWithCreatorItemInfo(launcherActivityInfo) { list ->
        itemInfosTransform(list.mapNotNull { it?.let { mActivityInfoF.get(it) } })
      }
    }

    runSafe {
      val launchActivityItem =
        classOf("android.app.servertransaction.LaunchActivityItem") ?: return@runSafe
      val mInfoF = launchActivityItem.field("mInfo") ?: return@runSafe
      setWithCreatorItemInfo(launchActivityItem) { list ->
        itemInfosTransform(list.mapNotNull { it?.let { mInfoF.get(it) } })
      }
    }

    setWithCreator(AccessibilityServiceInfo::class.java) { list, sc ->
      resolveInfoReplacer(
        list.mapNotNull { it.asType<AccessibilityServiceInfo>()?.resolveInfo },
        sc,
      )
    }
  }
