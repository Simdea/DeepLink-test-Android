package com.simdea.deeplinktester.core.diagnostics

import com.simdea.deeplinktester.core.network.MultiplatformUri
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AttributionDecoderTest {

    @Test
    fun `decodes standard UTM parameters`() {
        val url = "https://shop.example.com/deals?utm_source=google&utm_medium=cpc&utm_campaign=spring_sale&utm_term=shoes&utm_content=hero&utm_id=cid_42&ref=banner"
        val decoded = AttributionDecoder.decode(url)

        assertEquals("google", decoded.utm["utm_source"])
        assertEquals("cpc", decoded.utm["utm_medium"])
        assertEquals("spring_sale", decoded.utm["utm_campaign"])
        assertEquals("shoes", decoded.utm["utm_term"])
        assertEquals("hero", decoded.utm["utm_content"])
        assertEquals("cid_42", decoded.utm["utm_id"])
        assertEquals("banner", decoded.otherParams["ref"])
        assertTrue(decoded.doubleEncodedFlags.isEmpty())
    }

    @Test
    fun `decodes Branch parameters and exposes deeplink path candidate`() {
        val url = "https://example.app.link/abc?%24deeplink_path=product%2F42&%24android_url=https%3A%2F%2Fplay.google.com%2Fstore&%24fallback_url=https%3A%2F%2Fexample.com&~campaign=launch&~channel=email&~feature=sharing"
        val decoded = AttributionDecoder.decode(url)

        assertEquals("product/42", decoded.branch["\$deeplink_path"])
        assertEquals("https://play.google.com/store", decoded.branch["\$android_url"])
        assertEquals("https://example.com", decoded.branch["\$fallback_url"])
        assertEquals("launch", decoded.branch["~campaign"])
        assertEquals("email", decoded.branch["~channel"])
        assertEquals("sharing", decoded.branch["~feature"])

        val candidates = decoded.extractDeepLinkCandidates()
        assertTrue(candidates.any { it.first == "\$deeplink_path" && it.second == "product/42" })
        assertTrue(candidates.any { it.first == "\$android_url" && it.second == "https://play.google.com/store" })
    }

    @Test
    fun `decodes AppsFlyer OneLink and Adjust parameters`() {
        val afUrl = "https://app.onelink.me/1234?pid=meta_ads&c=retarget&af_dp=myapp%3A%2F%2Fcart%3Futm_source%3Dfb&deep_link_value=promo&deep_link_sub1=vip&deep_link_sub10=tier2"
        val decodedAf = AttributionDecoder.decode(afUrl)

        assertEquals("meta_ads", decodedAf.appsflyer["pid"])
        assertEquals("retarget", decodedAf.appsflyer["c"])
        assertEquals("myapp://cart?utm_source=fb", decodedAf.appsflyer["af_dp"])
        assertEquals("promo", decodedAf.appsflyer["deep_link_value"])
        assertEquals("vip", decodedAf.appsflyer["deep_link_sub1"])
        assertEquals("tier2", decodedAf.appsflyer["deep_link_sub10"])
        assertEquals(1, decodedAf.nestedUrls.size)
        assertEquals("af_dp", decodedAf.nestedUrls[0].sourceParam)
        assertEquals("fb", decodedAf.nestedUrls[0].utm["utm_source"])

        val adjUrl = "https://app.adjust.com/xyz?adj_t=abc123&adj_campaign=q4&adj_adgroup=vid1&adj_creative=c1&adj_deep_link=myapp%3A%2F%2Fhome"
        val decodedAdj = AttributionDecoder.decode(adjUrl)
        assertEquals("abc123", decodedAdj.adjust["adj_t"])
        assertEquals("q4", decodedAdj.adjust["adj_campaign"])
        assertEquals("vid1", decodedAdj.adjust["adj_adgroup"])
        assertEquals("c1", decodedAdj.adjust["adj_creative"])
        assertEquals("myapp://home", decodedAdj.adjust["adj_deep_link"])
        assertEquals(1, decodedAdj.nestedUrls.size)
    }

    @Test
    fun `recursively unwraps nested URLs up to maxDepth and detects double encoding`() {
        val level3 = "myapp://checkout?utm_campaign=nested_win"
        val level2 = "https://mid.example.com/go?redirect_uri=" + MultiplatformUri.percentEncode(level3)
        // Double-encode `link` parameter so raw query contains %253A%252F%252F
        val once = MultiplatformUri.percentEncode(level2)
        val twice = MultiplatformUri.percentEncode(once)
        val root = "https://wrap.example.com/?link=$twice"

        val decoded = AttributionDecoder.decode(root, maxDepth = 3)

        assertTrue(decoded.doubleEncodedFlags.contains("query_string"))
        assertTrue(decoded.doubleEncodedFlags.contains("param:link"))
        assertEquals(1, decoded.nestedUrls.size)
        val nestedLevel2 = decoded.nestedUrls[0]
        assertEquals("link", nestedLevel2.sourceParam)
        assertEquals(1, nestedLevel2.nestedUrls.size)
        val nestedLevel3 = nestedLevel2.nestedUrls[0]
        assertEquals("redirect_uri", nestedLevel3.sourceParam)
        assertEquals("nested_win", nestedLevel3.utm["utm_campaign"])
    }

    @Test
    fun `handles malformed percent encoding safely without throwing`() {
        val url = "https://example.com/item?bad=%ZZ&utm_source=newsletter%20test&partial=%2"
        val decoded = AttributionDecoder.decode(url)

        assertEquals("%ZZ", decoded.otherParams["bad"])
        assertEquals("newsletter test", decoded.utm["utm_source"])
        assertEquals("%2", decoded.otherParams["partial"])
        assertFalse(decoded.doubleEncodedFlags.contains("param:bad"))
    }
}
