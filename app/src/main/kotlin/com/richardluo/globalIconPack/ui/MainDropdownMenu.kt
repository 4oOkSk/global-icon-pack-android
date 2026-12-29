package com.richardluo.globalIconPack.ui

import android.content.Intent
import android.util.Log
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Coffee
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.core.net.toUri
import com.richardluo.globalIconPack.Pref
import com.richardluo.globalIconPack.R
import com.richardluo.globalIconPack.get
import com.richardluo.globalIconPack.ui.components.CustomSnackbarVisuals
import com.richardluo.globalIconPack.ui.components.IconButtonWithTooltip
import com.richardluo.globalIconPack.ui.components.MyDropdownMenu
import com.richardluo.globalIconPack.ui.components.SnackbarType
import com.richardluo.globalIconPack.ui.utils.msg
import com.richardluo.globalIconPack.utils.Logger.TAG
import com.richardluo.globalIconPack.utils.WorldPreference
import com.richardluo.globalIconPack.utils.isAndroidPackageName
import com.topjohnwu.superuser.Shell
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun MainDropdownMenu(snackbarState: SnackbarHostState) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  var expand by rememberSaveable { mutableStateOf(false) }

  val res = LocalResources.current
  suspend fun showResult(error: String?) {
    if (error != null) Log.e(TAG, error)
    snackbarState.showSnackbar(
      CustomSnackbarVisuals(
        if (error == null) SnackbarType.Success else SnackbarType.Error,
        error ?: res.getString(R.string.mainMenu_info_restarted),
        withDismissAction = true,
        duration = SnackbarDuration.Long,
      )
    )
  }

  fun runCommands(action: () -> String?) {
    expand = false
    scope.launch {
      val error = withContext(Dispatchers.IO) {
        try {
          action()
        } catch (e: Exception) {
          Log.e(TAG, "Restart failed", e)
          e.toString()
        }
      }
      showResult(error)
    }
  }

  IconButtonWithTooltip(Icons.Outlined.MoreVert, stringResource(R.string.common_moreOptions)) {
    expand = !expand
  }
  MyDropdownMenu(expanded = expand, onDismissRequest = { expand = false }) {
    DropdownMenuItem(
      leadingIcon = {},
      text = { Text(stringResource(R.string.mainMenu_restartSystemUI)) },
      onClick = {
        runCommands {
          Shell.cmd("killall ${shellQuote("com.android.systemui")}").exec()
            .takeUnless { it.isSuccess }?.msg
        }
      },
    )
    DropdownMenuItem(
      leadingIcon = {},
      text = { Text(stringResource(R.string.mainMenu_restartLauncher)) },
      onClick = {
        runCommands {
          val launcher = WorldPreference.getInApp().get(Pref.PIXEL_LAUNCHER_PACKAGE)
          if (!isAndroidPackageName(launcher)) {
            return@runCommands res.getString(R.string.invalid_launcher)
          }
          val userDataRoot = context.dataDir.parentFile
            ?: return@runCommands res.getString(R.string.invalid_data_dir)
          val appDir = File(userDataRoot, launcher).path
          val dbDir = "$appDir/databases"
          val files = sqliteFiles("$dbDir/app_icons.db")
            .joinToString(" ", transform = ::shellQuote)
          Shell.cmd(
            "am force-stop ${shellQuote(launcher)} && " +
              "test ! -L ${shellQuote(appDir)} && test ! -L ${shellQuote(dbDir)} && rm -f $files"
          ).exec()
            .takeUnless { it.isSuccess }?.msg
        }
      },
    )
    DropdownMenuItem(
      leadingIcon = {},
      text = { Text(stringResource(R.string.mainMenu_restartOthers)) },
      onClick = {
        runCommands {
          val failures = listOf(
            "com.android.settings",
            "com.google.android.settings.intelligence",
            "com.android.intentresolver",
            "com.android.permissioncontroller",
          ).mapNotNull { target ->
            try {
              val pkg = shellQuote(target)
              val result = Shell.cmd(
                "if pm path $pkg | grep -q '^package:'; then am force-stop $pkg; fi"
              ).exec()
              if (result.isSuccess) null else "$target (${result.msg})"
            } catch (e: Exception) {
              "$target ($e)"
            }
          }
          failures.takeIf { it.isNotEmpty() }?.joinToString("\n")
        }
      },
    )
    HorizontalDivider()
    DropdownMenuItem(
      leadingIcon = { Icon(Icons.Outlined.Language, null) },
      text = { Text(stringResource(R.string.mainMenu_openCrowdin)) },
      onClick = {
        context.startActivity(
          Intent(Intent.ACTION_VIEW, "https://crowdin.com/project/global-icon-pack-android".toUri())
        )
        expand = false
      },
    )
    DropdownMenuItem(
      leadingIcon = { Icon(Icons.Outlined.Code, null) },
      text = { Text(stringResource(R.string.mainMenu_openGithub)) },
      onClick = {
        context.startActivity(
          Intent(
            Intent.ACTION_VIEW,
            "https://github.com/RichardLuo0/global-icon-pack-android".toUri(),
          )
        )
        expand = false
      },
    )
    DropdownMenuItem(
      leadingIcon = { Icon(Icons.Outlined.Coffee, null) },
      text = { Text(stringResource(R.string.mainMenu_buyMeACoffee)) },
      onClick = {
        context.startActivity(Intent(Intent.ACTION_VIEW, "https://ko-fi.com/richardluo".toUri()))
        expand = false
      },
    )
  }
}
