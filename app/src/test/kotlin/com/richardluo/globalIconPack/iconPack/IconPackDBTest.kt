package com.richardluo.globalIconPack.iconPack

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class IconPackDBTest {
  @Test fun onlyPackageNamesCanBecomeQuotedTableIdentifiers() {
    assertTrue(isValidIconPackName("android"))
    assertEquals("\"pack/com.Example_icon.pack2\"", iconPackTableName("com.Example_icon.pack2"))
    for (name in listOf("", " com.example", "com..example", "com/example", "com.example@", "com'example", "com\"example", "com.%")) {
      assertFalse(isValidIconPackName(name))
      assertThrows(IllegalArgumentException::class.java) { iconPackTableName(name) }
    }
  }

  @Test fun batchesRespectBothParameterAndCompoundSelectLimits() {
    assertEquals(500, iconQueryBatchSize(1))
    assertEquals(450, iconQueryBatchSize(2))
    assertEquals(300, iconQueryBatchSize(3))
    assertEquals(128, iconQueryBatchSize(7))
    assertEquals(1, iconQueryBatchSize(900))
    assertThrows(IllegalArgumentException::class.java) { iconQueryBatchSize(0) }
    assertThrows(IllegalArgumentException::class.java) { iconQueryBatchSize(901) }
  }
}
