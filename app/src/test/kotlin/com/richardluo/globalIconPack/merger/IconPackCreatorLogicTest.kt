package com.richardluo.globalIconPack.merger

import android.util.TypedValue
import com.richardluo.globalIconPack.utils.escapeXmlAttribute
import com.richardluo.globalIconPack.utils.escapeXmlText
import com.richardluo.globalIconPack.utils.finalIconMappings
import com.richardluo.globalIconPack.utils.formatComplexDimension
import com.richardluo.globalIconPack.utils.isValidIconPackPackageName
import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.xml.sax.InputSource

class IconPackCreatorLogicTest {
  @Test
  fun fullExportMergesNewAppsActivitiesAndShortcutsAndAppliesRemovals() {
    val base = linkedMapOf(
      "com.example.keep/" to "kept",
      "com.example.replace/" to "old",
      "com.example.remove/" to "removed",
    )
    val overrides = linkedMapOf(
      "com.example.replace/" to "replacement",
      "com.example.remove/" to null,
      "com.example.added/" to "app",
      "com.example.added/.Main" to "activity",
      "com.example.added@/deep/link" to "shortcut",
      "com.example.absent/" to null,
    )

    val mappings = finalIconMappings(base, overrides, installedAppsOnly = false)

    assertEquals(listOf("kept", "replacement", "app", "activity", "shortcut"), mappings.values.toList())
    assertEquals(overrides.filterValues { it != null }.keys, mappings.keys - "com.example.keep/")
    assertFalse(mappings.containsKey("com.example.remove/"))
    assertFalse(mappings.containsKey("com.example.absent/"))
  }

  @Test
  fun installedOnlyUsesTheSelectedMappingsWithTheirRemovals() {
    val base = mapOf("uninstalled/" to "ignored")
    val installed = mapOf("installed/" to "included", "removed/" to null)

    assertEquals(
      mapOf("installed/" to "included"),
      finalIconMappings(base, installed, installedAppsOnly = true),
    )
  }

  @Test
  fun xmlEscapesAttributesAndTextAndPreservesQuotesAndUnicode() {
    val input = "com.example@/A & \"quoted\" <tag> 'apostrophe'\t\n\r 🚀"
    val attribute = escapeXmlAttribute(input)
    val text = escapeXmlText(input)
    assertTrue(attribute.contains("&amp; &quot;quoted&quot; &lt;tag&gt; &apos;apostrophe&apos;"))
    val document = DocumentBuilderFactory.newInstance().newDocumentBuilder()
      .parse(InputSource(StringReader("<item component=\"$attribute\">$text</item>")))

    assertEquals(input, document.documentElement.getAttribute("component"))
    assertEquals(input, document.documentElement.textContent)
    assertEquals("A\ufffdB\ufffdC", escapeXmlText("A\u0000B\ud800C"))
  }

  @Test
  fun validatesAndroidApplicationIds() {
    for (name in listOf("com.example", "com.example.Icon_Pack2", "a.b.c")) {
      assertTrue(name, isValidIconPackPackageName(name))
    }
    for (name in listOf("", "single", " com.example", "com..example", ".com.example", "com.example.",
      "com.2example", "com._example", "com.bad-name", "com.пакет", "com.pack&\"<", "com.example\n")) {
      assertFalse(name, isValidIconPackPackageName(name))
    }
  }

  @Test
  fun formatsEveryTypedValueDimensionUnitAndRadixWithoutDensityConversion() {
    val units = mapOf(
      TypedValue.COMPLEX_UNIT_PX to "px",
      TypedValue.COMPLEX_UNIT_DIP to "dp",
      TypedValue.COMPLEX_UNIT_SP to "sp",
      TypedValue.COMPLEX_UNIT_PT to "pt",
      TypedValue.COMPLEX_UNIT_IN to "in",
      TypedValue.COMPLEX_UNIT_MM to "mm",
    )
    for ((unit, suffix) in units) {
      assertEquals("12$suffix", formatComplexDimension(complex(12, TypedValue.COMPLEX_RADIX_23p0, unit)))
      assertEquals("-2.5$suffix", formatComplexDimension(complex(-320, TypedValue.COMPLEX_RADIX_16p7, unit)))
    }
    assertEquals("1.25dp", formatComplexDimension(complex(40960, TypedValue.COMPLEX_RADIX_8p15, TypedValue.COMPLEX_UNIT_DIP)))
    assertEquals("0.125sp", formatComplexDimension(complex(1048576, TypedValue.COMPLEX_RADIX_0p23, TypedValue.COMPLEX_UNIT_SP)))
    assertThrows(IllegalArgumentException::class.java) { formatComplexDimension(complex(1, 0, 15)) }
  }

  private fun complex(mantissa: Int, radix: Int, unit: Int): Int =
    (mantissa shl TypedValue.COMPLEX_MANTISSA_SHIFT) or (radix shl TypedValue.COMPLEX_RADIX_SHIFT) or unit
}
