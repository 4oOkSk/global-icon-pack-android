package com.richardluo.globalIconPack.ui

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Help
import androidx.compose.material.icons.automirrored.outlined.Shortcut
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.Backpack
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Contrast
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Merge
import androidx.compose.material.icons.outlined.ModeNight
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.SettingsRemote
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.richardluo.globalIconPack.MODE_LOCAL
import com.richardluo.globalIconPack.MODE_PROVIDER
import com.richardluo.globalIconPack.MODE_SHARE
import com.richardluo.globalIconPack.Pref
import com.richardluo.globalIconPack.R
import com.richardluo.globalIconPack.iconPack.resolveDatabasePath
import com.richardluo.globalIconPack.ui.components.IconButtonStyle
import com.richardluo.globalIconPack.ui.components.IconButtonWithTooltip
import com.richardluo.globalIconPack.ui.components.IconPackItem
import com.richardluo.globalIconPack.ui.components.ListItem
import com.richardluo.globalIconPack.ui.components.ListItemPos
import com.richardluo.globalIconPack.ui.components.ProvideMyPreferenceTheme
import com.richardluo.globalIconPack.ui.components.SampleTheme
import com.richardluo.globalIconPack.ui.components.TextFieldDialogContent
import com.richardluo.globalIconPack.ui.components.TwoLineText
import com.richardluo.globalIconPack.ui.components.dialogPreference
import com.richardluo.globalIconPack.ui.components.mapListPreference
import com.richardluo.globalIconPack.ui.components.myListPreference
import com.richardluo.globalIconPack.ui.components.myPreference
import com.richardluo.globalIconPack.ui.components.mySwitchPreference
import com.richardluo.globalIconPack.ui.components.toShape
import com.richardluo.globalIconPack.ui.repo.IconPackApps
import com.richardluo.globalIconPack.ui.utils.get
import com.richardluo.globalIconPack.utils.isAndroidPackageName
import me.zhanghai.compose.preference.LocalPreferenceFlow
import me.zhanghai.compose.preference.ProvidePreferenceLocals

object MainPreference {
  @Composable
  fun General(modifier: Modifier = Modifier, contentPadding: PaddingValues = PaddingValues(0.dp)) {
    val context = LocalContext.current

    LazyColumn(modifier = modifier, contentPadding = contentPadding) {
      item(key = "rootStatus", contentType = "RootStatusPreference") {
        RootStatusPreference()
      }
      spacer()
      myListPreference(
        modifier = { Modifier.topPreference(it) },
        icon = { AnimatedContent(it) { Icon(modeToIcon(it), null) } },
        key = Pref.MODE.key,
        defaultValue = Pref.MODE.def,
        values = listOf(MODE_SHARE, MODE_PROVIDER, MODE_LOCAL),
        title = { TwoLineText(modeToTitle(context, it)) },
        summary = { Text(modeToSummary(context, it)) },
      ) { pos, value, currentValue, onClick ->
        ModeItem(pos, value, value == currentValue, onClick)
      }
      mapListPreference(
        modifier = { Modifier.middlePreference(it) },
        icon = { Icon(Icons.Outlined.Backpack, null) },
        key = Pref.ICON_PACK.key,
        defaultValue = Pref.ICON_PACK.def,
        getValueMap = { IconPackApps.flow.collectAsState(null).value },
        title = { TwoLineText(stringResource(R.string.general_iconPack)) },
        summary = { key, value ->
          Text(
            value?.label
              ?: key.takeIf { it.isNotEmpty() }
              ?: stringResource(R.string.general_iconPack_summary)
          )
        },
      ) { pos, key, value, currentKey, onClick ->
        IconPackItem(key, value, key == currentKey, pos.toShape(), onClick)
      }
      mySwitchPreference(
        modifier = { Modifier.middlePreference(it) },
        icon = {},
        key = Pref.ICON_PACK_AS_FALLBACK.key,
        defaultValue = Pref.ICON_PACK_AS_FALLBACK.def,
        title = { TwoLineText(stringResource(R.string.general_iconPackAsFallback)) },
        summary = { TwoLineText(stringResource(R.string.general_iconPackAsFallback_summary)) },
      )
      mySwitchPreference(
        modifier = { Modifier.middlePreference(it) },
        icon = { Icon(Icons.AutoMirrored.Outlined.Shortcut, null) },
        key = Pref.SHORTCUT.key,
        defaultValue = Pref.SHORTCUT.def,
        title = { TwoLineText(stringResource(R.string.general_shortcut)) },
      )
      mySwitchPreference(
        modifier = { Modifier.middlePreference(it) },
        icon = { Icon(Icons.Outlined.Contrast, null) },
        key = Pref.FORCE_MONOCHROME.key,
        defaultValue = Pref.FORCE_MONOCHROME.def,
        title = { TwoLineText(stringResource(R.string.general_forceMonochrome)) },
      )
      myPreference(
        modifier = { Modifier.bottomPreference(it) },
        icon = { Icon(Icons.Outlined.Merge, null) },
        key = "openMerger",
        onClick = { context.startActivity(Intent(context, IconPackMergerActivity::class.java)) },
        title = { TwoLineText(stringResource(R.string.general_mergeIconPack)) },
        summary = { TwoLineText(stringResource(R.string.general_mergeIconPack_summary)) },
      )
      spacer()
      mySwitchPreference(
        modifier = { Modifier.singlePreference(it) },
        icon = { Icon(Icons.Outlined.Notifications, null) },
        key = Pref.NOTIFICATION_ICONS.key,
        defaultValue = Pref.NOTIFICATION_ICONS.def,
        enabled = { it.get(Pref.ICON_PACK).isNotEmpty() },
        title = { TwoLineText(stringResource(R.string.general_notificationIcons)) },
        summary = {
          val pref by LocalPreferenceFlow.current.collectAsState()
          val summary = if (pref.get(Pref.ICON_PACK).isEmpty()) {
            "${stringResource(R.string.general_iconPack)} · ${stringResource(R.string.common_empty)}"
          } else stringResource(R.string.general_notificationIcons_summary)
          TwoLineText(summary)
        },
      )
    }
  }

  @Composable
  fun IconPack(modifier: Modifier = Modifier, contentPadding: PaddingValues = PaddingValues(0.dp)) {
    val context = LocalContext.current

    LazyColumn(modifier = modifier, contentPadding = contentPadding) {
      myPreference(
        modifier = { Modifier.singlePreference(it) },
        icon = { Icon(Icons.Outlined.Edit, null) },
        key = "iconVariant",
        enabled = { it.get(Pref.MODE) != MODE_LOCAL && it.get(Pref.ICON_PACK).isNotEmpty() },
        onClick = { context.startActivity(Intent(context, IconVariantActivity::class.java)) },
        title = { TwoLineText(stringResource(R.string.iconPack_iconVariant)) },
        summary = { TwoLineText(stringResource(R.string.iconPack_iconVariant_summary)) },
      )
      spacer()
      fallbackPref(context)
    }
  }

  @Composable
  fun Pixel(modifier: Modifier = Modifier, contentPadding: PaddingValues = PaddingValues(0.dp)) {
    val context = LocalContext.current
    LazyColumn(modifier = modifier, contentPadding = contentPadding) {
      dialogPreference(
        modifier = { Modifier.topPreference(it) },
        icon = { Icon(Icons.Outlined.Apps, null) },
        key = Pref.PIXEL_LAUNCHER_PACKAGE.key,
        defaultValue = Pref.PIXEL_LAUNCHER_PACKAGE.def,
        title = { TwoLineText(stringResource(R.string.pixel_pixelLauncherPackage)) },
        summary = {
          TwoLineText(
            if (it == Pref.PIXEL_LAUNCHER_PACKAGE.def)
              stringResource(R.string.pixel_pixelLauncherPackage_summary)
            else it
          )
        },
      ) { state, dismiss ->
        TextFieldDialogContent(
          initValue = state.value,
          onCancel = dismiss,
          trailingIcon = {
            IconButtonWithTooltip(Icons.Outlined.Restore, stringResource(R.string.icons_restoreDefault), IconButtonStyle.None) {
              it.setTextAndPlaceCursorAtEnd(Pref.PIXEL_LAUNCHER_PACKAGE.def)
            }
          },
        ) {
          val packageName = it.toString()
          if (isAndroidPackageName(packageName)) {
            state.value = packageName
            dismiss()
          } else {
            Toast.makeText(context, R.string.invalid_launcher, Toast.LENGTH_LONG).show()
          }
        }
      }
      mySwitchPreference(
        modifier = { Modifier.bottomPreference(it) },
        icon = {},
        key = Pref.NO_SHADOW.key,
        defaultValue = Pref.NO_SHADOW.def,
        title = { TwoLineText(stringResource(R.string.pixel_noShadow)) },
        summary = { TwoLineText(stringResource(R.string.pixel_noShadow_summary)) },
      )
      spacer()
      mySwitchPreference(
        modifier = { Modifier.topPreference(it) },
        icon = { Icon(Icons.Outlined.CalendarMonth, null) },
        key = Pref.FORCE_LOAD_CLOCK_AND_CALENDAR.key,
        defaultValue = Pref.FORCE_LOAD_CLOCK_AND_CALENDAR.def,
        title = { TwoLineText(stringResource(R.string.pixel_forceLoadClockAndCalendar)) },
      )
      mySwitchPreference(
        modifier = { Modifier.bottomPreference(it) },
        icon = {},
        enabled = { it.get(Pref.FORCE_LOAD_CLOCK_AND_CALENDAR) },
        key = Pref.CLOCK_USE_FALLBACK_MASK.key,
        defaultValue = Pref.CLOCK_USE_FALLBACK_MASK.def,
        title = { TwoLineText(stringResource(R.string.pixel_clockUseFallbackMask)) },
      )
      spacer()
      mySwitchPreference(
        modifier = { Modifier.singlePreference(it) },
        icon = {},
        key = Pref.FORCE_ACTIVITY_ICON_FOR_TASK.key,
        defaultValue = Pref.FORCE_ACTIVITY_ICON_FOR_TASK.def,
        title = { TwoLineText(stringResource(R.string.pixel_forceActivityIconForTask)) },
        summary = { TwoLineText(stringResource(R.string.pixel_forceActivityIconForTask_summary)) },
      )
      spacer()
      mySwitchPreference(
        modifier = { Modifier.singlePreference(it) },
        icon = { Icon(Icons.Outlined.ModeNight, null) },
        key = Pref.RELOAD_ICON_ON_THEME_CHANGE.key,
        defaultValue = Pref.RELOAD_ICON_ON_THEME_CHANGE.def,
        title = { TwoLineText(stringResource(R.string.pixel_reloadIconOnThemeChange)) },
        summary = { TwoLineText(stringResource(R.string.pixel_reloadIconOnThemeChange_summary)) },
      )
    }
  }

  @Composable
  fun ModeItem(pos: ListItemPos, mode: String, selected: Boolean = false, onClick: () -> Unit) {
    val context = LocalContext.current
    ListItem(
      { Icon(modeToIcon(mode), null) },
      { Text(modeToTitle(context, mode)) },
      { Text(modeToSummary(context, mode)) },
      selected,
      pos.toShape(),
      onClick = onClick,
    )
  }

  fun modeToIcon(mode: String) =
    when (mode) {
      MODE_SHARE -> Icons.Outlined.Share
      MODE_PROVIDER -> Icons.Outlined.SettingsRemote
      MODE_LOCAL -> Icons.Outlined.Memory
      else -> Icons.AutoMirrored.Outlined.Help
    }

  fun modeToTitle(context: Context, mode: String) =
    when (mode) {
      MODE_SHARE -> context.getString(R.string.general_mode_shareMode)
      MODE_PROVIDER -> context.getString(R.string.general_mode_providerMode)
      MODE_LOCAL -> context.getString(R.string.general_mode_localMode)
      else -> mode
    }

  fun modeToSummary(context: Context, mode: String) =
    when (mode) {
      MODE_SHARE -> {
        val summary = context.getString(R.string.general_mode_shareMode_summary)
        val path = resolveDatabasePath(null, shared = true)
        if ("%1\$s" in summary) context.getString(R.string.general_mode_shareMode_summary, path)
        else legacyShareSummary(summary, path)
      }
      MODE_PROVIDER -> context.getString(R.string.general_mode_providerMode_summary)
      MODE_LOCAL -> context.getString(R.string.general_mode_localMode_summary)
      else -> mode
    }
}

@Preview(showBackground = true)
@Composable
private fun GeneralPreview() {
  SampleTheme {
    ProvideMyPreferenceTheme {
      ProvidePreferenceLocals {
        MainPreference.General()
      }
    }
  }
}

@Preview(showBackground = true)
@Composable
private fun IconPackPreview() {
  SampleTheme {
    ProvideMyPreferenceTheme { ProvidePreferenceLocals { MainPreference.IconPack() } }
  }
}

@Preview(showBackground = true)
@Composable
private fun PixelPreview() {
  SampleTheme {
    ProvideMyPreferenceTheme { ProvidePreferenceLocals { MainPreference.Pixel() } }
  }
}

// Existing translations may contain a literal path, including zero-width word breaks.
internal fun legacyShareSummary(summary: String, path: String): String {
  val start = summary.indexOf("/data/")
  val end = summary.indexOf("globalIconPack", start)
  if (start < 0 || end < 0) return "$summary\n$path"
  val suffix = summary.substring(end + "globalIconPack".length).removePrefix("/iconPack.db")
  return summary.take(start) + path + suffix
}
