package com.richardluo.globalIconPack.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test

class HookRegistrationTest {
  @Test fun partialInstallationRollsBackInReverseOrderEvenIfUnhookFails() {
    val installFailure = IllegalStateException("install failed")
    val unhookFailure = IllegalArgumentException("unhook failed")
    val unhooked = mutableListOf<Int>()

    val actual = assertThrows(IllegalStateException::class.java) {
      listOf(1, 2, 3).installAllOrRollback(
        unregister = { handle: Int ->
          unhooked.add(handle)
          if (handle == 2) throw unhookFailure
        },
        install = { target -> if (target == 3) throw installFailure else target },
      )
    }

    assertSame(installFailure, actual)
    assertEquals(listOf(unhookFailure), actual.suppressed.toList())
    assertEquals(listOf(2, 1), unhooked)
  }

  @Test fun successReturnsHandlesForTheParentScopeToOwn() {
    val handles = listOf(1, 2).installAllOrRollback(
      unregister = { error("Successful installation keeps its handles") },
      install = { "handle $it" },
    )
    assertEquals(listOf("handle 1", "handle 2"), handles)
  }
}
