package com.richardluo.globalIconPack.ui.model

import com.richardluo.globalIconPack.iconPack.model.IconEntry

interface VariantIcon

data class VariantPackIcon(val pack: IconPack, val entry: IconEntry) : VariantIcon

data object OriginalIcon : VariantIcon
