package com.richardluo.globalIconPack.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.richardluo.globalIconPack.ui.components.animatedShape
import com.richardluo.globalIconPack.ui.components.listBottomItemShape
import com.richardluo.globalIconPack.ui.components.listItemPadding
import com.richardluo.globalIconPack.ui.components.listMiddleItemShape
import com.richardluo.globalIconPack.ui.components.listSingleItemShape
import com.richardluo.globalIconPack.ui.components.listTopItemShape

@Composable
internal fun Modifier.topPreference(interactionSource: InteractionSource) =
  padding(listItemPadding)
    .animatedShape(listTopItemShape, interactionSource)
    .background(MaterialTheme.colorScheme.surfaceContainerLow)

@Composable
internal fun Modifier.middlePreference(interactionSource: InteractionSource) =
  padding(listItemPadding)
    .animatedShape(listMiddleItemShape, interactionSource)
    .background(MaterialTheme.colorScheme.surfaceContainerLow)

@Composable
internal fun Modifier.bottomPreference(interactionSource: InteractionSource) =
  padding(listItemPadding)
    .animatedShape(listBottomItemShape, interactionSource)
    .background(MaterialTheme.colorScheme.surfaceContainerLow)

@Composable
internal fun Modifier.singlePreference(interactionSource: InteractionSource) =
  padding(listItemPadding)
    .animatedShape(listSingleItemShape, interactionSource)
    .background(MaterialTheme.colorScheme.surfaceContainerLow)

internal fun LazyListScope.spacer() {
  item { Spacer(Modifier.height(8.dp)) }
}
