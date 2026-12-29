package com.richardluo.globalIconPack.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FormatColorFill
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.richardluo.globalIconPack.R
import com.richardluo.globalIconPack.ui.components.AnimatedLoadingCircle
import com.richardluo.globalIconPack.ui.components.AppFilterButtonGroup
import com.richardluo.globalIconPack.ui.components.AppIcon
import com.richardluo.globalIconPack.ui.components.AutoFillDialog
import com.richardluo.globalIconPack.ui.components.IconButtonWithTooltip
import com.richardluo.globalIconPack.ui.components.IconPackItem
import com.richardluo.globalIconPack.ui.components.LazyDialog
import com.richardluo.globalIconPack.ui.components.ListItemPos
import com.richardluo.globalIconPack.ui.components.LocalBackStack
import com.richardluo.globalIconPack.ui.components.MyDropdownMenu
import com.richardluo.globalIconPack.ui.components.ScrollIndicator
import com.richardluo.globalIconPack.ui.components.appFilterHeight
import com.richardluo.globalIconPack.ui.components.myPreferenceTheme
import com.richardluo.globalIconPack.ui.components.toShape
import com.richardluo.globalIconPack.ui.repo.IconPackApps
import com.richardluo.globalIconPack.ui.state.rememberAutoFillState
import com.richardluo.globalIconPack.ui.utils.getValue
import com.richardluo.globalIconPack.ui.utils.newPadding
import com.richardluo.globalIconPack.ui.viewModel.MergerVM
import me.zhanghai.compose.preference.ProvidePreferenceLocals

@Composable
internal fun ChooseBasePack(vm: MergerVM, contentPadding: PaddingValues, scrollToNextPage: () -> Unit) {
  val valueMap = IconPackApps.flow.collectAsState(null).value
  AnimatedLoadingCircle(valueMap) { valueMap ->
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
      LazyColumn(
        modifier = Modifier.widthIn(max = 400.dp).fillMaxHeight(),
        contentPadding = contentPadding.newPadding { top += 4.dp },
      ) {
        itemsIndexed(valueMap.toList()) { index, (pack, app) ->
          val selected = pack == vm.basePack
          IconPackItem(pack, app, selected, ListItemPos.from(index, valueMap.size).toShape()) {
            vm.basePack = pack
            scrollToNextPage()
          }
        }
      }
    }
  }
}

@Composable
internal fun IconList(
  vm: MergerVM,
  contentPadding: PaddingValues,
  iconOptionDialogState: MutableState<Boolean>,
) {
  val backStack = LocalBackStack.current!!
  val appFilterVPadding = 4.dp

  Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
    val icons = vm.filteredIconsFlow.getValue(null)
    AnimatedLoadingCircle(icons) { icons ->
      LazyVerticalGrid(
        modifier = Modifier.fillMaxSize().padding(horizontal = 2.dp),
        contentPadding =
          contentPadding.newPadding { top += appFilterHeight + appFilterVPadding * 2 },
        columns = GridCells.Adaptive(minSize = 74.dp),
      ) {
        items(icons, key = { it.info.componentName }) {
          val (info, entry) = it
          AppIcon(
            info.label,
            imageHolder =
              remember(
                if (entry != null) "${entry.pack.pack}/icon/${entry.entry.type}/${entry.entry.name}"
                else "${vm.basePack}/fallback/${vm.iconCacheToken}"
              ) {
                vm.getImageHolder(it)
              },
            shareKey = info.componentName.packageName,
          ) {
            backStack.add(AppIconListPageNavKey(it))
          }
        }
      }
    }

    AppFilterButtonGroup(
      Modifier.padding(vertical = appFilterVPadding, horizontal = 8.dp).fillMaxWidth(),
      vm.filterType,
    )
  }

  val iconOptionScrollState = rememberLazyListState()
  LazyDialog(
    iconOptionDialogState,
    title = { Text(stringResource(R.string.common_options)) },
    value = vm.optionsFlow,
  ) {
    ProvidePreferenceLocals(flow = it, myPreferenceTheme()) {
      ScrollIndicator(modifier = Modifier.padding(top = 8.dp), state = iconOptionScrollState) {
        FallbackPreferences(state = it)
      }
    }
  }
}

@Composable
internal fun IconListActions(vm: MergerVM, onSearch: () -> Unit) {
  IconButtonWithTooltip(
    Icons.Outlined.Search,
    stringResource(R.string.common_search),
    onClick = onSearch,
  )
  var expand by rememberSaveable { mutableStateOf(false) }
  val autoFillState = rememberAutoFillState()
  IconButtonWithTooltip(Icons.Outlined.MoreVert, stringResource(R.string.common_moreOptions)) {
    expand = true
  }
  MyDropdownMenu(expanded = expand, onDismissRequest = { expand = false }) {
    DropdownMenuItem(
      leadingIcon = { Icon(Icons.Outlined.FormatColorFill, null) },
      text = { Text(stringResource(R.string.autoFill)) },
      onClick = {
        autoFillState.open(vm.basePack ?: return@DropdownMenuItem)
        expand = false
      },
    )
    DropdownMenuItem(
      leadingIcon = { Icon(Icons.Outlined.Restore, null) },
      text = { Text(stringResource(R.string.icons_restoreDefault)) },
      onClick = {
        vm.restoreDefault()
        expand = false
      },
    )
  }
  AutoFillDialog(autoFillState) { vm.autoFill(it) }
}
