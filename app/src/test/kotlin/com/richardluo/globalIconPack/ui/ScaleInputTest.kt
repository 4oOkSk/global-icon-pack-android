package com.richardluo.globalIconPack.ui

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ScaleInputTest {
  private val range = 0.1f..1.5f

  @Test
  fun formatsWithAPeriodEvenInCommaDecimalLocales() {
    val previousLocale = Locale.getDefault()
    try {
      Locale.setDefault(Locale.GERMANY)
      assertEquals("1.25", formatScale(1.25f))
    } finally {
      Locale.setDefault(previousLocale)
    }
  }

  @Test
  fun acceptsCommaAndPeriodDecimalsIncludingRangeEndpoints() {
    assertEquals(1.25f, parseScale("1,25", range)!!, 0f)
    assertEquals(1.25f, parseScale("1.25", range)!!, 0f)
    assertEquals(0.1f, parseScale("0,10", range)!!, 0f)
    assertEquals(1.5f, parseScale("1.50", range)!!, 0f)
  }

  @Test
  fun rejectsNonFiniteValuesMalformedTextAndValuesOutsideTheRange() {
    listOf("", "a", "1,,2", "1,2.5", "NaN", "Infinity", "1e100", "0.09", "1,51", "-1")
      .forEach { assertNull(it, parseScale(it, range)) }
  }
}
