package com.richardluo.globalIconPack.utils

@PublishedApi
internal inline fun <T, H> Iterable<T>.installAllOrRollback(
  unregister: (H) -> Unit,
  install: (T) -> H,
): List<H> {
  val installed = mutableListOf<H>()
  try {
    for (target in this) installed.add(install(target))
  } catch (error: Throwable) {
    installed.rollbackHooks(error, unregister)
    throw error
  }
  return installed
}

@PublishedApi
internal inline fun <H> List<H>.rollbackHooks(error: Throwable, unregister: (H) -> Unit) {
  for (index in indices.reversed()) {
    try {
      unregister(this[index])
    } catch (rollbackError: Throwable) {
      if (rollbackError !== error) error.addSuppressed(rollbackError)
    }
  }
}
