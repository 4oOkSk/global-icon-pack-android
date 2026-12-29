package com.richardluo.globalIconPack.utils

import io.github.libxposed.api.XposedInterface.Chain
import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class HookBuilderTest {
  private val original = listOf<Any?>(1, null)
  private val calls = mutableListOf<String>()
  private val chain = Proxy.newProxyInstance(Chain::class.java.classLoader, arrayOf(Chain::class.java)) {
    _, method, args ->
    calls += method.name
    when (method.name) {
      "getArgs" -> original
      "proceed" -> if (args == null) "native" else (args.single() as Array<*>).toList()
      else -> error(method.name)
    }
  } as Chain

  @Test fun unmodifiedCallsUseZeroArgumentProceed() {
    val hook = HookBuilder().apply { before { assertSame(original, args) } }
    assertEquals("native", hook.intercept(chain))
    assertEquals(listOf("getArgs", "proceed"), calls)
  }

  @Test fun argumentsAreCopiedOnlyOnceAndVisibleToAfter() {
    val hook = HookBuilder().apply {
      before { setArg(0, null); setArg(1, 2) }
      after { assertEquals(listOf(null, 2), args) }
    }
    assertEquals(listOf(null, 2), hook.intercept(chain))
    assertEquals(listOf(1, null), original)
    assertEquals(listOf("getArgs", "proceed"), calls)
  }

  @Test fun explicitNullSuppressesProceedAndNeedsNoArguments() {
    val hook = HookBuilder().apply { before { result = null } }
    assertNull(hook.intercept(chain))
    assertEquals(emptyList<String>(), calls)
  }

  @Test fun afterCanReplaceANativeResultAndExplicitProceedUsesTheChangedArguments() {
    val hook = HookBuilder().apply {
      before {
        setArg(0, 3)
        result = proceedWithArgs<Any?>()
      }
      after {
        assertEquals(listOf(3, null), result)
        result = "overridden"
      }
    }
    assertEquals("overridden", hook.intercept(chain))
    assertEquals(listOf("getArgs", "proceed"), calls)
  }
}
