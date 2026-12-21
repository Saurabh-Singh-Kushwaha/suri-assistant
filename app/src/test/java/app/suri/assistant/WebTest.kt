package app.suri.assistant

import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebTest {
    private val wiki = """{"batchcomplete":"","query":{"pages":{
        "111":{"pageid":111,"title":"Black hole (disambiguation)","index":2,"extract":"Other uses."},
        "222":{"pageid":222,"title":"Black hole","index":1,"extract":"A black hole is a region of spacetime where gravity is so strong that nothing can escape from it."}}}}"""

    @Test fun wikiPicksBestRankedPage() {
        val a = Web.parseWiki(wiki)!!
        assertTrue(a.startsWith("A black hole is a region"))
        assertTrue(a.contains("https://en.wikipedia.org/wiki/Black_hole"))
    }

    @Test fun wikiNoResults() {
        assertNull(Web.parseWiki("""{"batchcomplete":""}"""))
    }

    @Test fun ddgAbstractAndAnswer() {
        val a = Web.parseDdg("""{"Answer":"","AbstractText":"Albert Einstein was a physicist.","AbstractSource":"Wikipedia","AbstractURL":"https://en.wikipedia.org/wiki/Albert_Einstein"}""")!!
        assertTrue(a.startsWith("Albert Einstein was a physicist."))
        assertTrue(a.contains("Source: Wikipedia"))
        assertEquals("42", Web.parseDdg("""{"Answer":"42","AbstractText":""}"""))
        assertNull(Web.parseDdg("""{"Answer":"","AbstractText":"","Definition":""}"""))
        // DDG sometimes returns Answer as an object
        assertNull(Web.parseDdg("""{"Answer":{"x":1},"AbstractText":""}"""))
    }

    @Test fun answerFallsBackToWikipedia() {
        val r = Web.answer("what is a black hole") { url ->
            if (url.contains("duckduckgo")) """{"AbstractText":""}""" else wiki
        }
        assertTrue(r.startsWith("A black hole is a region"))
    }

    @Test fun answerOfflineAndNotFound() {
        assertEquals(Web.OFFLINE, Web.answer("anything") { throw IOException("down") })
        val r = Web.answer("zzzxqj") { """{"AbstractText":""}""" }
        assertTrue(r.contains("google zzzxqj"))
    }

    @Test fun weather() {
        val geo = """{"results":[{"name":"Delhi","latitude":28.65,"longitude":77.23,"country":"India","admin1":"Delhi"}]}"""
        val cur = """{"current_units":{"temperature_2m":"°C","wind_speed_10m":"km/h"},"current":{"temperature_2m":14.3,"apparent_temperature":12.6,"relative_humidity_2m":70,"weather_code":3,"wind_speed_10m":5.2}}"""
        val r = Web.weather("Delhi") { u -> if (u.contains("geocoding")) geo else cur }
        assertEquals("Delhi, India: 14°C (feels like 13°C), overcast, humidity 70%, wind 5 km/h.", r)
        assertTrue(Web.weather("qqq") { """{}""" }.contains("couldn't find a place"))
        assertEquals(Web.OFFLINE, Web.weather("Delhi") { throw IOException() })
    }

    @Test fun shorten() {
        val long = "Sentence one is here. ".repeat(40)
        val s = Web.shorten(long)
        assertTrue(s.length <= 421 && s.endsWith("."))
    }
}
