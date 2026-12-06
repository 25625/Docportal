package com.example.viewer.data

import android.util.Xml
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.StringReader
import java.util.Locale
import java.util.zip.ZipInputStream

/**
 * Pure built-in parsers for CSV, XLSX, DOCX, PPTX, ODT, ODS, ODP, RTF, JSON, MD, and TXT.
 * Uses Android's built-in ZipInputStream and XmlPullParser with strict memory limits.
 */
object DocumentParsers {

    private const val MAX_ZIP_ENTRY_BYTES = 16 * 1024 * 1024 // 16 MB per XML entry
    private const val MAX_ZIP_ENTRIES = 500
    private const val MAX_TABLE_ROWS = 2000
    private const val MAX_TABLE_COLS = 100

    fun parsePlainText(bytes: ByteArray): String {
        val raw = String(bytes, Charsets.UTF_8)
        val withoutBom = if (raw.startsWith("\uFEFF")) raw.substring(1) else raw
        return withoutBom.replace("\r\n", "\n").replace("\r", "\n")
    }

    fun formatJson(bytes: ByteArray): String {
        val raw = parsePlainText(bytes).trim()
        return try {
            when {
                raw.startsWith("{") -> JSONObject(raw).toString(2)
                raw.startsWith("[") -> JSONArray(raw).toString(2)
                else -> raw
            }
        } catch (_: Exception) {
            raw
        }
    }

    /**
     * RFC 4180 compliant CSV parser supporting quoted fields, escaped quotes, and embedded newlines.
     */
    fun parseCsv(bytes: ByteArray): List<SpreadsheetSheet> {
        val text = parsePlainText(bytes)
        val rows = mutableListOf<List<String>>()
        val currentRow = mutableListOf<String>()
        val cell = StringBuilder()
        var inQuotes = false
        var i = 0

        while (i < text.length && rows.size < MAX_TABLE_ROWS) {
            val c = text[i]
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < text.length && text[i + 1] == '"') {
                        cell.append('"')
                        i++
                    } else {
                        inQuotes = false
                    }
                } else {
                    cell.append(c)
                }
            } else {
                when (c) {
                    '"' -> inQuotes = true
                    ',' -> {
                        if (currentRow.size < MAX_TABLE_COLS) {
                            currentRow.add(cell.toString().trim())
                        }
                        cell.clear()
                    }
                    '\n' -> {
                        if (currentRow.size < MAX_TABLE_COLS) {
                            currentRow.add(cell.toString().trim())
                        }
                        cell.clear()
                        if (currentRow.any { it.isNotEmpty() }) {
                            rows.add(currentRow.toList())
                        }
                        currentRow.clear()
                    }
                    else -> cell.append(c)
                }
            }
            i++
        }

        if (cell.isNotEmpty() || currentRow.isNotEmpty()) {
            if (currentRow.size < MAX_TABLE_COLS) {
                currentRow.add(cell.toString().trim())
            }
            if (currentRow.any { it.isNotEmpty() }) {
                rows.add(currentRow.toList())
            }
        }

        return listOf(SpreadsheetSheet(name = "CSV", rows = rows))
    }

    /**
     * Parses XLSX spreadsheets using ZipInputStream + XmlPullParser.
     */
    fun parseXlsx(bytes: ByteArray): List<SpreadsheetSheet> {
        val entries = extractZipXmlEntries(bytes) { name ->
            name == "xl/sharedStrings.xml" ||
                name == "xl/workbook.xml" ||
                name == "xl/_rels/workbook.xml.rels" ||
                (name.startsWith("xl/worksheets/sheet") && name.endsWith(".xml"))
        }

        val sharedStrings = entries["xl/sharedStrings.xml"]?.let { parseXlsxSharedStrings(it) } ?: emptyList()
        val relMap = entries["xl/_rels/workbook.xml.rels"]?.let { parseWorkbookRels(it) } ?: emptyMap()
        val orderedSheets = entries["xl/workbook.xml"]?.let { parseWorkbookSheets(it, relMap) } ?: emptyList()

        val result = mutableListOf<SpreadsheetSheet>()
        if (orderedSheets.isNotEmpty()) {
            for ((sheetName, targetPath) in orderedSheets) {
                val xml = entries[targetPath] ?: continue
                val rows = parseXlsxWorksheet(xml, sharedStrings)
                result.add(SpreadsheetSheet(name = sheetName, rows = rows))
            }
        }

        if (result.isEmpty()) {
            val sheetEntries = entries.filterKeys {
                it.startsWith("xl/worksheets/sheet") && it.endsWith(".xml")
            }.entries.sortedBy { extractTrailingNumber(it.key) }

            sheetEntries.forEachIndexed { idx, (_, xml) ->
                val rows = parseXlsxWorksheet(xml, sharedStrings)
                result.add(SpreadsheetSheet(name = "Sheet ${idx + 1}", rows = rows))
            }
        }

        return result
    }

    private fun parseXlsxSharedStrings(xml: String): List<String> {
        val list = mutableListOf<String>()
        val parser = newXmlParser(xml)
        var inSi = false
        val current = StringBuilder()
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    val local = parser.name.substringAfter(':')
                    if (local == "si") {
                        inSi = true
                        current.clear()
                    } else if (inSi && local == "t") {
                        current.append(parser.nextText())
                    }
                }
                XmlPullParser.END_TAG -> {
                    if (parser.name.substringAfter(':') == "si" && inSi) {
                        list.add(current.toString())
                        inSi = false
                    }
                }
            }
            event = parser.next()
        }
        return list
    }

    private fun parseWorkbookRels(xml: String): Map<String, String> {
        val map = mutableMapOf<String, String>()
        val parser = newXmlParser(xml)
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG && parser.name.substringAfter(':') == "Relationship") {
                val id = parser.getAttributeValue(null, "Id")
                val target = parser.getAttributeValue(null, "Target")
                if (!id.isNullOrBlank() && !target.isNullOrBlank()) {
                    val normalized = target.trimStart('/').let {
                        if (it.startsWith("xl/")) it else "xl/$it"
                    }
                    map[id] = normalized
                }
            }
            event = parser.next()
        }
        return map
    }

    private fun parseWorkbookSheets(
        xml: String,
        relMap: Map<String, String>
    ): List<Pair<String, String>> {
        val list = mutableListOf<Pair<String, String>>()
        val parser = newXmlParser(xml)
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG && parser.name.substringAfter(':') == "sheet") {
                val name = parser.getAttributeValue(null, "name") ?: "Sheet ${list.size + 1}"
                var rId: String? = null
                for (i in 0 until parser.attributeCount) {
                    val attrName = parser.getAttributeName(i)
                    if (attrName == "id" || attrName.endsWith(":id")) {
                        rId = parser.getAttributeValue(i)
                        break
                    }
                }
                val target = rId?.let { relMap[it] }
                if (target != null) {
                    list.add(name to target)
                }
            }
            event = parser.next()
        }
        return list
    }

    private fun parseXlsxWorksheet(
        xml: String,
        sharedStrings: List<String>
    ): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        val parser = newXmlParser(xml)
        var currentRow: MutableList<String>? = null
        var currentCellType: String? = null
        var currentColIndex = 0
        val cellBuffer = StringBuilder()
        var inCell = false

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT && rows.size < MAX_TABLE_ROWS) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    when (parser.name.substringAfter(':')) {
                        "row" -> {
                            currentRow = mutableListOf()
                            currentColIndex = 0
                        }
                        "c" -> {
                            inCell = true
                            currentCellType = parser.getAttributeValue(null, "t")
                            val ref = parser.getAttributeValue(null, "r")
                            currentColIndex = ref?.let { columnRefToIndex(it) } ?: currentColIndex
                            cellBuffer.clear()
                        }
                        "v" -> {
                            if (inCell) {
                                val rawVal = parser.nextText()
                                val decoded = when (currentCellType) {
                                    "s" -> rawVal.toIntOrNull()?.let { idx ->
                                        sharedStrings.getOrElse(idx) { rawVal }
                                    } ?: rawVal
                                    "b" -> if (rawVal == "1") "TRUE" else "FALSE"
                                    else -> rawVal
                                }
                                cellBuffer.append(decoded)
                            }
                        }
                        "t" -> {
                            if (inCell) {
                                cellBuffer.append(parser.nextText())
                            }
                        }
                    }
                }
                XmlPullParser.END_TAG -> {
                    when (parser.name.substringAfter(':')) {
                        "c" -> {
                            val row = currentRow
                            if (inCell && row != null && currentColIndex in 0 until MAX_TABLE_COLS) {
                                while (row.size <= currentColIndex) {
                                    row.add("")
                                }
                                row[currentColIndex] = cellBuffer.toString().trim()
                                currentColIndex++
                            }
                            inCell = false
                        }
                        "row" -> {
                            val row = currentRow
                            if (row != null && row.any { it.isNotEmpty() }) {
                                rows.add(row.toList())
                            }
                            currentRow = null
                        }
                    }
                }
            }
            event = parser.next()
        }
        return rows
    }

    private fun columnRefToIndex(cellRef: String): Int {
        var col = 0
        for (ch in cellRef) {
            if (ch in 'A'..'Z') {
                col = col * 26 + (ch - 'A' + 1)
            } else if (ch in 'a'..'z') {
                col = col * 26 + (ch - 'a' + 1)
            } else {
                break
            }
        }
        return (col - 1).coerceAtLeast(0)
    }

    /**
     * Parses DOCX (word/document.xml) into clean structured plain text.
     */
    fun parseDocx(bytes: ByteArray): String {
        val entries = extractZipXmlEntries(bytes) { it == "word/document.xml" }
        val xml = entries["word/document.xml"] ?: return ""
        val parser = newXmlParser(xml)
        val out = StringBuilder()
        var inTableCell = false
        var event = parser.eventType

        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    when (parser.name.substringAfter(':')) {
                        "t" -> out.append(parser.nextText())
                        "tab" -> out.append("\t")
                        "br", "cr" -> out.append("\n")
                        "tc" -> inTableCell = true
                    }
                }
                XmlPullParser.END_TAG -> {
                    when (parser.name.substringAfter(':')) {
                        "p" -> if (!inTableCell) out.append("\n\n") else out.append(" ")
                        "tc" -> {
                            inTableCell = false
                            out.append("  |  ")
                        }
                        "tr" -> out.append("\n")
                    }
                }
            }
            event = parser.next()
        }

        return collapseExcessNewlines(out.toString())
    }

    /**
     * Parses PPTX slides (ppt/slides/slideN.xml) into slide-ordered readable text.
     */
    fun parsePptx(bytes: ByteArray): String {
        val entries = extractZipXmlEntries(bytes) { name ->
            name.startsWith("ppt/slides/slide") && name.endsWith(".xml")
        }
        val sortedSlides = entries.entries.sortedBy { extractTrailingNumber(it.key) }
        val out = StringBuilder()

        sortedSlides.forEachIndexed { idx, (_, xml) ->
            val slideText = extractPptxSlideText(xml)
            out.append("── Slide ${idx + 1} ──\n")
            if (slideText.isBlank()) {
                out.append("(No text content on this slide)\n\n")
            } else {
                out.append(slideText).append("\n\n")
            }
        }
        return collapseExcessNewlines(out.toString())
    }

    private fun extractPptxSlideText(xml: String): String {
        val parser = newXmlParser(xml)
        val sb = StringBuilder()
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    when (parser.name.substringAfter(':')) {
                        "t" -> sb.append(parser.nextText())
                        "br" -> sb.append("\n")
                    }
                }
                XmlPullParser.END_TAG -> {
                    if (parser.name.substringAfter(':') == "p") {
                        sb.append("\n")
                    }
                }
            }
            event = parser.next()
        }
        return collapseExcessNewlines(sb.toString())
    }

    /**
     * Parses OpenDocument files (ODT / ODS / ODP) from content.xml via XmlPullParser.
     */
    fun parseOdf(bytes: ByteArray, kind: DocumentKind): String {
        val entries = extractZipXmlEntries(bytes) { it == "content.xml" }
        val xml = entries["content.xml"] ?: return ""
        val parser = newXmlParser(xml)
        val out = StringBuilder()
        var slideIndex = 0
        var inTableCell = false
        var cellHasContent = false

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    when (parser.name.substringAfter(':')) {
                        "page" -> {
                            if (kind == DocumentKind.ODP) {
                                slideIndex++
                                val pageName = parser.getAttributeValue(null, "name")
                                    ?: "Slide $slideIndex"
                                out.append("── $pageName ──\n")
                            }
                        }
                        "table" -> {
                            if (kind == DocumentKind.ODS) {
                                val sheetName = parser.getAttributeValue(null, "name") ?: "Sheet"
                                out.append("── $sheetName ──\n")
                            }
                        }
                        "table-cell" -> {
                            inTableCell = true
                            cellHasContent = false
                        }
                        "tab" -> out.append("\t")
                        "line-break" -> out.append("\n")
                        "s" -> out.append(" ")
                    }
                }
                XmlPullParser.TEXT -> {
                    val txt = parser.text
                    if (!txt.isNullOrEmpty()) {
                        out.append(txt)
                        if (inTableCell) cellHasContent = true
                    }
                }
                XmlPullParser.END_TAG -> {
                    when (parser.name.substringAfter(':')) {
                        "h", "p" -> {
                            if (!inTableCell) {
                                out.append("\n\n")
                            } else if (cellHasContent) {
                                out.append(" ")
                            }
                        }
                        "table-cell" -> {
                            if (cellHasContent) out.append(" | ")
                            inTableCell = false
                        }
                        "table-row" -> out.append("\n")
                        "table" -> if (kind == DocumentKind.ODS) out.append("\n")
                        "page" -> if (kind == DocumentKind.ODP) out.append("\n\n")
                    }
                }
            }
            event = parser.next()
        }
        return collapseExcessNewlines(out.toString())
    }

    /**
     * Clean RTF text extractor handling groups, ignored header/font/color destinations,
     * hex escapes, and Unicode escapes.
     */
    fun parseRtf(bytes: ByteArray): String {
        val rtf = String(bytes, Charsets.ISO_8859_1)
        val out = StringBuilder()
        val skipDestinations = setOf(
            "fonttbl", "colortbl", "stylesheet", "info", "pict", "object",
            "header", "footer", "headerl", "headerr", "footerl", "footerr",
            "footnote", "themedata", "colorschememapping", "datastore", "xmlnstbl"
        )
        val skipStack = ArrayDeque<Boolean>()
        var skipping = false
        var i = 0

        while (i < rtf.length) {
            val c = rtf[i]
            when (c) {
                '{' -> {
                    skipStack.addLast(skipping)
                    i++
                }
                '}' -> {
                    skipping = if (skipStack.isNotEmpty()) skipStack.removeLast() else false
                    i++
                }
                '\\' -> {
                    i++
                    if (i >= rtf.length) break
                    val next = rtf[i]
                    when {
                        next == '\\' || next == '{' || next == '}' -> {
                            if (!skipping) out.append(next)
                            i++
                        }
                        next == '~' -> {
                            if (!skipping) out.append(' ')
                            i++
                        }
                        next == '*' -> {
                            skipping = true
                            i++
                        }
                        next == '\'' -> {
                            // Hex escape \'hh
                            if (i + 2 < rtf.length) {
                                val hex = rtf.substring(i + 1, i + 3)
                                val code = hex.toIntOrNull(16)
                                if (code != null && !skipping) {
                                    out.append(code.toChar())
                                }
                                i += 3
                            } else {
                                i++
                            }
                        }
                        next == '\n' || next == '\r' -> {
                            if (!skipping) out.append('\n')
                            i++
                        }
                        next.isLetter() -> {
                            val wordStart = i
                            while (i < rtf.length && rtf[i].isLetter()) i++
                            val word = rtf.substring(wordStart, i).lowercase(Locale.US)
                            val paramStart = i
                            if (i < rtf.length && (rtf[i] == '-' || rtf[i].isDigit())) {
                                i++
                                while (i < rtf.length && rtf[i].isDigit()) i++
                            }
                            val param = rtf.substring(paramStart, i)
                            if (i < rtf.length && rtf[i] == ' ') i++

                            if (word in skipDestinations) {
                                skipping = true
                            } else if (!skipping) {
                                when (word) {
                                    "par", "line" -> out.append('\n')
                                    "tab" -> out.append('\t')
                                    "u" -> {
                                        val code = param.toIntOrNull()
                                        if (code != null) {
                                            val unicodeChar = if (code < 0) code + 65536 else code
                                            out.append(unicodeChar.toChar())
                                            // Skip fallback replacement char if present
                                            if (i < rtf.length && rtf[i] != '\\' && rtf[i] != '{' && rtf[i] != '}') {
                                                i++
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        else -> i++
                    }
                }
                '\r', '\n' -> i++
                else -> {
                    if (!skipping) out.append(c)
                    i++
                }
            }
        }
        return collapseExcessNewlines(out.toString())
    }

    private fun extractZipXmlEntries(
        bytes: ByteArray,
        predicate: (String) -> Boolean
    ): Map<String, String> {
        val result = mutableMapOf<String, String>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
            var entryCount = 0
            var entry = zis.nextEntry
            while (entry != null && entryCount < MAX_ZIP_ENTRIES) {
                entryCount++
                val name = entry.name
                if (!entry.isDirectory && predicate(name)) {
                    val baos = ByteArrayOutputStream()
                    val buf = ByteArray(8192)
                    var total = 0
                    var read = zis.read(buf)
                    while (read != -1 && total < MAX_ZIP_ENTRY_BYTES) {
                        val toWrite = minOf(read, MAX_ZIP_ENTRY_BYTES - total)
                        baos.write(buf, 0, toWrite)
                        total += toWrite
                        read = zis.read(buf)
                    }
                    result[name] = baos.toString(Charsets.UTF_8.name())
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        return result
    }

    private fun newXmlParser(xml: String): XmlPullParser {
        return Xml.newPullParser().apply {
            setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
            setInput(StringReader(xml))
        }
    }

    private fun extractTrailingNumber(path: String): Int {
        val match = Regex("(\\d+)\\.xml$", RegexOption.IGNORE_CASE).find(path)
        return match?.groupValues?.getOrNull(1)?.toIntOrNull() ?: Int.MAX_VALUE
    }

    private fun collapseExcessNewlines(input: String): String {
        return input
            .replace("\r\n", "\n")
            .replace(Regex("[ \t]+\n"), "\n")
            .replace(Regex("\n{3,}"), "\n\n")
            .trim()
    }
}
