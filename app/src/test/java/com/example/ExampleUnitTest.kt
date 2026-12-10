package com.example

import com.example.portal.PortalConfig
import org.junit.Assert.assertEquals
import org.junit.Test

class ExampleUnitTest {

    @Test
    fun userAgentAndRetryConstantsAreConfigured() {
        assertEquals(" DocumentPortalApp/1.0", PortalConfig.USER_AGENT_SUFFIX)
        assertEquals("app://retry", PortalConfig.RETRY_SCHEME_URL)
        assertEquals("file:///android_asset/offline.html", PortalConfig.OFFLINE_ASSET_URL)
    }
}
