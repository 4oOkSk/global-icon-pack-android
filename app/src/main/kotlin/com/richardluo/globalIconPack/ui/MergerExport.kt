package com.richardluo.globalIconPack.ui

import android.content.ComponentName
import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.richardluo.globalIconPack.R
import com.richardluo.globalIconPack.ui.components.IconChooserSheet
import com.richardluo.globalIconPack.ui.components.LazyImage
import com.richardluo.globalIconPack.ui.components.LoadingDialog
import com.richardluo.globalIconPack.ui.components.StaticImageHolder
import com.richardluo.globalIconPack.ui.model.CompInfo
import com.richardluo.globalIconPack.ui.model.IconEntryWithPack
import com.richardluo.globalIconPack.ui.model.VariantPackIcon
import com.richardluo.globalIconPack.ui.viewModel.IconChooserVM
import com.richardluo.globalIconPack.ui.viewModel.MergerVM
import com.richardluo.globalIconPack.ui.viewModel.MergerVM.ExportState
import kotlinx.parcelize.Parcelize

@Composable
internal fun ExportStatus(vm: MergerVM) {
  when (val state = vm.exportState.collectAsStateWithLifecycle().value) {
    ExportState.Idle -> Unit
    is ExportState.Writing -> with(state.progress) {
      LoadingDialog(percentage, "$current/$total $info")
    }
    ExportState.Success, is ExportState.Failure -> {
      val failed = state is ExportState.Failure
      val message = if (state is ExportState.Failure) state.message
        else stringResource(R.string.merger_info_instruction)
      AlertDialog(
        onDismissRequest = vm::dismissExportResult,
        icon = if (failed) null else {
          { Icon(Icons.Outlined.Notifications, contentDescription = null) }
        },
        title = { Text(stringResource(if (failed) R.string.common_warning else R.string.common_notice)) },
        text = { Text(message) },
        confirmButton = {
          TextButton(onClick = vm::dismissExportResult) { Text(stringResource(android.R.string.ok)) }
        },
      )
    }
  }
}

@Parcelize
private class NewPackCompInfo(
  override val componentName: ComponentName,
  override val label: String,
) : CompInfo() {
  constructor(pack: String) : this(ComponentName(pack, ""), "")

  override fun getIcon(context: Context) = null
}

@Composable
internal fun PackInfoForm(vm: MergerVM, contentPadding: PaddingValues, validate: Boolean) {
  val iconChooser: IconChooserVM = viewModel(key = "newPackIconIconChooser")

  val resources = LocalResources.current
  val theme = LocalContext.current.theme
  val symDefAppIconHolder = remember(resources, theme, LocalConfiguration.current) {
    StaticImageHolder(
      resources.getDrawable(android.R.drawable.sym_def_app_icon, theme).toBitmap().asImageBitmap()
    )
  }

  val keyboardController = LocalSoftwareKeyboardController.current
  val focusManager = LocalFocusManager.current
  Column(
    modifier =
      Modifier.fillMaxSize().verticalScroll(rememberScrollState()).clickable(
        indication = null,
        interactionSource = remember { MutableInteractionSource() },
      ) {
        keyboardController?.hide()
        focusManager.clearFocus(true)
      },
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Spacer(modifier = Modifier.height(contentPadding.calculateTopPadding()))
    Card(
      modifier = Modifier.padding(8.dp).wrapContentHeight().widthIn(max = 400.dp),
      colors =
        CardDefaults.cardColors()
          .copy(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
      Column(
        modifier = Modifier.padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        LazyImage(
          contentDescription = stringResource(R.string.choose_pack_icon),
          modifier =
            Modifier.align(Alignment.CenterHorizontally)
              .clickable {
                val iconPack = vm.baseIconPack ?: return@clickable
                iconChooser.open(NewPackCompInfo(iconPack.pack), iconPack)
              }
              .padding(12.dp)
              .size(72.dp),
          contentScale = ContentScale.Crop,
          imageHolder =
            remember(vm.newPackIcon) {
              vm.newPackIcon?.let { vm.getImageHolder(it) } ?: symDefAppIconHolder
            },
        )
        OutlinedTextField(
          value = vm.newPackName,
          onValueChange = { vm.newPackName = it },
          label = { Text(stringResource(R.string.merger_newPack_Name)) },
          modifier = Modifier.fillMaxWidth(),
          singleLine = true,
          isError = validate && !vm.isNewPackNameValid,
          supportingText = if (validate && !vm.isNewPackNameValid) {
            { Text(stringResource(R.string.common_empty)) }
          } else null,
        )
        OutlinedTextField(
          value = vm.newPackPackage,
          onValueChange = { vm.newPackPackage = it },
          label = { Text(stringResource(R.string.merger_newPack_Package)) },
          modifier = Modifier.fillMaxWidth(),
          singleLine = true,
          isError = validate && !vm.isNewPackPackageValid,
          supportingText = if (validate && !vm.isNewPackPackageValid) {
            { Text("com.example.iconpack") }
          } else null,
        )
        Row(
          modifier =
            Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).clickable {
              vm.installedAppsOnly = !vm.installedAppsOnly
            },
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Checkbox(
            checked = vm.installedAppsOnly,
            onCheckedChange = { vm.installedAppsOnly = it },
          )
          Text(
            text = stringResource(R.string.merger_newPack_installedAppsOnly),
            modifier = Modifier.fillMaxWidth(),
          )
        }
      }
    }
    Spacer(modifier = Modifier.height(contentPadding.calculateBottomPadding()))
  }

  IconChooserSheet(iconChooser, { symDefAppIconHolder }) { _, icon ->
    vm.newPackIcon =
      if (icon is VariantPackIcon) IconEntryWithPack(icon.entry, icon.pack) else null
  }
}
