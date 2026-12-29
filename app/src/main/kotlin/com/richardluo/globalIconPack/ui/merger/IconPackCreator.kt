package com.richardluo.globalIconPack.ui.merger

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import android.util.TypedValue
import androidx.documentfile.provider.DocumentFile
import com.richardluo.globalIconPack.R
import com.richardluo.globalIconPack.iconPack.model.IconPackConfig
import com.richardluo.globalIconPack.iconPack.model.defaultIconPackConfig
import com.richardluo.globalIconPack.ui.model.IconEntryWithPack
import com.richardluo.globalIconPack.ui.model.IconPack
import com.richardluo.globalIconPack.utils.isAndroidPackageName
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.math.BigDecimal

private val resourceNamePattern = Regex("[a-z][a-z0-9_]*")
private val manifestPlaceholders = Regex("%PACKAGE_NAME%|%ICON%")

internal fun resourceId(type: String, base: Int, index: Int): Int {
  check(index in 0..0xffff) { "Too many $type resources: Android allows at most 65,536 entries per type" }
  return base + index
}

/** Only successfully written ordinary drawables can be referenced by another component. */
internal class ExportedDrawables {
  private val names = mutableMapOf<Pair<String, Int>, String>()

  fun export(pack: String, id: Int, name: String, copy: () -> Boolean): String? {
    if (id == 0) return null
    val key = pack to id
    names[key]?.let { return it }
    if (!copy()) return null
    names[key] = name
    return name
  }
}

internal fun <K, V : Any> finalIconMappings(
  base: Map<K, V>,
  overrides: Map<K, V?>,
  installedAppsOnly: Boolean,
): Map<K, V> = buildMap {
  if (!installedAppsOnly) putAll(base)
  for ((key, value) in overrides) {
    if (value == null) remove(key) else put(key, value)
  }
}

internal fun escapeXmlAttribute(value: String): String = escapeXml(value, attribute = true)

internal fun escapeXmlText(value: String): String = escapeXml(value, attribute = false)

private fun escapeXml(value: String, attribute: Boolean): String = buildString {
  var index = 0
  while (index < value.length) {
    val codePoint = value.codePointAt(index)
    index += Character.charCount(codePoint)
    when (codePoint) {
      '&'.code -> append("&amp;")
      '<'.code -> append("&lt;")
      '>'.code -> append("&gt;")
      '"'.code -> append("&quot;")
      '\''.code -> append("&apos;")
      '\r'.code -> append("&#13;")
      '\n'.code -> append(if (attribute) "&#10;" else "\n")
      '\t'.code -> append(if (attribute) "&#9;" else "\t")
      in 0x20..0xd7ff, in 0xe000..0xfffd, in 0x10000..0x10ffff -> appendCodePoint(codePoint)
      else -> append('\ufffd')
    }
  }
}

internal fun formatComplexDimension(data: Int): String {
  val mantissa = data shr TypedValue.COMPLEX_MANTISSA_SHIFT
  val radix = (data shr TypedValue.COMPLEX_RADIX_SHIFT) and TypedValue.COMPLEX_RADIX_MASK
  val fractionalBits = when (radix) {
    TypedValue.COMPLEX_RADIX_23p0 -> 0
    TypedValue.COMPLEX_RADIX_16p7 -> 7
    TypedValue.COMPLEX_RADIX_8p15 -> 15
    else -> 23
  }
  val divisor = 1 shl fractionalBits
  val value = BigDecimal(mantissa).divide(BigDecimal(divisor)).stripTrailingZeros().toPlainString()
  val unit =
    when ((data shr TypedValue.COMPLEX_UNIT_SHIFT) and TypedValue.COMPLEX_UNIT_MASK) {
      TypedValue.COMPLEX_UNIT_PX -> "px"
      TypedValue.COMPLEX_UNIT_DIP -> "dp"
      TypedValue.COMPLEX_UNIT_SP -> "sp"
      TypedValue.COMPLEX_UNIT_PT -> "pt"
      TypedValue.COMPLEX_UNIT_IN -> "in"
      TypedValue.COMPLEX_UNIT_MM -> "mm"
      else -> throw IllegalArgumentException("Unknown dimension unit in $data")
    }
  return "$value$unit"
}

private fun androidStringLiteral(value: String): String = buildString {
  append('"')
  for (char in value) {
    when (char) {
      '\\', '"' -> append('\\').append(char)
      '\n' -> append("\\n")
      '\r' -> append("\\u000d")
      '\t' -> append("\\t")
      else -> append(char)
    }
  }
  append('"')
}

object IconPackCreator {
  interface ApkBuilder {
    fun addColor(color: Int): Int

    fun addDrawable(input: InputStream, name: String, suffix: String = ""): Int

    fun addDimen(dimen: Float): Int

    fun addDimenValue(rawDimen: String): Int {
      val dp = rawDimen.removeSuffix("dp").toFloatOrNull()
        ?: throw UnsupportedOperationException("This APK builder cannot represent $rawDimen")
      return addDimen(dp)
    }

    fun addAppfilter(record: String)
  }

  @OptIn(ExperimentalStdlibApi::class)
  class IconPackApkBuilder(
    private val packageName: String,
    private val context: Context,
    private val workDir: DocumentFile,
  ) : ApkBuilder {
    private val contentResolver = context.contentResolver
    private val createdDocuments = mutableListOf<DocumentFile>()
    private val res by lazy { workDir.createDirectoryTracked("res") }
    private val drawable by lazy { res.createDirectoryTracked("drawable") }
    private val values by lazy { res.createDirectoryTracked("values") }
    private val xml by lazy { res.createDirectoryTracked("xml") }

    private val resIds = StringBuilder()
    private val valuesXML = StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?><resources>")
    private val appfilterXML =
      StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?><resources>")

    private class Ref(val id: Int, val name: String)

    private inner class RefMap<T>(
      private val type: String,
      private val initId: Int,
      private val toString: (T) -> String,
    ) : LinkedHashMap<T, Ref>() {
      private var index = 0

      fun getOrPut(key: T) =
        getOrPut(key) {
          val name = "${type}_$index"
          val id = resourceId(type, initId, index)
          resIds.append("$packageName:$type/$name = 0x${id.toHexString()}\n")
          index++
          Ref(id, name)
        }

      fun build() {
        for ((key, ref) in this) {
          val name = escapeXmlAttribute(ref.name)
          val value = escapeXmlText(toString(key))
          valuesXML.append("<$type name=\"$name\">$value</$type>")
        }
      }
    }

    private var drawableIndex = 0

    override fun addDrawable(input: InputStream, name: String, suffix: String): Int {
      val id = input.use {
        val next = resourceId("drawable", 0x7f010000, drawableIndex)
        require(resourceNamePattern.matches(name)) { "Invalid drawable name: $name" }
        drawable.openNewFile("", name + suffix).use { output -> it.copyTo(output) }
        next
      }
      drawableIndex++
      resIds.append("$packageName:drawable/$name = 0x${id.toHexString()}\n")
      return id
    }

    private val colorMap = RefMap<Int>("color", 0x7f020000) { "#${it.toHexString()}" }

    override fun addColor(color: Int) = colorMap.getOrPut(color).id

    private val dimenMap = RefMap<String>("dimen", 0x7f030000) { it }

    override fun addDimen(dimen: Float) = addDimenValue("${dimen}dp")

    override fun addDimenValue(rawDimen: String) = dimenMap.getOrPut(rawDimen).id

    override fun addAppfilter(record: String) {
      appfilterXML.append(record)
    }

    fun build(label: String, icon: String = "@android:drawable/sym_def_app_icon") {
      colorMap.build()
      dimenMap.build()
      val labelValue = escapeXmlText(androidStringLiteral(label))
      valuesXML.append("<string name=\"icon_pack_label\">$labelValue</string>")

      values.openNewFile("text/xml", "values.xml")
        .writeText(valuesXML.append("</resources>").toString())

      workDir.openNewFile("text/plain", "resIds.txt").writeText(resIds.toString())

      xml.openNewFile("text/xml", "appfilter.xml")
        .writeText(appfilterXML.append("</resources>").toString())

      val manifest = context.resources.openRawResource(R.raw.icon_pack_manifest).bufferedReader()
        .use { it.readText() }
      workDir.openNewFile("text/xml", "AndroidManifest.xml").writeText(
        manifestPlaceholders.replace(manifest) {
          escapeXmlAttribute(if (it.value == "%PACKAGE_NAME%") packageName else icon)
        }
      )
      copyRawResource(R.raw.create_icon_pack, "create_icon_pack.sh")
      copyRawResource(R.raw.classes, "classes.dex")
    }

    private fun copyRawResource(id: Int, name: String) {
      context.resources.openRawResource(id).use { input ->
        workDir.openNewFile("", name).use { output -> input.copyTo(output) }
      }
    }

    private fun DocumentFile.createDirectoryTracked(name: String): DocumentFile =
      (createDirectory(name) ?: throw FileException(name)).also { createdDocuments.add(it) }

    private fun DocumentFile.openNewFile(mimeType: String, name: String): OutputStream {
      val file = createFile(mimeType, name) ?: throw FileException(name)
      createdDocuments.add(file)
      return contentResolver.openOutputStream(file.uri) ?: throw FileException(name)
    }

    internal fun cleanUp(cause: Throwable) {
      for (document in createdDocuments.asReversed()) {
        try {
          if (!document.delete() && document.exists()) {
            cause.addSuppressed(IOException("Unable to delete ${document.uri}"))
          }
        } catch (e: Exception) {
          cause.addSuppressed(e)
        }
      }
    }
  }

  class FolderNotEmptyException : Exception()

  data class Progress(val current: Int = 0, val total: Int = 1, val info: String = "") {
    val percentage: Float
      get() = current.toFloat() / total

    fun advance(info: String) = Progress(current + 1, total, info)
  }

  fun createIconPack(
    context: Context,
    uri: Uri,
    icon: IconEntryWithPack?,
    label: String,
    packageName: String,
    baseIconPack: IconPack,
    newIcons: Map<ComponentName, IconEntryWithPack?>,
    installedAppsOnly: Boolean,
    fallbackConfig: IconPackConfig = defaultIconPackConfig,
    onProgress: (Progress) -> Unit,
  ) {
    require(isAndroidPackageName(packageName)) { "Invalid Android package name" }
    require(label.isNotBlank()) { "The icon pack name is empty" }
    val workDir = fromTreeUri(context, uri)
    if (workDir.listFiles().isNotEmpty()) throw FolderNotEmptyException()

    val baseMappings = if (installedAppsOnly) emptyMap()
      else baseIconPack.iconEntryMap.mapValues { IconEntryWithPack(it.value, baseIconPack) }
    val mappings = finalIconMappings(baseMappings, newIcons, installedAppsOnly)
    val total = 1 + mappings.size + (if (icon != null) 1 else 0) + 1

    var progress = Progress(total = total)
    fun advanceProgressAndReport(info: String) {
      progress = progress.advance(info).also { onProgress(it) }
    }

    val apkBuilder = IconPackApkBuilder(packageName, context, workDir)
    val exported = ExportedDrawables()
    val copiedIds = mutableMapOf<IconPack, MutableMap<Int, Int>>()
    try {
      advanceProgressAndReport(context.getString(R.string.fallback_pack))
      baseIconPack.copyFallbacks(
        "icon_fallback",
        copiedIds.getOrPut(baseIconPack) { mutableMapOf() },
        apkBuilder,
        fallbackConfig,
      )

      mappings.entries.forEachIndexed { index, (cn, iconEntry) ->
        advanceProgressAndReport(cn.packageName)
        iconEntry.pack.copyIcon(
          iconEntry.entry,
          cn.flattenToString(),
          "icon_$index",
          exported,
          copiedIds.getOrPut(iconEntry.pack) { mutableMapOf() },
          apkBuilder,
        )
      }

      val hasLauncherIcon = if (icon != null) {
        advanceProgressAndReport("ic_launcher")
        icon.pack.copyLauncherIcon(
          icon.entry,
          copiedIds.getOrPut(icon.pack) { mutableMapOf() },
          apkBuilder,
        )
      } else false
      advanceProgressAndReport(context.getString(R.string.building_pack))
      if (hasLauncherIcon) apkBuilder.build(label, "@drawable/ic_launcher") else apkBuilder.build(label)
    } catch (cause: Throwable) {
      apkBuilder.cleanUp(cause)
      throw cause
    }
  }

  private fun OutputStream.writeText(str: String) {
    bufferedWriter().use { it.write(str) }
  }

  private class FileException(path: String) : Exception("unable to create \"$path\"")

  private fun fromTreeUri(context: Context, uri: Uri) =
    DocumentFile.fromTreeUri(context, uri) ?: throw FileException(uri.toString())
}
