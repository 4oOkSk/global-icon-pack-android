package com.richardluo.globalIconPack.utils

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

private const val XML_HEADER = 0x00080003
private const val CHUNK_HEADER_SIZE = 8
private const val XML_NODE_HEADER_SIZE = 16
private const val XML_START_ELEMENT = 0x0102
private const val XML_CDATA = 0x0104
private const val XML_RESOURCE_MAP = 0x0180
private const val ATTRIBUTE_SIZE = 20
private const val MAX_XML_SIZE = 16 * 1024 * 1024

class AXMLEditor(input: InputStream) {
  private val data = input.use { readBounded(it) }
  private val words = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)

  companion object {
    fun isAXML(input: InputStream): Boolean {
      require(input.markSupported()) { "Detecting binary XML requires a markable stream" }
      input.mark(Int.SIZE_BYTES)
      return try {
        for (i in 0 until Int.SIZE_BYTES) {
          if (input.read() != (XML_HEADER ushr (8 * i) and 0xff)) return false
        }
        true
      } finally {
        input.reset()
      }
    }

    private fun readBounded(input: InputStream): ByteArray {
      val output = ByteArrayOutputStream()
      val buffer = ByteArray(8192)
      while (true) {
        val count = input.read(buffer)
        if (count < 0) return output.toByteArray()
        if (count == 0) {
          val byte = input.read()
          if (byte < 0) return output.toByteArray()
          buffer[0] = byte.toByte()
        }
        val bytesRead = count.coerceAtLeast(1)
        if (bytesRead > MAX_XML_SIZE - output.size()) {
          throw IOException("Binary XML exceeds the $MAX_XML_SIZE byte limit")
        }
        output.write(buffer, 0, bytesRead)
      }
    }
  }

  /** Returns false for malformed input, without editing it or calling [replace]. */
  fun replaceResourceId(replace: (Int) -> Int?): Boolean {
    if (!walkReferences()) return false
    return walkReferences(replace)
  }

  private fun walkReferences(replace: ((Int) -> Int?)? = null): Boolean {
    if (data.size < CHUNK_HEADER_SIZE || words.getInt(0) != XML_HEADER) return false
    val documentSize = words.getInt(4)
    if (documentSize != data.size) return false

    var offset = CHUNK_HEADER_SIZE
    while (offset < documentSize) {
      val remaining = documentSize - offset
      if (remaining < CHUNK_HEADER_SIZE) return false
      val type = unsignedShort(offset)
      val headerSize = unsignedShort(offset + 2)
      val size = words.getInt(offset + 4)
      if (headerSize < CHUNK_HEADER_SIZE || size < headerSize || size > remaining) return false

      val extension = offset + headerSize
      val payloadSize = size - headerSize
      when (type) {
        XML_START_ELEMENT -> {
          if (headerSize < XML_NODE_HEADER_SIZE || payloadSize < ATTRIBUTE_SIZE) return false
          val attrStart = unsignedShort(extension + 8)
          val attrSize = unsignedShort(extension + 10)
          val attrCount = unsignedShort(extension + 12)
          if (attrStart !in ATTRIBUTE_SIZE..payloadSize || attrSize < ATTRIBUTE_SIZE ||
            attrCount > (payloadSize - attrStart) / attrSize
          ) return false

          for (index in 0 until attrCount) {
            val value = extension + attrStart + index * attrSize + 12
            if (!visitValue(value, attrSize - 12, replace)) return false
          }
        }
        XML_CDATA -> {
          if (headerSize < XML_NODE_HEADER_SIZE || payloadSize < 12) return false
          if (!visitValue(extension + 4, payloadSize - 4, replace)) return false
        }
        XML_RESOURCE_MAP -> {
          if (payloadSize % Int.SIZE_BYTES != 0) return false
          if (replace != null) {
            for (idOffset in extension until offset + size step Int.SIZE_BYTES) {
              replace(words.getInt(idOffset))?.let { words.putInt(idOffset, it) }
            }
          }
        }
      }
      offset += size
    }
    return true
  }

  private fun visitValue(offset: Int, available: Int, replace: ((Int) -> Int?)?): Boolean {
    if (unsignedShort(offset) !in 8..available) return false
    val type = data[offset + 3].toInt()
    // Reference, attribute, dynamic reference and dynamic attribute.
    if (replace != null && type in REFERENCE_TYPES) {
      replace(words.getInt(offset + 4))?.let { id ->
        words.putInt(offset + 4, id)
        data[offset + 3] = when {
          id == 0 || type == 7 -> 1
          type == 8 -> 2
          else -> type.toByte()
        }
      }
    }
    return true
  }

  fun toStream() = data.inputStream()

  private fun unsignedShort(offset: Int) = words.getShort(offset).toInt() and 0xffff
}

private val REFERENCE_TYPES = setOf(1, 2, 7, 8)
