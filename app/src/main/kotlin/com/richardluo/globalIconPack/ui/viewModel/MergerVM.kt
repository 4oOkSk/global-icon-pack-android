package com.richardluo.globalIconPack.ui.viewModel

import android.app.Application
import android.content.ComponentName
import android.net.Uri
import android.os.Bundle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.ImageBitmap
import androidx.core.os.BundleCompat
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.SavedStateHandleSaveableApi
import androidx.lifecycle.viewmodel.compose.saveable
import com.richardluo.globalIconPack.R
import com.richardluo.globalIconPack.iconPack.model.IconPackConfig
import com.richardluo.globalIconPack.iconPack.source.isSamePackage
import com.richardluo.globalIconPack.ui.components.ImageHolder
import com.richardluo.globalIconPack.ui.merger.IconPackCreator
import com.richardluo.globalIconPack.ui.merger.IconPackCreator.Progress
import com.richardluo.globalIconPack.ui.model.AnyCompIcon
import com.richardluo.globalIconPack.ui.model.AppCompInfo
import com.richardluo.globalIconPack.ui.model.CompIcon
import com.richardluo.globalIconPack.ui.model.CompInfo
import com.richardluo.globalIconPack.ui.model.IconEntryWithPack
import com.richardluo.globalIconPack.ui.model.IconPack
import com.richardluo.globalIconPack.ui.model.VariantIcon
import com.richardluo.globalIconPack.ui.model.VariantPackIcon
import com.richardluo.globalIconPack.ui.repo.Apps
import com.richardluo.globalIconPack.ui.utils.ContextVM
import com.richardluo.globalIconPack.ui.utils.ILoadable
import com.richardluo.globalIconPack.ui.utils.Loadable
import com.richardluo.globalIconPack.ui.utils.MapPreferences
import com.richardluo.globalIconPack.ui.utils.mapSaver
import com.richardluo.globalIconPack.ui.utils.toMutableStateMap
import com.richardluo.globalIconPack.utils.SingletonManager.get
import com.richardluo.globalIconPack.utils.isAndroidPackageName
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combineTransform
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.zhanghai.compose.preference.Preferences

@OptIn(SavedStateHandleSaveableApi::class)
class MergerVM(context: Application, savedStateHandle: SavedStateHandle) :
  ContextVM(context), IAppsFilter by AppsFilter(), IconsHolder, ILoadable by Loadable() {
  private val iconPackCache by get { createIconPackCacheWithThemeAware(context) }
  private val iconCache by get { createIconCacheWithThemeAware(context) }
  private val fallbackIconCache = IconCache(context, factor = 8)

  var baseIconPack by savedStateHandle.saveable { mutableStateOf<IconPack?>(null) }
    private set

  var basePack
    get() = baseIconPack?.takeIf { it.isAvailable }?.pack
    set(value) {
      if (baseIconPack?.pack == value) return
      changedIcons.clear()
      baseIconPack = value?.let { iconPackCache[it] }
    }

  override val currentIconPack
    get() = baseIconPack?.takeIf { it.isAvailable }

  var iconCacheToken by mutableLongStateOf(0)
    private set

  @Suppress("UNCHECKED_CAST")
  private val restoredOptions = savedStateHandle.get<Bundle>(OPTIONS_STATE)?.let {
    BundleCompat.getSerializable(it, "values", HashMap::class.java) as? HashMap<String, Any>
  }
  val optionsFlow = MutableStateFlow<Preferences>(MapPreferences(restoredOptions.orEmpty()))

  @OptIn(FlowPreview::class)
  private val iconPackConfigFlow =
    optionsFlow
      .debounce(300L.milliseconds)
      .map { IconPackConfig(it.asMap()) }
      .distinctUntilChanged()
      .onEach {
        fallbackIconCache.clear()
        iconCacheToken++
      }
      .stateIn(viewModelScope, SharingStarted.Eagerly, IconPackConfig(optionsFlow.value.asMap()))

  private val changedIcons by
    savedStateHandle.saveable(saver = mapSaver { it.toMutableStateMap() }) {
      mutableStateMapOf<ComponentName, IconEntryWithPack?>()
    }

  override val updateFlow: Flow<*> = snapshotFlow { changedIcons.toMap() }

  private val icons =
    combineTransform(snapshotFlow { currentIconPack to changedIcons.toMap() }, Apps.flow) { (iconPack, changes), apps ->
        emit(null)
        emit(
          if (iconPack == null) Array(apps.size) { emptyList() }
          else Array(apps.size) { index ->
            apps[index].map { info -> CompIcon(info, getIconEntry(info.componentName, iconPack, changes)) }
          }
        )
      }
      .flowOn(Dispatchers.Default)
      .stateIn(viewModelScope, SharingStarted.Eagerly, null)

  val filteredIconsFlow =
    createFilteredIconsFlow(icons).stateIn(viewModelScope, SharingStarted.Eagerly, null)

  init {
    savedStateHandle.setSavedStateProvider(OPTIONS_STATE) {
      Bundle().apply { putSerializable("values", HashMap(optionsFlow.value.asMap())) }
    }
    fallbackIconCache.registerClearOnThemeChange()
  }

  override fun onCleared() {
    fallbackIconCache.close()
  }

  private fun getIconEntry(
    cn: ComponentName,
    iconPack: IconPack?,
    changes: Map<ComponentName, IconEntryWithPack?>,
  ): IconEntryWithPack? = if (changes.containsKey(cn)) {
    changes[cn]?.takeIf { it.pack.isAvailable }
  } else {
    iconPack?.let { pack -> pack.getIconEntry(cn)?.let { IconEntryWithPack(it, pack) } }
  }

  override fun mapIconEntry(cnList: List<ComponentName>): List<IconEntryWithPack?> {
    val base = currentIconPack
    val changes = changedIcons.toMap()
    return cnList.map { getIconEntry(it, base, changes) }
  }

  override fun getImageHolder(compIcon: AnyCompIcon): ImageHolder =
    object : ImageHolder {
      override fun getImage(): ImageBitmap? {
        return (if (compIcon.entry != null) iconCache else fallbackIconCache).getIcon(
          compIcon.info,
          compIcon.entry,
          baseIconPack ?: return emptyImageBitmap,
        )
      }

      override suspend fun loadImage(): ImageBitmap {
        return (if (compIcon.entry != null) iconCache else fallbackIconCache).loadIcon(
          compIcon.info,
          compIcon.entry,
          baseIconPack ?: return emptyImageBitmap,
          iconPackConfigFlow.value,
        )
      }
    }

  fun getImageHolder(entry: IconEntryWithPack): ImageHolder =
    object : ImageHolder {
      override fun getImage(): ImageBitmap? = iconCache.getPackIcon(entry.entry, entry.pack)

      override suspend fun loadImage(): ImageBitmap =
        iconCache.loadPackIcon(entry.entry, entry.pack)
    }

  override fun saveIcon(info: CompInfo, icon: VariantIcon) {
    changedIcons[info.componentName] =
      when (icon) {
        is VariantPackIcon -> IconEntryWithPack(icon.entry, icon.pack)
        else -> null
      }
  }

  fun restoreDefault() {
    changedIcons.clear()
  }

  override fun restoreDefault(info: AppCompInfo) {
    changedIcons.entries.removeIf { it.key.isSamePackage(info.componentName) }
  }

  override fun clearAll(info: AppCompInfo) {
    changedIcons.entries.removeIf { it.key.isSamePackage(info.componentName) }
    baseIconPack?.iconEntryMap?.forEach {
      if (it.key.isSamePackage(info.componentName)) changedIcons[it.key] = null
    }
  }

  fun autoFill(packs: List<String>) {
    val base = currentIconPack ?: return
    if (packs.isEmpty()) return
    val changes = changedIcons.toMap()
    launchLoading(viewModelScope) {
      val additions = withContext(Dispatchers.Default) {
        // The repository waits for an app snapshot instead of emitting the UI's loading null.
        val apps = Apps.getAll()
        val iconPacks = packs.map { iconPackCache[it] }.filter { it.isAvailable }
        buildMap {
          for (app in apps) {
            ensureActive()
            val cn = app.componentName
            if (getIconEntry(cn, base, changes) != null) continue
            val entry = iconPacks.firstNotNullOfOrNull { pack ->
              pack.getIconEntry(cn)?.let { IconEntryWithPack(it, pack) }
            }
            if (entry != null) put(cn, entry)
          }
        }
      }
      if (currentIconPack !== base) return@launchLoading
      for ((cn, entry) in additions) {
        if (changedIcons[cn] == changes[cn] && changedIcons.containsKey(cn) == changes.containsKey(cn)) {
          changedIcons[cn] = entry
        }
      }
    }
  }

  var newPackIcon by savedStateHandle.saveable { mutableStateOf<IconEntryWithPack?>(null) }
  var newPackName by savedStateHandle.saveable { mutableStateOf(context.getString(R.string.merged_pack)) }
  var newPackPackage by savedStateHandle.saveable { mutableStateOf("com.dummy.iconPack") }
  var installedAppsOnly by savedStateHandle.saveable { mutableStateOf(true) }

  val isNewPackNameValid: Boolean
    get() = newPackName.isNotBlank()

  val isNewPackPackageValid: Boolean
    get() = isAndroidPackageName(newPackPackage)

  val isExportFormValid: Boolean
    get() = isNewPackNameValid && isNewPackPackageValid

  sealed interface ExportState {
    data object Idle : ExportState

    data class Writing(val progress: Progress) : ExportState

    data object Success : ExportState

    data class Failure(val message: String) : ExportState
  }

  private val mutableExportState = MutableStateFlow<ExportState>(ExportState.Idle)
  val exportState = mutableExportState.asStateFlow()

  fun dismissExportResult() {
    if (mutableExportState.value !is ExportState.Writing) mutableExportState.value = ExportState.Idle
  }

  fun createIconPack(uri: Uri) {
    val iconPack = currentIconPack ?: return
    if (!isExportFormValid || mutableExportState.value is ExportState.Writing) return
    val label = newPackName
    val packageName = newPackPackage
    val launcherIcon = newPackIcon
    val installedOnly = installedAppsOnly
    val overrides = changedIcons.toMap()
    val fallbackConfig = IconPackConfig(optionsFlow.value.asMap())

    mutableExportState.value = ExportState.Writing(Progress(info = context.getString(R.string.preparing_pack)))
    viewModelScope.launch {
      try {
        withContext(Dispatchers.IO) {
          val mappings = if (installedOnly) {
            val packageNames = Apps.getAllWithShortcuts().toSet()
            val installedMappings = iconPack.iconEntryMap.filterKeys { it.packageName in packageNames }
            installedMappings.mapValues { IconEntryWithPack(it.value, iconPack) } + overrides
          } else overrides
          IconPackCreator.createIconPack(
            context,
            uri,
            launcherIcon,
            label,
            packageName,
            iconPack,
            mappings,
            installedOnly,
            fallbackConfig,
          ) {
            ensureActive()
            mutableExportState.value = ExportState.Writing(it)
          }
        }
        mutableExportState.value = ExportState.Success
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        val message = if (e is IconPackCreator.FolderNotEmptyException) {
          context.getString(R.string.merger_error_needEmptyFolder)
        } else {
          e.localizedMessage ?: e.toString()
        }
        mutableExportState.value = ExportState.Failure(message)
      }
    }
  }

  private companion object {
    const val OPTIONS_STATE = "mergerOptions"
  }
}
