package com.richardluo.globalIconPack.xposed

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Test

class CalendarStateTest {
  private val calendarState = CalendarState()

  class State(val values: List<String>) {
    fun withAdditionalValues(values: Array<String>) = State(this.values + values)
  }

  class ChangedReturnType {
    fun withAdditionalValues(values: Array<String>): String = values.joinToString()
  }

  class ThrowingState {
    fun withAdditionalValues(values: Array<String>): ThrowingState = error(values.joinToString())
  }

  @Test fun legacyStringIncludesDay() {
    assertEquals("base 9", calendarState.withDay("base", 9))
  }

  @Test fun persistedStateKeepsItsTypeAndExistingValues() {
    val result = calendarState.withDay(State(listOf("base")), 9) as State
    assertEquals(listOf("base", "9"), result.values)
  }

  @Test fun reusesTheResolvedMethodForEachStateClass() {
    val method = calendarState.methodFor(State::class.java).get()
    calendarState.withDay(State(emptyList()), 9)
    assertSame(method, calendarState.methodFor(State::class.java).get())
  }

  @Test fun unknownStateIsPreserved() {
    val unsupported = mutableListOf<Class<*>>()
    val calendarState = CalendarState { unsupported.add(it) }
    val state = Any()
    assertSame(state, calendarState.withDay(state, 9))
    assertSame(state, calendarState.withDay(state, 10))
    assertFalse(calendarState.methodFor(state.javaClass).isPresent)
    assertEquals(listOf(state.javaClass), unsupported)
  }

  @Test fun incompatibleReturnTypeIsPreserved() {
    val state = ChangedReturnType()
    assertSame(state, calendarState.withDay(state, 9))
    assertFalse(calendarState.methodFor(state.javaClass).isPresent)
  }

  @Test fun throwingImplementationIsPreserved() {
    val state = ThrowingState()
    assertSame(state, calendarState.withDay(state, 9))
    assertSame(state, calendarState.withDay(state, 10))
  }
}
