package com.dylandos.iptv.ultimate.data.network

import android.util.Xml
import com.dylandos.iptv.ultimate.data.db.entity.EpgProgramEntity
import org.xmlpull.v1.XmlPullParser
import timber.log.Timber
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * DYLANDOS IPTV ULTIMATE — XMLTV Streaming Parser
 *
 * Parses the XMLTV format served by Xtream at /xmltv.php (7-day EPG for all channels).
 * Uses Android XmlPullParser (streaming SAX-style) to handle large files (50 MB+)
 * without loading the entire document into memory.
 *
 * XMLTV example:
 *   <programme start="20260420180000 +0000" stop="20260420190000 +0000" channel="bbcone.uk">
 *     <title>Show Title</title>
 *     <desc>Description of the show.</desc>
 *   </programme>
 */
object XmltvParser {

    // ThreadLocal so multiple coroutines can parse concurrently
    private val dateFormat = ThreadLocal.withInitial {
        SimpleDateFormat("yyyyMMddHHmmss Z", Locale.US).apply { isLenient = false }
    }

    private fun parseTime(raw: String): Long =
        try {
            dateFormat.get()?.parse(raw.trim())?.time ?: 0L
        } catch (e: Exception) {
            Timber.w("XMLTV: could not parse time '$raw'")
            0L
        }

    /**
     * Parse [stream] as XMLTV XML and return all <programme> entries as [EpgProgramEntity].
     * The caller is responsible for closing the stream.
     */
    fun parse(stream: InputStream): List<EpgProgramEntity> {
        val programs = mutableListOf<EpgProgramEntity>()
        try {
            val parser = Xml.newPullParser().apply { setInput(stream, "UTF-8") }
            var event = parser.eventType

            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG && parser.name == "programme") {
                    val startRaw  = parser.getAttributeValue(null, "start")   ?: ""
                    val stopRaw   = parser.getAttributeValue(null, "stop")    ?: ""
                    val channelId = parser.getAttributeValue(null, "channel") ?: ""
                    val startMs   = parseTime(startRaw)
                    val stopMs    = parseTime(stopRaw)

                    var title = ""
                    var desc  = ""

                    // Drain child elements until </programme>
                    var inner = parser.next()
                    while (!(inner == XmlPullParser.END_TAG && parser.name == "programme")) {
                        if (inner == XmlPullParser.START_TAG) {
                            when (parser.name) {
                                "title" -> title = parser.nextText()
                                "desc"  -> desc  = parser.nextText()
                            }
                        }
                        inner = parser.next()
                    }

                    if (channelId.isNotEmpty() && title.isNotEmpty() && startMs > 0L && stopMs > startMs) {
                        programs.add(
                            EpgProgramEntity(
                                channelId   = channelId,
                                title       = title,
                                description = desc,
                                startTime   = startMs,
                                endTime     = stopMs
                            )
                        )
                    }
                }
                event = parser.next()
            }
        } catch (e: Exception) {
            Timber.e(e, "XMLTV parse error after ${programs.size} programs")
        }
        Timber.d("XMLTV: parsed ${programs.size} programs")
        return programs
    }
}
