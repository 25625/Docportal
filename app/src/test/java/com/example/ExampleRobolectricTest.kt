package com.example

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.example.portal.PortalConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @Test
    fun `app name and portal_url resource match specification`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("Document Portal", context.getString(R.string.app_name))
        assertEquals("https://testingsurya.freedev.app/docs/", context.getString(R.string.portal_url))
    }

    @Test
    fun `portal config distinguishes inline PDFs from dl=1 downloads and external hosts`() {
        val host = PortalConfig.extractHost("https://testingsurya.freedev.app/docs/")
        assertEquals("testingsurya.freedev.app", host)

        assertTrue(
            PortalConfig.isInlinePdfRequest(
                url = "https://testingsurya.freedev.app/docs/raw.php?p=spec-001",
                mimetype = "application/pdf",
                contentDisposition = "inline; filename=\"spec.pdf\"",
                portalHost = host
            )
        )

        assertFalse(
            PortalConfig.isInlinePdfRequest(
                url = "https://testingsurya.freedev.app/docs/raw.php?p=spec-001&dl=1",
                mimetype = "application/pdf",
                contentDisposition = "attachment; filename=\"spec.pdf\"",
                portalHost = host
            )
        )

        assertFalse(
            PortalConfig.isSamePortalHost(
                Uri.parse("https://example.com/page"),
                host
            )
        )
    }
}
