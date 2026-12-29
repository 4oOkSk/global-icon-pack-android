package com.richardluo.globalIconPack.utils

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.res.Resources
import android.graphics.drawable.Drawable
import android.graphics.drawable.Drawable.ConstantState
import android.os.Looper
import androidx.annotation.CheckResult
import kotlin.properties.ReadOnlyProperty
import kotlin.reflect.KProperty
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.combineTransform
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flowOn
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory

@CheckResult
fun Int.withHighByte(flag: Int): Int {
  return this and 0x00ffffff or flag
}

fun Int.highByte(): Int {
  return this and 0xff000000.toInt()
}

fun Int.isHighByte(flag: Int): Boolean {
  return highByte() == flag
}

// Fix when classname is empty
fun unflattenFromString(str: String): ComponentName? {
  val sep = str.indexOf('/')
  if (sep < 0) {
    return null
  }
  val pkg = str.take(sep)
  return ComponentName(pkg, componentClass(pkg, str.substring(sep + 1)))
}

internal fun componentClass(pkg: String, name: String) =
  if (!pkg.endsWith('@') && name.startsWith('.')) pkg + name else name

internal fun isCriticalThread() = Looper.myLooper() == Looper.getMainLooper() || isInBinderCall()

inline fun <reified T> Any?.asType() = this as? T

inline fun <T> Result<T>.getOrNull(block: (Throwable) -> Unit) = getOrElse {
  block(it)
  null
}

inline fun <K, V> MutableMap<K, V?>.getOrPutNullable(key: K, defaultValue: () -> V?) =
  if (containsKey(key)) get(key) else defaultValue().also { put(key, it) }

/** Whether the current thread is handling a binder call from another process. */
fun isInBinderCall() = android.os.Binder.getCallingPid() != android.os.Process.myPid()

operator fun XmlPullParser.get(key: String): String? = this.getAttributeValue(null, key)

@OptIn(FlowPreview::class)
fun Flow<CharSequence>.debounceInput(delay: Long = 300L) = debounce {
  if (it.isEmpty()) 0L else delay
}

fun flowTrigger() =
  MutableSharedFlow<Unit>(1, onBufferOverflow = BufferOverflow.DROP_OLDEST).apply { tryEmit(Unit) }

fun MutableSharedFlow<Unit>.tryEmit() = tryEmit(Unit)

internal inline fun runSafe(onError: (Throwable) -> Unit = Logger::logE, block: () -> Unit) {
  try {
    block()
  } catch (error: Throwable) {
    onError(error)
  }
}

inline fun <T, reified R> Array<T>.map(transform: (T) -> R): Array<R> {
  return Array(size) { i -> transform(this[i]) }
}

inline fun <T> Flow<List<T>?>.filter(
  searchText: Flow<CharSequence>,
  crossinline predicate: (T, CharSequence) -> Boolean,
) =
  combineTransform(searchText.debounceInput()) { items, text ->
      emit(null)
      items ?: return@combineTransform
      emit(if (text.isEmpty()) items else items.filter { predicate(it, text) })
    }
    .conflate()
    .flowOn(Dispatchers.Default)

fun Array<ConstantState?>.newDrawables() = map { it?.newDrawable() }

fun Array<ConstantState?>.getChangingConfigurations() =
  fold(0) { last, dr -> last or (dr?.changingConfigurations ?: 0) }

fun createCSS(vararg drawables: Drawable?): Array<ConstantState?>? = drawables.map {
  if (it == null) null else it.constantState ?: return@createCSS null
}

@SuppressLint("DiscouragedApi")
internal inline fun <T> Resources.useXml(name: String, pack: String, read: (XmlPullParser) -> T): T {
  val id = getIdentifier(name, "xml", pack)
  if (id != 0) return getXml(id).use { read(it) }
  return assets.open("$name.xml").use { stream ->
    val parser = XmlPullParserFactory.newInstance().newPullParser()
    parser.setInput(stream, "UTF-8")
    read(parser)
  }
}

class RetryLazy<T : Any>(private val initializer: () -> T?) : ReadOnlyProperty<Any?, T?> {
  @Volatile private var value: T? = null

  override fun getValue(thisRef: Any?, property: KProperty<*>): T? {
    value?.let {
      return it
    }
    return synchronized(this) {
      value ?: initializer()?.also { value = it }
    }
  }
}

fun <T : Any> retryLazy(initializer: () -> T?) = RetryLazy(initializer)

class ResettableLazy<T>(private val block: () -> T) : ReadOnlyProperty<Any?, T> {

  // A reset swaps the entire generation. An in-flight initializer can only populate the old one.
  @Volatile private var current = lazy(block)

  fun get(): T = current.value

  fun reset() {
    current = lazy(block)
  }

  override fun getValue(thisRef: Any?, property: KProperty<*>): T = get()
}

fun <T> resettableLazy(block: () -> T) = ResettableLazy(block)
