package com.example

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.example.portal.PortalConfig
import com.example.viewer.data.DocumentFormatDetector
import com.example.viewer.data.DocumentKind
import com.example.viewer.data.DocumentParsers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @Test
    fun `app name matches Document Portal`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("Document Portal", context.getString(R.string.app_name))
    }

    @Test
    fun `portal config strictly enforces host allowlist and extracts view slug`() {
        val viewUri = Uri.parse("https://testingsurya.freedev.app/docs/view.php?p=quarterly-report-2026")
        assertTrue(PortalConfig.isAllowedPortalUrl(viewUri))
        assertEquals("quarterly-report-2026", PortalConfig.extractViewSlug(viewUri))

        val externalUri = Uri.parse("https://evil.example.com/docs/view.php?p=abc")
        assertFalse(PortalConfig.isAllowedPortalUrl(externalUri))
        assertNull(PortalConfig.extractViewSlug(externalUri))

        val cleartextUri = Uri.parse("http://testingsurya.freedev.app/docs/")
        assertFalse(PortalConfig.isAllowedPortalUrl(cleartextUri))

        val downloadUri = Uri.parse("https://testingsurya.freedev.app/docs/raw.php?p=abc&dl=1")
        assertTrue(PortalConfig.isBlockedDownloadUrl(downloadUri))
    }

    @Test
    fun `format detector classifies modern and legacy formats accurately`() {
        assertEquals(DocumentKind.PDF, DocumentFormatDetector.detectKind(filename = "file.pdf"))
        assertEquals(DocumentKind.HTML, DocumentFormatDetector.detectKind(filename = "index.html"))
        assertEquals(DocumentKind.XLSX, DocumentFormatDetector.detectKind(filename = "budget.xlsx"))
        assertEquals(DocumentKind.DOCX, DocumentFormatDetector.detectKind(filename = "policy.docx"))
        assertEquals(DocumentKind.LEGACY_BINARY, DocumentFormatDetector.detectKind(filename = "old.doc"))
        assertEquals(DocumentKind.LEGACY_BINARY, DocumentFormatDetector.detectKind(filename = "old.xls"))
        assertEquals(DocumentKind.LEGACY_BINARY, DocumentFormatDetector.detectKind(filename = "old.ppt"))
    }

    @Test
    fun `parsers decode CSV, JSON, and RTF cleanly`() {
        val csvSheets = DocumentParsers.parseCsv("Name,Role\n\"Alice, M\",Admin\nBob,Viewer".toByteArray())
        assertEquals(1, csvSheets.size)
        assertEquals(3, csvSheets[0].rows.size)
        assertEquals("Alice, M", csvSheets[0].rows[1][0])

        val prettyJson = DocumentParsers.formatJson("""{"portal":"docs","secure":true}""".toByteArray())
        assertTrue(prettyJson.contains("\"portal\""))
        assertTrue(prettyJson.contains("\n"))

        val rtfText = DocumentParsers.parseRtf("""{\rtf1\ansi{\fonttbl\f0 Arial;}Hello \b World\b0\par Line 2}""".toByteArray())
        assertTrue(rtfText.contains("Hello"))
        assertTrue(rtfText.contains("Line 2"))
    }
}
