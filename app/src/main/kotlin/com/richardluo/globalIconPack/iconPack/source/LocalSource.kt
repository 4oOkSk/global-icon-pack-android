package com.richardluo.globalIconPack.iconPack.source

import android.app.Application
import android.content.ComponentName
import android.content.res.Resources
import android.content.res.XmlResourceParser
import com.richardluo.globalIconPack.iconPack.model.CalendarIconEntry
import com.richardluo.globalIconPack.iconPack.model.ClockIconEntry
import com.richardluo.globalIconPack.iconPack.model.ClockMetadata
import com.richardluo.globalIconPack.iconPack.model.FallbackSettings
import com.richardluo.globalIconPack.iconPack.model.IconEntry
import com.richardluo.globalIconPack.iconPack.model.IconPackConfig
import com.richardluo.globalIconPack.iconPack.model.NormalIconEntry
import com.richardluo.globalIconPack.iconPack.model.defaultIconPackConfig
import com.richardluo.globalIconPack.utils.Logger.logE
import com.richardluo.globalIconPack.utils.get
import com.richardluo.globalIconPack.utils.safeIconScale
import com.richardluo.globalIconPack.utils.unflattenFromString
import com.richardluo.globalIconPack.utils.useXml
import io.github.libxposed.api.XposedInterface
import org.xmlpull.v1.XmlPullParser

class LocalSource(
  context: Application,
  xposed: XposedInterface,
  pack: String,
  config: IconPackConfig = defaultIconPackConfig,
) : ResourceSource(context, pack) {
  private val iconPackAsFallback = config.iconPackAsFallback

  private val indexMap = mutableMapOf<ComponentName, Int>()
  private val iconEntryList: List<IconEntry>

  init {
    context(xposed) {
      val info = loadIconPack(res, pack)
      configureFallback(config, FallbackSettings(info))
      iconEntryList = info.iconEntryMap.entries.mapIndexed { index, (cn, entry) ->
        indexMap[cn] = index
        entry
      }
    }
  }

  override fun lookupId(cn: ComponentName) =
    (indexMap[cn] ?: if (iconPackAsFallback) indexMap[getComponentName(cn.packageName)] else null)
      ?.let(LookupResult::found) ?: LookupResult.NotFound

  override fun getIconEntry(id: Int): IconEntry? = iconEntryList.getOrNull(id)

}

interface IconPackInfo {
  val failure: Exception?
  val iconBacks: List<String>
  val iconUpons: List<String>
  val iconMasks: List<String>
  val iconScale: Float
  val iconEntryMap: Map<ComponentName, IconEntry>
  val clockIconEntryMap: Map<String, ClockIconEntry>
}

private class MutableIconPackInfo : IconPackInfo {
  override var failure: Exception? = null
  override val iconBacks = mutableListOf<String>()
  override val iconUpons = mutableListOf<String>()
  override val iconMasks = mutableListOf<String>()
  override var iconScale = 1f
  override val iconEntryMap = mutableMapOf<ComponentName, IconEntry>()
  override val clockIconEntryMap = mutableMapOf<String, ClockIconEntry>()
}

fun loadIconPack(resources: Resources, pack: String): IconPackInfo =
  parseIconPack { read -> resources.useXml("appfilter", pack, read) }
    .also { it.failure?.let(::logE) }

internal fun parseIconPack(readXml: ((XmlPullParser) -> Unit) -> Unit): IconPackInfo {
  val info = MutableIconPackInfo()
  val iconEntryMap = info.iconEntryMap
  val clockIconEntryMap = info.clockIconEntryMap

  val compPrefix = "ComponentInfo{"
  val compSuffix = "}"

  fun addFallback(parseXml: XmlPullParser, list: MutableList<String>) {
    for (i in 0 until parseXml.attributeCount) if (parseXml.getAttributeName(i).startsWith("img"))
      list.add(parseXml.getAttributeValue(i))
  }

  fun addIcon(parseXml: XmlPullParser, iconEntry: IconEntry) {
    val cnString = parseXml["component"]?.removeSurrounding(compPrefix, compSuffix) ?: return
    val cn = unflattenFromString(cnString) ?: return
    // If a calendar icon entry has been set, skip it
    if (iconEntryMap[cn]?.type == IconEntry.Type.Calendar) return
    // Set new icon entry
    iconEntryMap[cn] = iconEntry
    // Use the first icon as app icon. I don't see a better way.
    iconEntryMap.putIfAbsent(getComponentName(cn.packageName), iconEntry)
  }

  try {
    readXml { parser ->
      var rootSeen = false
      while (parser.next() != XmlPullParser.END_DOCUMENT) {
        if (parser.eventType != XmlPullParser.START_TAG) continue
        if (parser.depth == 1) {
          check(!rootSeen) { "Multiple appfilter roots" }
          rootSeen = true
        }
        when (parser.name) {
          "iconback" -> addFallback(parser, info.iconBacks)
          "iconupon" -> addFallback(parser, info.iconUpons)
          "iconmask" -> addFallback(parser, info.iconMasks)
          "scale" -> info.iconScale = safeIconScale(parser["factor"]?.toFloatOrNull() ?: 1f)
          "item" -> addIcon(parser, NormalIconEntry(parser["drawable"] ?: continue))
          "calendar" -> addIcon(parser, CalendarIconEntry(parser["prefix"] ?: continue))
          "dynamic-clock" -> {
            val drawableName = parser["drawable"] ?: continue
            if (parser !is XmlResourceParser) continue
            clockIconEntryMap[drawableName] =
              ClockIconEntry(
                drawableName,
                ClockMetadata(
                  parser.getAttributeIntValue(null, "hourLayerIndex", -1),
                  parser.getAttributeIntValue(null, "minuteLayerIndex", -1),
                  parser.getAttributeIntValue(null, "secondLayerIndex", -1),
                  parser.getAttributeIntValue(null, "defaultHour", 0),
                  parser.getAttributeIntValue(null, "defaultMinute", 0),
                  parser.getAttributeIntValue(null, "defaultSecond", 0),
                ),
              )
          }
        }
      }
      check(rootSeen) { "Empty appfilter document" }
    }
    // Replace clock iconEntries in iconEntryMap
    if (clockIconEntryMap.isNotEmpty())
      iconEntryMap.replaceAll { _, entry -> clockIconEntryMap[entry.name] ?: entry }
  } catch (e: Exception) {
    info.failure = e
  }

  return info
}
