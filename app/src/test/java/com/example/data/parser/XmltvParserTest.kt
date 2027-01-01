package com.example.data.parser

import com.example.data.local.ChannelEntity
import com.example.data.local.EpgProgramEntity
import com.example.data.preferences.EpgSyncSettings
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class XmltvParserTest {

    private fun sampleChannel(id: Long, tvgId: String, name: String): ChannelEntity =
        ChannelEntity(
            id = id,
            playlistId = 1L,
            tvgId = tvgId,
            name = name,
            number = id.toInt(),
            groupTitle = "General",
            streamUrl = "https://example.com/stream/$id.m3u8"
        )

    private fun gzipBytes(text: String): ByteArray {
        val baos = ByteArrayOutputStream()
        GZIPOutputStream(baos).use { it.write(text.toByteArray(Charsets.UTF_8)) }
        return baos.toByteArray()
    }

    @Test
    fun defaultEpgUrl_pointsToTelevizioGuideFeed() {
        assertEquals(
            "https://crystalclearnoise.github.io/televizio_epg/guide.xml.gz",
            EpgSyncSettings.DEFAULT_EPG_URL
        )
        assertEquals(EpgSyncSettings.DEFAULT_EPG_URL, EpgSyncSettings().epgSourceUrl)
    }

    @Test
    fun parseXmltvTimestamp_supportsSpacedCompactAndUtc() {
        val t1 = XmltvParser.parseXmltvTimestamp("20261231080000 +0000")
        val t2 = XmltvParser.parseXmltvTimestamp("20261231080000+0000")
        val t3 = XmltvParser.parseXmltvTimestamp("20261231080000")
        val tPlus2 = XmltvParser.parseXmltvTimestamp("20261231100000 +0200")
        val tMinus5 = XmltvParser.parseXmltvTimestamp("20261231030000 -0500")

        assertTrue(t1 > 0L)
        assertEquals(t1, t2)
        assertEquals(t1, t3)
        assertEquals(t1, tPlus2)
        assertEquals(t1, tMinus5)
    }

    @Test
    fun parseStreaming_handlesTransparentGzipTwoTierMatchingOffsetAnd7DaySafetyWindow() = runBlocking {
        val nowMs = XmltvParser.parseXmltvTimestamp("20261231090000 +0000")
        val targets = listOf(
            sampleChannel(1, "CT1.cz@HD", "ČT1 HD"),
            sampleChannel(2, "custom.nova", "Nova Cinema FHD"),
            sampleChannel(3, "ru.first", "Первый канал HD"),
            // Ambiguous normalized name ("Sport"): must NOT match via Tier 2
            sampleChannel(4, "ambig.one", "Sport HD"),
            sampleChannel(5, "ambig.two", "Sport FHD")
        )

        val xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <tv>
              <channel id="CT1.cz">
                <display-name>CT 1</display-name>
              </channel>
              <channel id="xmltv.nova.id">
                <display-name>Nova Cinema CZ</display-name>
              </channel>
              <channel id="xmltv.ru.id">
                <display-name>Первый канал RU</display-name>
              </channel>
              <channel id="xmltv.ambig">
                <display-name>Sport TV</display-name>
              </channel>
              <channel id="unused.channel">
                <display-name>Unused Broadcast</display-name>
              </channel>

              <programme start="20261231083000 +0000" stop="20261231093000 +0000" channel="CT1.cz">
                <title>Morning News</title>
                <desc>Live headlines</desc>
                <category>News</category>
                <rating><value>TV-G</value></rating>
              </programme>

              <programme start="20261231090000+0000" stop="20261231110000+0000" channel="xmltv.nova.id">
                <title>Classic Film</title>
                <category>Movies</category>
              </programme>

              <programme start="20261231100000" stop="20261231110000" channel="xmltv.ru.id">
                <title>Новости</title>
              </programme>

              <programme start="20270106090000 +0000" stop="20270106100000 +0000" channel="CT1.cz">
                <title>Within 7 Day Window</title>
              </programme>

              <programme start="20261231090000 +0000" stop="20261231100000 +0000" channel="xmltv.ambig">
                <title>Should Be Skipped Ambiguous</title>
              </programme>

              <programme start="20261231090000 +0000" stop="20261231100000 +0000" channel="unused.channel">
                <title>Should Be Skipped Unused</title>
              </programme>

              <programme start="20261220090000 +0000" stop="20261220100000 +0000" channel="CT1.cz">
                <title>Expired Old Show</title>
              </programme>

              <programme start="20270108120000 +0000" stop="20270108130000 +0000" channel="CT1.cz">
                <title>Beyond 7 Day Safety Window</title>
              </programme>
            </tv>
        """.trimIndent()

        val batches = mutableListOf<List<EpgProgramEntity>>()
        val stats = XmltvParser.parseStreaming(
            inputStream = ByteArrayInputStream(gzipBytes(xml)),
            targetChannels = targets,
            timeOffsetMinutes = 60,
            nowMs = nowMs,
            batchSize = 2
        ) { batch ->
            batches += batch
        }

        val allEmitted = batches.flatten()
        assertEquals(4, stats.programsEmitted)
        assertEquals(setOf("CT1.cz@HD", "custom.nova", "ru.first"), stats.matchedChannelIds)
        assertEquals(2, batches.size) // 2 + 2 with batchSize = 2

        val ct1 = allEmitted.first { it.channelTvgId == "CT1.cz@HD" && it.title == "Morning News" }
        assertEquals("News", ct1.category)
        assertEquals("TV-G", ct1.rating)
        val expectedStart = XmltvParser.parseXmltvTimestamp("20261231083000 +0000") + 60 * 60_000L
        assertEquals(expectedStart, ct1.startTimeMs)

        assertTrue(allEmitted.any { it.title == "Within 7 Day Window" })
        assertTrue(allEmitted.none { it.title == "Beyond 7 Day Safety Window" })

        val nova = allEmitted.first { it.channelTvgId == "custom.nova" }
        assertEquals("Classic Film", nova.title)

        val ru = allEmitted.first { it.channelTvgId == "ru.first" }
        assertEquals("Новости", ru.title)
    }

    @Test
    fun parseStreaming_handlesPlainXmlWithoutGzip() = runBlocking {
        val nowMs = XmltvParser.parseXmltvTimestamp("20261231090000 +0000")
        val targets = listOf(sampleChannel(1, "BBCWorld.uk", "BBC World News"))
        val xml = """
            <tv>
              <programme start="20261231090000 +0000" stop="20261231100000 +0000" channel="BBCWorld.uk">
                <title>World Business Report</title>
              </programme>
            </tv>
        """.trimIndent()

        val emitted = mutableListOf<EpgProgramEntity>()
        val stats = XmltvParser.parseStreaming(
            inputStream = ByteArrayInputStream(xml.toByteArray(Charsets.UTF_8)),
            targetChannels = targets,
            nowMs = nowMs
        ) { batch ->
            emitted.addAll(batch)
        }

        assertEquals(1, stats.programsEmitted)
        assertEquals(1, emitted.size)
        assertEquals("BBCWorld.uk", emitted.first().channelTvgId)
        assertEquals("World Business Report", emitted.first().title)
    }
}
