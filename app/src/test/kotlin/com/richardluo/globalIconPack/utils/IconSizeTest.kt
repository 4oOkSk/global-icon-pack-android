package com.richardluo.globalIconPack.utils

import org.junit.Assert.assertEquals
import org.junit.Test

class IconSizeTest {
  @Test fun invalidScaleUsesIdentityAndFinitePositiveScaleIsClamped() {
    for (value in listOf(0f, -1f, Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)) {
      assertEquals(1f, safeIconScale(value), 0f)
    }
    assertEquals(0.05f, safeIconScale(Float.MIN_VALUE), 0f)
    assertEquals(0.75f, safeIconScale(0.75f), 0f)
    assertEquals(4f, safeIconScale(Float.MAX_VALUE), 0f)
  }

  @Test fun extremeBitmapDimensionsAreBounded() {
    assertEquals(1, safeIconBitmapSize(0))
    assertEquals(256, safeIconBitmapSize(256))
    assertEquals(1_024, safeIconBitmapSize(Int.MAX_VALUE))
  }
}
