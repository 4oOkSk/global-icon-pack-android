package com.richardluo.globalIconPack.ui

import com.richardluo.globalIconPack.ui.repo.clearIfCurrent
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class XposedServiceRepoTest {
  @Test
  fun deathOfOldServiceKeepsTheNewBinding() {
    val oldService = Any()
    val newService = Any()
    val service = MutableStateFlow<Any?>(oldService)

    service.value = newService

    assertFalse(service.clearIfCurrent(oldService))
    assertSame(newService, service.value)
  }

  @Test
  fun deathOfCurrentServiceClearsItsBinding() {
    val currentService = Any()
    val service = MutableStateFlow<Any?>(currentService)

    assertTrue(service.clearIfCurrent(currentService))
    assertNull(service.value)
  }
}
