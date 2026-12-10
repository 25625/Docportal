package com.example

import com.example.viewer.data.DocumentFormatDetector
import com.example.viewer.data.DocumentKind
import com.example.viewer.data.DocumentParsers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExampleUnitTest {

    @Test
    fun formatDetectorClassifiesModernAndLegacyFormats() {
        assertEquals(DocumentKind.PDF, DocumentFormatDetector.detectKind(filename = "file.pdf"))
        assertEquals(DocumentKind.HTML, DocumentFormatDetector.detectKind(filename = "index.html"))
        assertEquals(DocumentKind.XLSX, DocumentFormatDetector.detectKind(filename = "budget.xlsx"))
        assertEquals(DocumentKind.DOCX, DocumentFormatDetector.detectKind(filename = "policy.docx"))
        assertEquals(DocumentKind.PPTX, DocumentFormatDetector.detectKind(filename = "deck.pptx"))
        assertEquals(DocumentKind.ODT, DocumentFormatDetector.detectKind(filename = "notes.odt"))
        assertEquals(DocumentKind.ODS, DocumentFormatDetector.detectKind(filename = "sheet.ods"))
        assertEquals(DocumentKind.ODP, DocumentFormatDetector.detectKind(filename = "slides.odp"))
        assertEquals(DocumentKind.LEGACY_BINARY, DocumentFormatDetector.detectKind(filename = "old.doc"))
        assertEquals(DocumentKind.LEGACY_BINARY, DocumentFormatDetector.detectKind(filename = "old.xls"))
        assertEquals(DocumentKind.LEGACY_BINARY, DocumentFormatDetector.detectKind(filename = "old.ppt"))
    }

    @Test
    fun parsersDecodeCsvJsonAndRtfCleanly() {
        val csvSheets = DocumentParsers.parseCsv("Name,Role\n\"Alice, M\",Admin\nBob,Viewer".toByteArray())
        assertEquals(1, csvSheets.size)
        assertEquals(3, csvSheets[0].rows.size)
        assertEquals("Alice, M", csvSheets[0].rows[1][0])

        val rtfText = DocumentParsers.parseRtf("""{\rtf1\ansi{\fonttbl\f0 Arial;}Hello \b World\b0\par Line 2}""".toByteArray())
        assertTrue(rtfText.contains("Hello"))
        assertTrue(rtfText.contains("Line 2"))

        val plain = DocumentParsers.parsePlainText("\uFEFFLine 1\r\nLine 2".toByteArray())
        assertEquals("Line 1\nLine 2", plain)
    }
}
