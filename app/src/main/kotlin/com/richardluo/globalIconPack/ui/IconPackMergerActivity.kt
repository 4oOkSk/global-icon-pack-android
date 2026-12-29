package com.richardluo.globalIconPack.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.Done
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.navigation3.runtime.NavKey
import com.richardluo.globalIconPack.R
import com.richardluo.globalIconPack.ui.components.AnimatedFab
import com.richardluo.globalIconPack.ui.components.AnimatedNavHost
import com.richardluo.globalIconPack.ui.components.ExpandedScrollConnection
import com.richardluo.globalIconPack.ui.components.FabDesc
import com.richardluo.globalIconPack.ui.components.IconButtonWithTooltip
import com.richardluo.globalIconPack.ui.components.LoadingDialog
import com.richardluo.globalIconPack.ui.components.SampleTheme
import com.richardluo.globalIconPack.ui.components.WarnDialog
import com.richardluo.globalIconPack.ui.components.WithSearch
import com.richardluo.globalIconPack.ui.components.clearFocusOnScroll
import com.richardluo.globalIconPack.ui.components.fabHeight
import com.richardluo.globalIconPack.ui.components.fabSpacing
import com.richardluo.globalIconPack.ui.components.fabsBottomSpacing
import com.richardluo.globalIconPack.ui.utils.consumable
import com.richardluo.globalIconPack.ui.utils.newPadding
import com.richardluo.globalIconPack.ui.viewModel.MergerVM
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

@Serializable private object IconPackMergerActivityNavKey : NavKey

class IconPackMergerActivity : ComponentActivity() {
  private val vm: MergerVM by viewModels()

  override fun onCreate(savedInstanceState: Bundle?) {
    enableEdgeToEdge()
    super.onCreate(savedInstanceState)

    setContent {
      SampleTheme {
        AnimatedNavHost(IconPackMergerActivityNavKey) {
          entry(IconPackMergerActivityNavKey) { Screen() }
          entry<AppIconListPageNavKey> { AppIconListPage(vm, it.icon) }
        }
        ExportStatus(vm)
      }
    }
  }

  private class Page(
    val title: String,
    val actions: @Composable (RowScope.() -> Unit)? = null,
    val fab: @Composable (() -> Unit)? = null,
    val animatedFab: (PagerState) -> FabDesc? = { null },
    val userScrollEnabled: () -> Boolean = { true },
    val screen: @Composable (PaddingValues, PagerState) -> Unit,
  )

  @Composable
  private fun Screen() {
    val expandSearchBar = rememberSaveable { mutableStateOf(false) }
    val iconOptionDialogState = rememberSaveable { mutableStateOf(false) }
    val warningDialogState = rememberSaveable { mutableStateOf(false) }
    val validateForm = rememberSaveable { mutableStateOf(false) }

    val expandedScrollConnection = remember { ExpandedScrollConnection() }
    val coroutineScope = rememberCoroutineScope()

    val nextStep = { pagerState: PagerState ->
      FabDesc(Icons.AutoMirrored.Outlined.ArrowForward, getString(R.string.merger_nextStep)) {
        coroutineScope.launch { pagerState.animateScrollToPage(pagerState.currentPage + 1) }
      }
    }
    val done = remember {
      FabDesc(Icons.Outlined.Done, getString(R.string.merger_done)) {
        validateForm.value = true
        if (vm.basePack != null && vm.isExportFormValid) warningDialogState.value = true
      }
    }

    val pages = remember {
      arrayOf(
        Page(
          getString(R.string.merger_basePack_title),
          animatedFab = { if (vm.basePack == null) null else nextStep(it) },
          userScrollEnabled = { vm.basePack != null },
        ) { padding, pagerState ->
          ChooseBasePack(
            vm,
            padding.newPadding { if (vm.basePack != null) bottom += fabsBottomSpacing + fabHeight }
          ) {
            coroutineScope.launch { pagerState.animateScrollToPage(1) }
          }
        },
        Page(
          getString(R.string.merger_replaceIcons_title),
          actions = { IconListActions(vm) { expandSearchBar.value = true } },
          fab = {
            FloatingActionButton(onClick = { iconOptionDialogState.value = true }) {
              Icon(Icons.Outlined.Settings, getString(R.string.common_options))
            }
          },
          animatedFab = nextStep,
        ) { padding, _ ->
          IconList(
            vm,
            padding.newPadding { bottom += fabsBottomSpacing + fabHeight * 2 + fabSpacing },
            iconOptionDialogState,
          )
        },
        Page(getString(R.string.merger_newPack_title), animatedFab = { done }) { padding, _ ->
          PackInfoForm(vm, padding.newPadding { bottom += fabsBottomSpacing + fabHeight }, validateForm.value)
        },
      )
    }

    val pagerState = rememberPagerState(pageCount = { pages.size })
    val scrollBehavior = TopAppBarDefaults.enterAlwaysScrollBehavior()

    LaunchedEffect(pagerState.currentPage) { expandedScrollConnection.expanded = true }

    PredictiveBackHandler(enabled = pagerState.settledPage > 0) { progress ->
      val oriPage = pagerState.currentPage
      val nextPage = oriPage - 1
      try {
        progress.collect { event ->
          if (event.progress < 0.5f) pagerState.scrollToPage(oriPage, -event.progress)
          else pagerState.scrollToPage(nextPage, 1f - event.progress)
        }
        pagerState.animateScrollToPage(nextPage)
      } catch (_: Exception) {
        pagerState.animateScrollToPage(oriPage)
      }
    }

    Scaffold(
      modifier =
        Modifier.fillMaxSize()
          .then(
            if (!expandSearchBar.value) Modifier.nestedScroll(scrollBehavior.nestedScrollConnection)
            else Modifier
          )
          .nestedScroll(expandedScrollConnection)
          .clearFocusOnScroll(),
      topBar = {
        WithSearch(expandSearchBar, vm.searchText) {
          TopAppBar(
            navigationIcon = {
              IconButtonWithTooltip(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.navigate_back)) { finish() }
            },
            title = {
              AnimatedContent(
                targetState = pagerState.currentPage,
                contentAlignment = Alignment.CenterStart,
              ) {
                Text(pages[it].title)
              }
            },
            actions = {
              val targetPage = pages[pagerState.targetPage]
              val currentPage = pages[pagerState.currentPage]

              val actions = targetPage.actions
              AnimatedVisibility(
                actions != null,
                enter =
                  fadeIn() +
                    scaleIn(initialScale = 0.3f) +
                    slideInHorizontally(MaterialTheme.motionScheme.fastEffectsSpec()) { it / 2 },
                exit =
                  fadeOut() +
                    scaleOut(targetScale = 0.3f) +
                    slideOutHorizontally(MaterialTheme.motionScheme.fastEffectsSpec()) { it / 2 },
              ) {
                val actions = actions ?: currentPage.actions
                if (actions != null)
                  AnimatedContent(actions, contentAlignment = Alignment.Center) {
                    Row(content = it)
                  }
              }
            },
            modifier = Modifier.fillMaxWidth(),
            scrollBehavior = scrollBehavior,
          )
        }
      },
      floatingActionButton = {
        Column(
          horizontalAlignment = Alignment.End,
          verticalArrangement = Arrangement.spacedBy(fabSpacing),
        ) {
          val targetPage = pages[pagerState.targetPage]
          val currentPage = pages[pagerState.currentPage]

          val fab = targetPage.fab
          AnimatedVisibility(
            fab != null,
            enter = scaleIn(MaterialTheme.motionScheme.fastSpatialSpec()),
            exit = scaleOut(MaterialTheme.motionScheme.fastSpatialSpec()),
          ) {
            val fab = fab ?: currentPage.fab
            if (fab != null) AnimatedContent(fab, contentAlignment = Alignment.Center) { it() }
          }

          val fabDesc = targetPage.animatedFab(pagerState)
          AnimatedVisibility(
            fabDesc != null,
            enter = scaleIn(MaterialTheme.motionScheme.fastSpatialSpec()),
            exit = scaleOut(MaterialTheme.motionScheme.fastSpatialSpec()),
          ) {
            val fabDesc = fabDesc ?: currentPage.animatedFab(pagerState)
            if (fabDesc != null) AnimatedFab(fabDesc, expandedScrollConnection.expanded)
          }
        }
      },
    ) { contentPadding ->
      val consumablePadding = contentPadding.consumable()
      val pagePadding = consumablePadding.consumeBottom()

      HorizontalPager(
        pagerState,
        contentPadding = consumablePadding.consume(),
        beyondViewportPageCount = 2,
        userScrollEnabled = pages[pagerState.currentPage].userScrollEnabled(),
      ) {
        pages[it].screen(pagePadding, pagerState)
      }
    }

    val createIconPackLauncher =
      rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) {
        it ?: return@rememberLauncherForActivityResult
        vm.createIconPack(it)
      }

    WarnDialog(
      warningDialogState,
      title = { Text(getString(R.string.common_warning)) },
      onOk = { if (vm.basePack != null && vm.isExportFormValid) createIconPackLauncher.launch(null) },
    ) {
      Text(getString(R.string.merger_warn_generated))
    }

    if (vm.loading > 0) LoadingDialog()
  }

}
