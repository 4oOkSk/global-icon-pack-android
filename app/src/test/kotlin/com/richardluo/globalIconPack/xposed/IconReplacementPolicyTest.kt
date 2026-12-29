package com.richardluo.globalIconPack.xposed

import com.richardluo.globalIconPack.iconPack.source.LookupResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IconReplacementPolicyTest {
  @Test fun applicationTargetsAreUniqueByIdentityEvenWhenFiftyComponentsShareOne() {
    data class Item(val name: String?, val owner: Item? = null)
    val app = Item("pkg")
    val copy = app.copy()
    val components = List(50) { Item("component$it", app) }
    val items = (listOf(app) + components + listOf(app, Item(null), copy)).asSequence()
      .collectIconTargets({ it.name != null }) { it.owner ?: it }
    assertEquals(52, items.size)
    assertEquals(1, items.count { it === app })
    assertEquals(1, items.count { it === copy })
    assertEquals(components, items.subList(1, 51))
  }

  private val original = 0x7f080025
  private val marked = 0x6f000003

  @Test fun deferredLookupKeepsTheOriginalResourceId() {
    assertEquals(original, markedIconId(original, LookupResult.Deferred))
    assertEquals(0x6e080025, markedIconId(original, LookupResult.NotFound))
    assertEquals(marked, markedIconId(original, LookupResult.found(3)))
  }

  @Test fun explicitCrossPackageAndDifferentLocalResourceIdsArePreserved() {
    assertTrue(hasExplicitResolveIcon(true, original, original, original, marked))
    assertTrue(hasExplicitResolveIcon(false, 0x7f080026, 0, original, marked))
    assertTrue(hasExplicitResolveIcon(false, 0, 0x7f080026, original, marked))
  }

  @Test fun implicitComponentResourceMayFollowItsReplacement() {
    assertFalse(hasExplicitResolveIcon(false, original, original, original, marked))
    assertFalse(hasExplicitResolveIcon(false, marked, marked, original, marked))
    assertFalse(hasExplicitResolveIcon(false, 0, 0, original, marked))
  }
}
