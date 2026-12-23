package app.suri.assistant

import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebTest {
    private val html = """
      <div class="result results_links results_links_deep web-result ">
        <h2 class="result__title">
          <a rel="nofollow" class="result__a" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fen.example.org%2Fblack_hole&amp;rut=abc">Black hole - Example</a>
        </h2>
        <a class="result__snippet" href="//duckduckgo.com/l/?uddg=x">A <b>black hole</b> is a region of spacetime where gravity is so strong &amp; nothing escapes.</a>
      </div>
      <div class="result results_links">
        <h2 class="result__title">
          <a rel="nofollow" class="result__a" href="https://second.example.com/page">Second result</a>
        </h2>
      </div>
      <div class="result result--ad"><a class="result__a" href="//duckduckgo.com/y.js?ad_provider=x">Sponsored</a></div>
    """

    @Test fun parsesSearchResults() {
        val hits = Web.parseResults(html)
        assertEquals(2, hits.size)                       // the ad is dropped
        assertEquals("Black hole - Example", hits[0].title)
        assertEquals("https://en.example.org/black_hole", hits[0].url)
        assertTrue(hits[0].snippet.startsWith("A black hole is a region"))
        assertTrue(hits[0].snippet.contains("strong & nothing"))
        assertEquals("", hits[1].snippet)
    }

    @Test fun searchFormatsAnswer() {
        val r = Web.search("black hole") { html }
        assertTrue(r.startsWith("Here's what I found for “black hole”:"))
        assertTrue(r.contains("1. Black hole - Example"))
        assertTrue(r.contains("https://second.example.com/page"))
    }

    @Test fun searchOfflineBlockedAndNoWikipedia() {
        assertEquals(Web.OFFLINE, Web.search("anything") { throw IOException("down") })
        val blocked = Web.search("zzz") { "<html>captcha</html>" }
        assertTrue(blocked.contains("google zzz"))
        val urls = ArrayList<String>()
        Web.search("x") { u -> urls.add(u); html }
        assertTrue(urls.size == 1 && urls[0].contains("duckduckgo") && !urls[0].contains("wikipedia"))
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
