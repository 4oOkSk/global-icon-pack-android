package com.richardluo.globalIconPack.ui

import android.content.Context
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FlipToFront
import androidx.compose.material.icons.outlined.PhotoSizeSelectSmall
import androidx.compose.material.icons.outlined.SettingsBackupRestore
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.richardluo.globalIconPack.Pref
import com.richardluo.globalIconPack.R
import com.richardluo.globalIconPack.ui.components.OneLineText
import com.richardluo.globalIconPack.ui.components.TwoLineText
import com.richardluo.globalIconPack.ui.components.mySliderPreference
import com.richardluo.globalIconPack.ui.components.mySwitchPreference
import com.richardluo.globalIconPack.ui.utils.get

@Composable
internal fun FallbackPreferences(modifier: Modifier = Modifier, state: LazyListState = rememberLazyListState()) {
  val context = LocalContext.current

  LazyColumn(modifier = modifier, state = state) { fallbackPref(context) }
}

internal fun LazyListScope.fallbackPref(context: Context) {
  mySwitchPreference(
    modifier = { Modifier.topPreference(it) },
    icon = { Icon(Icons.Outlined.SettingsBackupRestore, null) },
    key = Pref.ICON_FALLBACK.key,
    defaultValue = Pref.ICON_FALLBACK.def,
    title = { TwoLineText(stringResource(R.string.iconPack_iconFallback)) },
    summary = { TwoLineText(stringResource(R.string.iconPack_iconFallback_summary)) },
  )
  mySwitchPreference(
    modifier = { Modifier.middlePreference(it) },
    icon = {},
    enabled = { it.get(Pref.ICON_FALLBACK) },
    key = Pref.SCALE_ONLY_FOREGROUND.key,
    defaultValue = Pref.SCALE_ONLY_FOREGROUND.def,
    title = { TwoLineText(stringResource(R.string.iconPack_scaleOnlyForeground)) },
  )
  mySwitchPreference(
    modifier = { Modifier.middlePreference(it) },
    icon = {},
    enabled = { it.get(Pref.ICON_FALLBACK) },
    key = Pref.BACK_AS_ADAPTIVE_BACK.key,
    defaultValue = Pref.BACK_AS_ADAPTIVE_BACK.def,
    title = { TwoLineText(stringResource(R.string.iconPack_backAsAdaptiveBack)) },
  )
  mySliderPreference(
    modifier = { Modifier.middlePreference(it) },
    icon = {},
    enabled = { it.get(Pref.ICON_FALLBACK) },
    key = Pref.NON_ADAPTIVE_SCALE.key,
    defaultValue = Pref.NON_ADAPTIVE_SCALE.def,
    valueRange = 0.1f..1.5f,
    valueSteps = 13,
    title = { TwoLineText(stringResource(R.string.iconPack_nonAdaptiveScale)) },
    summary = { OneLineText(formatScale(it)) },
    valueToText = ::formatScale,
  )
  mySwitchPreference(
    modifier = { Modifier.bottomPreference(it) },
    icon = {},
    enabled = { it.get(Pref.ICON_FALLBACK) },
    key = Pref.CONVERT_TO_ADAPTIVE.key,
    defaultValue = Pref.CONVERT_TO_ADAPTIVE.def,
    title = { TwoLineText(stringResource(R.string.iconPack_convertToAdaptive)) },
    summary = { TwoLineText(stringResource(R.string.iconPack_convertToAdaptive_summary)) },
  )
  spacer()
  mySwitchPreference(
    modifier = { Modifier.topPreference(it) },
    icon = {},
    enabled = { it.get(Pref.ICON_FALLBACK) },
    key = Pref.OVERRIDE_ICON_FALLBACK.key,
    defaultValue = Pref.OVERRIDE_ICON_FALLBACK.def,
    title = { TwoLineText(stringResource(R.string.iconPack_overrideIconFallback)) },
    summary = { TwoLineText(stringResource(R.string.iconPack_overrideIconFallback_summary)) },
  )
  mySliderPreference(
    modifier = { Modifier.middlePreference(it) },
    icon = { Icon(Icons.Outlined.PhotoSizeSelectSmall, null) },
    enabled = { it.get(Pref.ICON_FALLBACK) && it.get(Pref.OVERRIDE_ICON_FALLBACK) },
    key = Pref.ICON_PACK_SCALE.key,
    defaultValue = Pref.ICON_PACK_SCALE.def,
    valueRange = 0.1f..1.5f,
    valueSteps = 13,
    title = { TwoLineText(stringResource(R.string.iconPack_iconPackScale)) },
    summary = { OneLineText(formatScale(it)) },
    valueToText = ::formatScale,
  )
  shapePreferences(context)
  mySwitchPreference(
    modifier = { Modifier.bottomPreference(it) },
    icon = { Icon(Icons.Outlined.FlipToFront, null) },
    enabled = { it.get(Pref.ICON_FALLBACK) && it.get(Pref.OVERRIDE_ICON_FALLBACK) },
    key = Pref.ICON_PACK_ENABLE_UPON.key,
    defaultValue = Pref.ICON_PACK_ENABLE_UPON.def,
    title = { TwoLineText(stringResource(R.string.iconPack_iconPackEnableUpon)) },
  )
}
