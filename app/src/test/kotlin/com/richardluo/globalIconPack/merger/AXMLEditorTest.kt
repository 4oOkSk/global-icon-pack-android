package com.richardluo.globalIconPack.merger

import com.richardluo.globalIconPack.utils.AXMLEditor
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AXMLEditorTest {
  @Test
  fun replacesReferencePastEightKiBWhenAvailableIsZero() {
    val xml = document(padding = 9000)
    assertTrue(xml.attributeValueOffset > 8192)
    val input = object : ByteArrayInputStream(xml.bytes) {
      override fun available() = 0

      override fun read(bytes: ByteArray, offset: Int, length: Int) =
        super.read(bytes, offset, length.coerceAtMost(257))
    }

    assertTrue(AXMLEditor.isAXML(input))
    val editor = AXMLEditor(input)
    assertTrue(editor.replaceResourceId { id -> if (id == SOURCE_ID) TARGET_ID else null })

    val expected = xml.bytes.copyOf()
    expected.words().putInt(xml.attributeValueOffset, TARGET_ID)
    assertArrayEquals(expected, editor.toStream().readBytes())
  }

  @Test
  fun unsupportedDynamicAttributeBecomesNullReference() {
    val xml = document()
    xml.bytes[xml.attributeValueOffset - 1] = 8
    val editor = AXMLEditor(xml.bytes.inputStream())

    assertTrue(editor.replaceResourceId { 0 })

    val edited = editor.toStream().readBytes()
    assertEquals(1, edited[xml.attributeValueOffset - 1].toInt())
    assertEquals(0, edited.words().getInt(xml.attributeValueOffset))
  }

  @Test(timeout = 1000)
  fun rejectsTruncatedDocumentWithoutEditingEarlierReferences() {
    val xml = document()
    val truncated = xml.bytes.copyOf(xml.bytes.size - 1)
    assertMalformed(truncated)

    // A matching document length still leaves a truncated final chunk.
    truncated.words().putInt(4, truncated.size)
    assertMalformed(truncated)
    assertMalformed(xml.bytes.copyOf(7))
  }

  @Test(timeout = 1000)
  fun rejectsInvalidChunkSizes() {
    for (size in listOf(0, 7, Int.MAX_VALUE, -1)) {
      val xml = document()
      xml.bytes.words().putInt(xml.startElementOffset + 4, size)
      assertMalformed(xml.bytes)
    }
  }

  @Test(timeout = 1000)
  fun rejectsAttributeOffsetsSizesAndCountsOutsideChunk() {
    val corruptFields = mapOf(24 to 0, 26 to 19, 28 to 0xffff)
    for ((fieldOffset, value) in corruptFields) {
      val xml = document()
      xml.bytes.words().putShort(xml.startElementOffset + fieldOffset, value.toShort())
      assertMalformed(xml.bytes)
    }
  }

  @Test
  fun probeResetsAndLeavesOwnershipWithCaller() {
    val png = TrackedInput(byteArrayOf(0x89.toByte(), 0x50))
    assertFalse(AXMLEditor.isAXML(png))
    assertEquals(0x89, png.read())
    assertFalse(png.closed)

    val broken = TrackedInput(document().bytes, failProbe = true)
    assertThrows(IOException::class.java) { AXMLEditor.isAXML(broken) }
    assertEquals(0x03, broken.read())
    assertFalse(broken.closed)

    val binary = TrackedInput(document().bytes)
    AXMLEditor(binary)
    assertTrue(binary.closed)
  }

  @Test
  fun rejectsOversizedInputAndClosesIt() {
    var remaining = 16 * 1024 * 1024 + 1
    var closed = false
    val input = object : InputStream() {
      override fun read() = if (remaining-- > 0) 0 else -1

      override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
        if (remaining == 0) return -1
        val count = remaining.coerceAtMost(length)
        bytes.fill(0, offset, offset + count)
        remaining -= count
        return count
      }

      override fun close() {
        closed = true
      }
    }

    assertThrows(IOException::class.java) { AXMLEditor(input) }
    assertTrue(closed)
  }

  private fun assertMalformed(bytes: ByteArray) {
    val editor = AXMLEditor(bytes.inputStream())
    assertFalse(editor.replaceResourceId { throw AssertionError("Malformed XML invoked replacement") })
    assertArrayEquals(bytes, editor.toStream().readBytes())
  }

  private class TrackedInput(bytes: ByteArray, private var failProbe: Boolean = false) :
    ByteArrayInputStream(bytes) {
    var closed = false
      private set

    override fun read(): Int {
      if (failProbe && pos == 1) {
        failProbe = false
        throw IOException("Unable to probe stream")
      }
      return super.read()
    }

    override fun close() {
      closed = true
      super.close()
    }
  }

  private data class Document(val bytes: ByteArray, val startElementOffset: Int) {
    val attributeValueOffset = startElementOffset + 52
  }

  private fun document(padding: Int = 0): Document {
    val strings = listOf("vector", "drawable", "x".repeat(padding)).map { value ->
      // Each payload is ASCII, so its UTF-16 length equals its UTF-8 length.
      val length = if (value.length < 128) byteArrayOf(value.length.toByte())
        else byteArrayOf((0x80 or (value.length shr 8)).toByte(), value.length.toByte())
      length + length + value.toByteArray(Charsets.UTF_8) + byteArrayOf(0)
    }
    val stringsStart = 28 + 4 * strings.size
    val poolSize = (stringsStart + strings.sumOf { it.size } + 3) and -4
    val startElement = 8 + poolSize
    val bytes = ByteArray(startElement + 56 + 24)
    bytes.words().apply {
      putShort(0x0003).putShort(8).putInt(bytes.size)
      putShort(0x0001).putShort(28).putInt(poolSize)
      putInt(strings.size).putInt(0).putInt(0x100).putInt(stringsStart).putInt(0)
      var stringOffset = 0
      for (string in strings) {
        putInt(stringOffset)
        stringOffset += string.size
      }
      strings.forEach { put(it) }

      position(startElement)
      putShort(0x0102).putShort(16).putInt(56).putInt(1).putInt(-1)
      putInt(-1).putInt(0).putShort(20).putShort(20).putShort(1)
      putShort(0).putShort(0).putShort(0)
      putInt(-1).putInt(1).putInt(-1).putShort(8).put(0).put(1).putInt(SOURCE_ID)
      putShort(0x0103).putShort(16).putInt(24).putInt(1).putInt(-1).putInt(-1).putInt(0)
    }
    return Document(bytes, startElement)
  }

  private fun ByteArray.words() = ByteBuffer.wrap(this).order(ByteOrder.LITTLE_ENDIAN)

  private companion object {
    const val SOURCE_ID = 0x7f010123
    const val TARGET_ID = 0x7f010040
  }
}
