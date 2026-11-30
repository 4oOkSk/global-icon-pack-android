package com.richardluo.globalIconPack.xposed

import com.richardluo.globalIconPack.iconPack.source.LookupResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IconReplacementPolicyTest {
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
