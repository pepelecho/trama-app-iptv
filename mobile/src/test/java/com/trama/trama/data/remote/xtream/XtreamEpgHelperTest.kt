package com.trama.trama.data.remote.xtream

import org.junit.Assert.assertEquals
import org.junit.Test

class XtreamEpgHelperTest {

    @Test
    fun buildXmlTvUrl_usesXtreamCodesEndpoint() {
        val url = XtreamEpgHelper.buildXmlTvUrl(
            serverUrl = "http://example.com:8080",
            username = "user",
            password = "pass"
        )

        assertEquals(
            "http://example.com:8080/xmltv.php?username=user&password=pass",
            url
        )
    }
}
