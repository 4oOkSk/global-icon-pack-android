package com.richardluo.globalIconPack.ui.model

import android.annotation.SuppressLint
import android.app.Application
import android.content.ComponentName
import android.content.pm.PackageManager
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.os.Parcel
import android.os.Parcelable
import android.util.TypedValue
import androidx.core.graphics.drawable.toBitmap
import com.richardluo.globalIconPack.MyApplication
import com.richardluo.globalIconPack.iconPack.model.FallbackSettings
import com.richardluo.globalIconPack.iconPack.model.IconEntry
import com.richardluo.globalIconPack.iconPack.model.IconFallback
import com.richardluo.globalIconPack.iconPack.model.IconPackConfig
import com.richardluo.globalIconPack.iconPack.model.NormalIconEntry
import com.richardluo.globalIconPack.iconPack.model.defaultIconPackConfig
import com.richardluo.globalIconPack.iconPack.model.withConfig
import com.richardluo.globalIconPack.iconPack.source.getComponentName
import com.richardluo.globalIconPack.iconPack.source.loadIconPack
import com.richardluo.globalIconPack.ui.viewModel.createIconPackCacheWithThemeAware
import com.richardluo.globalIconPack.utils.AXMLEditor
import com.richardluo.globalIconPack.utils.IconHelper
import com.richardluo.globalIconPack.utils.IconPackCreator.ApkBuilder
import com.richardluo.globalIconPack.utils.Logger.logD
import com.richardluo.globalIconPack.utils.Logger.logE
import com.richardluo.globalIconPack.utils.PathDrawable
import com.richardluo.globalIconPack.utils.SingletonManager.get
import com.richardluo.globalIconPack.utils.ThemeColorMonitor
import com.richardluo.globalIconPack.utils.escapeXmlAttribute
import com.richardluo.globalIconPack.utils.formatComplexDimension
import com.richardluo.globalIconPack.utils.get
import com.richardluo.globalIconPack.utils.isHighByte
import com.richardluo.globalIconPack.utils.resettableLazy
import java.io.ByteArrayOutputStream
import java.io.FileNotFoundException
import java.io.IOException
import java.util.Calendar
import java.util.concurrent.ConcurrentHashMap
import kotlin.getValue
import kotlinx.parcelize.Parceler
import kotlinx.parcelize.Parcelize
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory

private class IconEntryWithId(val entry: IconEntry, val id: Int) : IconEntry by entry

@Parcelize
class IconPack(val context: Application, val pack: String) : Parcelable {
  @Volatile private var packResources = loadResources()
  var res: Resources
    get() = packResources ?: Resources.getSystem()
    set(value) {
      packResources = value
    }

  internal val isAvailable: Boolean
    get() = packResources != null

  private val infoLazy = resettableLazy { loadIconPack(res, pack) }
  val info by infoLazy
  val iconFallbackLazy = resettableLazy {
    IconFallback(FallbackSettings(info), ::getIcon, defaultIconPackConfig).orNullIfEmpty()
  }
  val iconFallback by iconFallbackLazy

  val iconEntryMap
    get() = info.iconEntryMap

  private val idCache = ConcurrentHashMap<String, Int>()

  private val themeColorMonitor = ThemeColorMonitor(context)

  private fun loadResources(): Resources? {
    if (pack.isEmpty()) return null
    return try {
      context.packageManager.getResourcesForApplication(pack)
    } catch (e: PackageManager.NameNotFoundException) {
      logD("Icon pack unavailable: $pack")
      null
    } catch (e: SecurityException) {
      logE(e)
      null
    }
  }

  fun updateResources() {
    themeColorMonitor.update {
      val wasAvailable = isAvailable
      packResources = loadResources()
      idCache.clear()
      if (wasAvailable != isAvailable) {
        infoLazy.reset()
        drawablesLazy.reset()
      }
      iconFallbackLazy.reset()
      logD("resources updated")
    }
  }

  fun getIconEntry(cn: ComponentName, iconPackAsFallback: Boolean = false) =
    (iconEntryMap[cn]
        ?: if (iconPackAsFallback) iconEntryMap[getComponentName(cn.packageName)] else null)
      ?.let { entry -> makeValidEntry(entry) }

  fun makeValidEntry(entry: IconEntry, expectId: Int? = null): IconEntry? {
    // Get id now because it will be used anyway
    // Exclude those without valid drawable id
    val id =
      when (entry.type) {
        IconEntry.Type.Normal,
        IconEntry.Type.Clock -> getDrawableId(entry.name).takeIf { it != 0 } ?: return null
        else -> 0
      }
    return if (expectId == null || id == expectId) {
      id.takeIf { it != 0 }?.let { IconEntryWithId(entry, it) } ?: entry
    } else null
  }

  fun getIcon(entry: IconEntry, iconDpi: Int) =
    when (entry) {
      is IconEntryWithId -> entry.getIcon { getIconForDensity(entry.id, iconDpi) }
      else -> entry.getIcon { getIcon(it, iconDpi) }
    }?.let { IconHelper.makeAdaptive(it) }

  fun getIcon(name: String, iconDpi: Int = 0) =
    getDrawableId(name).takeIf { it != 0 }?.let { getIconForDensity(it, iconDpi) }

  private fun getIconForDensity(id: Int, dpi: Int): Drawable? =
    try {
      packResources?.getDrawableForDensity(id, dpi, null)
    } catch (e: Resources.NotFoundException) {
      logE(e)
      null
    }

  @SuppressLint("DiscouragedApi")
  fun getDrawableId(name: String) =
    idCache.getOrPut(name) { packResources?.drawableId(name) ?: 0 }

  @SuppressLint("DiscouragedApi")
  private fun Resources.drawableId(name: String) =
    getIdentifier(name, "drawable", pack).takeIf { it != 0 }
      ?: getIdentifier(name, "mipmap", pack)

  private val drawablesLazy = resettableLazy { loadDrawables() }
  val drawables: Set<IconEntry> by drawablesLazy

  @SuppressLint("DiscouragedApi")
  private fun loadDrawables(): Set<IconEntry> {
    val resources = packResources ?: return emptySet()
    try {
      val id = resources.getIdentifier("drawable", "xml", pack)
      if (id != 0) {
        val parser = resources.getXml(id)
        try {
          return readDrawables(parser)
        } finally {
          parser.close()
        }
      }
      return resources.assets.open("drawable.xml").use { input ->
        val parser = XmlPullParserFactory.newInstance().newPullParser()
        parser.setInput(input, "UTF-8")
        readDrawables(parser)
      }
    } catch (_: FileNotFoundException) {
      return emptySet()
    } catch (e: Exception) {
      logE(e)
      return emptySet()
    }
  }

  private fun readDrawables(parser: XmlPullParser): Set<IconEntry> = buildSet {
    val clocks = info.clockIconEntryMap
    while (parser.next() != XmlPullParser.END_DOCUMENT) {
      if (parser.eventType != XmlPullParser.START_TAG || parser.name != "item") continue
      val drawableName = parser["drawable"] ?: continue
      add(clocks[drawableName] ?: NormalIconEntry(drawableName))
    }
  }

  fun copyIcon(
    entry: IconEntry,
    component: String,
    name: String,
    idMap: MutableMap<Int, Int>,
    apkBuilder: ApkBuilder,
  ) {
    val resources = packResources ?: return
    val records = mutableListOf<String>()
    val inProgress = mutableSetOf<Int>()
    var copied = false
    entry.copyTo(escapeXmlAttribute(component), escapeXmlAttribute(name), { records.add(it) }) { original, target ->
      val id = resources.copyDrawable(resources.drawableId(original), target, idMap, apkBuilder, inProgress)
      copied = copied || id != 0
    }
    if (copied) records.forEach(apkBuilder::addAppfilter)
  }

  internal fun copyLauncherIcon(
    entry: IconEntry,
    idMap: MutableMap<Int, Int>,
    apkBuilder: ApkBuilder,
  ): Boolean {
    val resources = packResources ?: return false
    val name = if (entry.type == IconEntry.Type.Calendar) {
      "${entry.name}${Calendar.getInstance().get(Calendar.DAY_OF_MONTH)}"
    } else entry.name
    val id = resources.copyDrawable(resources.drawableId(name), "ic_launcher", idMap, apkBuilder, mutableSetOf())
    return id != 0
  }

  private fun Resources.copyDrawable(
    resId: Int,
    name: String,
    idMap: MutableMap<Int, Int>,
    apkBuilder: ApkBuilder,
    inProgress: MutableSet<Int>,
  ): Int {
    if (resId == 0) return 0
    if (inProgress.size >= 128 || !inProgress.add(resId)) {
      logE("Cannot copy nested or circular drawable reference 0x${resId.toUInt().toString(16)} from $pack")
      return 0
    }
    try {
      return openRawResource(resId).buffered().use { stream ->
        if (AXMLEditor.isAXML(stream)) {
          val editor = AXMLEditor(stream)
          var index = 0
          val valid = editor.replaceResourceId { id ->
            if (id == 0 || id.isHighByte(0x01000000)) return@replaceResourceId null
            try {
              when (val type = getResourceTypeName(id)) {
                "drawable", "mipmap" ->
                  idMap[id] ?: copyDrawable(id, "${name}_${index++}", idMap, apkBuilder, inProgress)
                "color" -> apkBuilder.addColor(getColor(id, null))
                "dimen" -> {
                  val value = TypedValue()
                  getValue(id, value, true)
                  if (value.type == TypedValue.TYPE_DIMENSION) {
                    apkBuilder.addDimenValue(formatComplexDimension(value.data))
                  } else {
                    discardReference(id, "invalid dimension")
                  }
                }
                else -> discardReference(id, "unsupported $type resource")
              }
            } catch (_: Resources.NotFoundException) {
              discardReference(id, "resource unavailable")
            }
          }
          if (!valid) throw IOException("Malformed drawable XML for $name in $pack")
          apkBuilder.addDrawable(editor.toStream(), name, ".compiledXML")
        } else {
          apkBuilder.addDrawable(stream, name)
        }
      }.also { idMap[resId] = it }
    } finally {
      inProgress.remove(resId)
    }
  }

  private fun discardReference(id: Int, reason: String): Int {
    logE("Cannot copy 0x${id.toUInt().toString(16)} from $pack: $reason")
    return 0
  }

  fun copyFallbacks(name: String, idMap: MutableMap<Int, Int>, apkBuilder: ApkBuilder) {
    copyFallbacks(name, idMap, apkBuilder, defaultIconPackConfig)
  }

  internal fun copyFallbacks(
    name: String,
    idMap: MutableMap<Int, Int>,
    apkBuilder: ApkBuilder,
    config: IconPackConfig,
  ) {
    if (!config.iconFallback) return
    val resources = packResources ?: return
    // Appfilter stores images and scale. The other rendering flags are used by the preview engine.
    info.apply {
      val shape = config.shape
      if (shape == null) {
        resources.copyFallback(iconBacks, "iconback", "${name}_0", idMap, apkBuilder)
        resources.copyFallback(iconMasks, "iconmask", "${name}_2", idMap, apkBuilder)
      } else {
        copyFallbackShape(shape, config.shapeColor, 1, "iconback", "${name}_0", apkBuilder)
        copyFallbackShape(shape, -1, -1, "iconmask", "${name}_2", apkBuilder)
      }
      if (config.enableUpon) {
        resources.copyFallback(iconUpons, "iconupon", "${name}_1", idMap, apkBuilder)
      }
      val scale = escapeXmlAttribute((config.scale ?: iconScale).toString())
      apkBuilder.addAppfilter("<scale factor=\"$scale\" />")
    }
  }

  private fun copyFallbackShape(
    shape: String,
    color: Int,
    fill: Int,
    tag: String,
    name: String,
    apkBuilder: ApkBuilder,
  ) {
    val bitmap = PathDrawable(shape, color, fill).toBitmap(256, 256)
    val png = ByteArrayOutputStream()
    try {
      if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, png)) {
        throw IOException("Unable to encode fallback image $name")
      }
    } finally {
      bitmap.recycle()
    }
    apkBuilder.addDrawable(png.toByteArray().inputStream(), name, ".png")
    apkBuilder.addAppfilter("<$tag img0=\"${escapeXmlAttribute(name)}\" />")
  }

  private fun Resources.copyFallback(
    imgNameList: List<String>,
    tag: String,
    name: String,
    idMap: MutableMap<Int, Int>,
    apkBuilder: ApkBuilder,
  ) {
    val xml = StringBuilder("<$tag")
    val inProgress = mutableSetOf<Int>()
    var copied = 0
    imgNameList.forEachIndexed { i, imgName ->
      val newName = "${name}_$i"
      if (copyDrawable(drawableId(imgName), newName, idMap, apkBuilder, inProgress) != 0) {
        xml.append(" img${copied++}=\"${escapeXmlAttribute(newName)}\"")
      }
    }
    if (copied != 0) apkBuilder.addAppfilter(xml.append(" />").toString())
  }

  override fun equals(other: Any?) = other is IconPack && other.pack == pack

  override fun hashCode() = pack.hashCode()

  companion object : Parceler<IconPack> {
    fun genIconFrom(
      res: Resources,
      baseIcon: Drawable,
      iconFallback: IconFallback?,
      config: IconPackConfig,
    ) =
      com.richardluo.globalIconPack.iconPack.source.genIconFrom(
        res,
        baseIcon,
        iconFallback.withConfig(config)?.orNullIfEmpty(),
      )

    private val iconPackCache by get { createIconPackCacheWithThemeAware(MyApplication.context) }

    override fun IconPack.write(parcel: Parcel, flags: Int) {
      parcel.writeString(pack)
    }

    override fun create(parcel: Parcel) = iconPackCache[parcel.readString().orEmpty()]
  }
}
