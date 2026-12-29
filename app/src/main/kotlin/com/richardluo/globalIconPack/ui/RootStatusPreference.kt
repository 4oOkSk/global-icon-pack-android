package com.richardluo.globalIconPack.ui

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.KeyOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.richardluo.globalIconPack.R
import com.richardluo.globalIconPack.ui.components.TwoLineText
import com.topjohnwu.superuser.Shell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.zhanghai.compose.preference.Preference

@Composable
internal fun RootStatusPreference() {
  var rooted by remember { mutableStateOf(Shell.isAppGrantedRoot() == true) }
  var refresh by remember { mutableIntStateOf(0) }
  val interactionSource = remember { MutableInteractionSource() }

  fun refreshRoot() {
    refresh++
  }

  LaunchedEffect(refresh) {
    val forceRefresh = refresh > 0
    rooted = withContext(Dispatchers.IO) {
      runCatching {
        if (forceRefresh) Shell.getCachedShell()?.takeUnless { it.isRoot }?.close()
        Shell.getShell().isRoot
      }.getOrDefault(false)
    }
  }

  Crossfade(rooted) { granted ->
    val scheme = MaterialTheme.colorScheme
    val background = if (granted) scheme.primaryContainer else scheme.errorContainer
    val foreground = if (granted) scheme.onPrimaryContainer else scheme.onErrorContainer
    val summary = if (granted) R.string.general_rootStatus_rooted else R.string.general_rootStatus_notRooted
    Preference(
      title = { TwoLineText(stringResource(R.string.general_rootStatus), color = foreground) },
      summary = { TwoLineText(stringResource(summary), color = foreground) },
      icon = { Icon(if (granted) Icons.Outlined.Key else Icons.Outlined.KeyOff, null, tint = foreground) },
      modifier = Modifier.singlePreference(interactionSource).background(background)
        .clickable(interactionSource, ripple(), onClick = ::refreshRoot),
      enabled = true,
    )
  }
}
