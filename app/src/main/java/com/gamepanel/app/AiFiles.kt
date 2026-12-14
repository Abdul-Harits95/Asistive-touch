package com.gamepanel.app

import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Satu file hasil buatan AI: nama dan isi (teks; untuk docx/xlsx/pdf isinya diubah ke format aslinya saat disimpan). */
class AiOutFile(val name: String, val content: String)

/**
 * Mengubah jawaban AI yang berisi blok [[FILE: nama.ext]] ... [[/FILE]] menjadi file sungguhan.
 * Teks apa pun (txt, md, csv, json, html, kode) disimpan apa adanya. Word (.docx), Excel (.xlsx), dan PDF
 * dibuat langsung di HP tanpa pustaka tambahan.
 */
object AiFiles {

    class Parsed(val text: String, val files: List<AiOutFile>)
    class Saved(val uri: Uri, val where: String)

    private val BLOCK = Regex(
        "\\[\\[FILE:\\s*([^\\]\\n]+?)\\s*\\]\\][ \\t]*\\r?\\n?(.*?)(?:\\[\\[/FILE\\]\\]|\\z)",
        RegexOption.DOT_MATCHES_ALL
    )

    private val MIMES = mapOf(
        "pdf" to "application/pdf",
        "docx" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "xlsx" to "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "txt" to "text/plain",
        "csv" to "text/csv",
        "json" to "application/json",
        "html" to "text/html",
        "htm" to "text/html",
        "xml" to "text/xml"
    )

    // ---------- baca jawaban AI ----------
    fun parse(reply: String): Parsed {
        val files = ArrayList<AiOutFile>()
        val text = BLOCK.replace(reply) { m ->
            files.add(AiOutFile(safeName(m.groupValues[1]), unfence(m.groupValues[2])))
            ""
        }.replace(Regex("\n{3,}"), "\n\n").trim()
        return Parsed(text, files)
    }

    // Model kadang tetap membungkus isi dengan pagar kode ```
    private fun unfence(s: String): String {
        var t = s.trim('\n', '\r')
        val lines = t.lines()
        if (lines.size >= 2 && lines.first().trim().startsWith("```")) {
            var rest = lines.drop(1)
            if (rest.isNotEmpty() && rest.last().trim() == "```") rest = rest.dropLast(1)
            t = rest.joinToString("\n")
        }
        return t.trimEnd()
    }

    fun safeName(raw: String): String {
        var n = raw.trim().trim('"', '\'', '`')
            .replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_")
            .trim().trim('.')
        if (n.isEmpty()) n = "hasil"
        if (!n.contains('.')) n += ".txt"
        if (n.length > 80) {
            val e = n.substringAfterLast('.', "")
            n = n.take(70) + if (e.isNotEmpty() && e.length < 8) ".$e" else ""
        }
        return n
    }

    fun ext(name: String) = name.substringAfterLast('.', "").lowercase()

    fun kind(name: String): String = when (val e = ext(name)) {
        "docx" -> "Dokumen Word (.docx)"
        "xlsx" -> "Spreadsheet Excel (.xlsx)"
        "pdf" -> "Dokumen PDF"
        "" -> "File"
        else -> "File .$e"
    }

    private fun saveMime(name: String) = MIMES[ext(name)] ?: "application/octet-stream"
    private fun viewMime(name: String) = MIMES[ext(name)] ?: "text/plain"

    // ---------- isi file ----------
    fun bytes(f: AiOutFile): ByteArray = when (ext(f.name)) {
        "docx" -> docx(f.content)
        "xlsx" -> xlsx(f.content)
        "pdf" -> pdf(f.content)
        "csv" -> ("\uFEFF" + f.content).toByteArray(Charsets.UTF_8) // BOM supaya Excel membaca huruf berakses
        else -> f.content.toByteArray(Charsets.UTF_8)
    }

    private fun clean(s: String) = s.filter { it >= ' ' || it == '\t' || it == '\n' || it == '\r' }
    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    private fun zip(entries: List<Pair<String, String>>): ByteArray {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { z ->
            for ((n, c) in entries) {
                z.putNextEntry(ZipEntry(n))
                z.write(c.toByteArray(Charsets.UTF_8))
                z.closeEntry()
            }
        }
        return bos.toByteArray()
    }

    private const val XML = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
    private const val CT = "http://schemas.openxmlformats.org/package/2006/content-types"
    private const val RELS = "http://schemas.openxmlformats.org/package/2006/relationships"
    private const val OD = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"

    // Markdown ringan -> teks polos
    private fun plainInline(t: String) = t
        .replace(Regex("\\[([^\\]]+)\\]\\(([^)\\s]+)\\)"), "$1 ($2)")
        .replace("`", "")

    // ---------- Word ----------
    private fun runs(text: String, bold: Boolean, size: Int?, mono: Boolean = false): String {
        val sb = StringBuilder()
        fun run(t: String, b: Boolean) {
            if (t.isEmpty()) return
            sb.append("<w:r><w:rPr>")
            if (mono) sb.append("<w:rFonts w:ascii=\"Consolas\" w:hAnsi=\"Consolas\" w:cs=\"Consolas\"/>")
            if (b) sb.append("<w:b/>")
            if (size != null) sb.append("<w:sz w:val=\"$size\"/>")
            sb.append("</w:rPr><w:t xml:space=\"preserve\">").append(esc(t)).append("</w:t></w:r>")
        }
        var pos = 0
        for (m in Regex("\\*\\*(.+?)\\*\\*").findAll(text)) {
            run(text.substring(pos, m.range.first), bold)
            run(m.groupValues[1], true)
            pos = m.range.last + 1
        }
        run(text.substring(pos), bold)
        return sb.toString()
    }

    private fun para(inner: String, props: String = "") =
        "<w:p>" + (if (props.isNotEmpty()) "<w:pPr>$props</w:pPr>" else "") + inner + "</w:p>"

    private val H_RE = Regex("^(#{1,6})\\s+(.*?)\\s*#*$")
    private val B_RE = Regex("^[-*+•]\\s+(.*)$")

    private fun docx(md: String): ByteArray {
        val body = StringBuilder()
        var inCode = false
        for (raw in clean(md).replace("\r\n", "\n").split("\n")) {
            val line = raw.trimEnd()
            val t = line.trim()
            if (t.startsWith("```")) { inCode = !inCode; continue }
            if (inCode) { body.append(para(runs(line, false, 20, true))); continue }
            if (t.isEmpty()) { body.append(para("")); continue }
            val h = H_RE.find(t)
            val b = B_RE.find(t)
            when {
                h != null -> {
                    val size = when (h.groupValues[1].length) { 1 -> 40; 2 -> 32; 3 -> 28; else -> 24 }
                    body.append(para(runs(plainInline(h.groupValues[2]), true, size), "<w:spacing w:before=\"240\" w:after=\"80\"/>"))
                }
                b != null -> body.append(para(runs("•  " + plainInline(b.groupValues[1]), false, null), "<w:ind w:left=\"360\" w:hanging=\"240\"/>"))
                t.startsWith("|") && t.count { it == '|' } >= 2 -> {
                    if (t.all { it == '|' || it == '-' || it == ':' || it == ' ' }) continue
                    body.append(para(runs(t.trim('|').split("|").joinToString("   |   ") { it.trim() }, false, null)))
                }
                else -> body.append(para(runs(plainInline(t), false, null)))
            }
        }
        val doc = XML + "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>" +
            body +
            "<w:sectPr><w:pgSz w:w=\"11906\" w:h=\"16838\"/>" +
            "<w:pgMar w:top=\"1134\" w:right=\"1134\" w:bottom=\"1134\" w:left=\"1134\" w:header=\"708\" w:footer=\"708\" w:gutter=\"0\"/></w:sectPr>" +
            "</w:body></w:document>"
        return zip(
            listOf(
                "[Content_Types].xml" to XML + "<Types xmlns=\"$CT\"><Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>" +
                    "<Default Extension=\"xml\" ContentType=\"application/xml\"/>" +
                    "<Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/></Types>",
                "_rels/.rels" to XML + "<Relationships xmlns=\"$RELS\"><Relationship Id=\"rId1\" Type=\"$OD/officeDocument\" Target=\"word/document.xml\"/></Relationships>",
                "word/document.xml" to doc
            )
        )
    }

    // ---------- Excel ----------
    private val NUM = Regex("^-?(0|[1-9]\\d*)(\\.\\d+)?$")

    private fun colName(i: Int): String {
        var n = i
        val sb = StringBuilder()
        do {
            sb.insert(0, 'A' + n % 26)
            n = n / 26 - 1
        } while (n >= 0)
        return sb.toString()
    }

    private fun parseCsv(s: String): List<List<String>> {
        val first = s.lineSequence().firstOrNull { it.isNotBlank() } ?: ""
        val delim = listOf(',', ';', '\t').maxByOrNull { d -> first.count { it == d } }
            ?.takeIf { first.contains(it) } ?: ','
        val rows = ArrayList<List<String>>()
        var row = ArrayList<String>()
        val cur = StringBuilder()
        var quoted = false
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (quoted) {
                if (c == '"') {
                    if (i + 1 < s.length && s[i + 1] == '"') { cur.append('"'); i++ } else quoted = false
                } else cur.append(c)
            } else if (c == '"' && cur.isEmpty()) {
                quoted = true
            } else if (c == delim) {
                row.add(cur.toString()); cur.setLength(0)
            } else if (c == '\n') {
                row.add(cur.toString()); cur.setLength(0)
                rows.add(row); row = ArrayList()
            } else if (c != '\r') {
                cur.append(c)
            }
            i++
        }
        if (cur.isNotEmpty() || row.isNotEmpty()) { row.add(cur.toString()); rows.add(row) }
        return rows
    }

    private fun xlsx(csv: String): ByteArray {
        val rows = parseCsv(clean(csv))
        val cols = rows.maxOfOrNull { it.size } ?: 1
        val sb = StringBuilder(XML)
        sb.append("<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">")
        sb.append("<cols><col min=\"1\" max=\"${cols.coerceAtLeast(1)}\" width=\"20\" customWidth=\"1\"/></cols><sheetData>")
        for ((ri, row) in rows.withIndex()) {
            sb.append("<row r=\"${ri + 1}\">")
            for ((ci, raw) in row.withIndex()) {
                val cell = raw.trim()
                if (cell.isEmpty()) continue
                val ref = colName(ci) + (ri + 1)
                when {
                    cell.startsWith("=") && cell.length > 1 -> sb.append("<c r=\"$ref\"><f>${esc(cell.substring(1))}</f></c>")
                    NUM.matches(cell) -> sb.append("<c r=\"$ref\"><v>$cell</v></c>")
                    else -> sb.append("<c r=\"$ref\" t=\"inlineStr\"><is><t xml:space=\"preserve\">${esc(cell)}</t></is></c>")
                }
            }
            sb.append("</row>")
        }
        sb.append("</sheetData></worksheet>")
        return zip(
            listOf(
                "[Content_Types].xml" to XML + "<Types xmlns=\"$CT\"><Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>" +
                    "<Default Extension=\"xml\" ContentType=\"application/xml\"/>" +
                    "<Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/>" +
                    "<Override PartName=\"/xl/worksheets/sheet1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/></Types>",
                "_rels/.rels" to XML + "<Relationships xmlns=\"$RELS\"><Relationship Id=\"rId1\" Type=\"$OD/officeDocument\" Target=\"xl/workbook.xml\"/></Relationships>",
                "xl/workbook.xml" to XML + "<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" xmlns:r=\"$OD\">" +
                    "<sheets><sheet name=\"Sheet1\" sheetId=\"1\" r:id=\"rId1\"/></sheets><calcPr fullCalcOnLoad=\"1\"/></workbook>",
                "xl/_rels/workbook.xml.rels" to XML + "<Relationships xmlns=\"$RELS\"><Relationship Id=\"rId1\" Type=\"$OD/worksheet\" Target=\"worksheets/sheet1.xml\"/></Relationships>",
                "xl/worksheets/sheet1.xml" to sb.toString()
            )
        )
    }

    // ---------- PDF ----------
    private class PdfWriter {
        val doc = PdfDocument()
        private var page: PdfDocument.Page? = null
        private var canvas: Canvas? = null
        private var n = 0
        private var y = 0f
        private val w = 595
        private val h = 842
        private val m = 48f

        fun paint(size: Float, bold: Boolean = false, mono: Boolean = false) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size
            color = Color.BLACK
            typeface = when {
                mono -> Typeface.MONOSPACE
                bold -> Typeface.DEFAULT_BOLD
                else -> Typeface.DEFAULT
            }
        }

        private fun newPage() {
            page?.let { doc.finishPage(it) }
            n++
            val p = doc.startPage(PdfDocument.PageInfo.Builder(w, h, n).create())
            page = p
            canvas = p.canvas
            y = m
        }

        private fun ensure(need: Float) {
            if (page == null || y + need > h - m) newPage()
        }

        fun line(text: String, p: Paint, indent: Float = 0f, gapBefore: Float = 0f) {
            val lead = p.textSize * 1.4f
            if (gapBefore > 0f && page != null) y += gapBefore
            if (text.isEmpty()) { ensure(lead); y += lead * 0.6f; return }
            val maxW = w - 2 * m - indent
            var s = 0
            while (s < text.length) {
                var cnt = p.breakText(text, s, text.length, true, maxW, null)
                if (cnt <= 0) cnt = 1
                if (s + cnt < text.length) {
                    val sp = text.lastIndexOf(' ', s + cnt - 1)
                    if (sp > s) cnt = sp - s + 1
                }
                val seg = text.substring(s, s + cnt).trimEnd()
                ensure(lead)
                canvas?.drawText(seg, m + indent, y + p.textSize, p)
                y += lead
                s += cnt
            }
        }

        fun finish(): ByteArray {
            if (page == null) newPage()
            page?.let { doc.finishPage(it) }
            val bos = ByteArrayOutputStream()
            doc.writeTo(bos)
            doc.close()
            return bos.toByteArray()
        }
    }

    private fun pdf(md: String): ByteArray {
        val wr = PdfWriter()
        val body = wr.paint(11f)
        val code = wr.paint(9.5f, mono = true)
        var inCode = false
        for (raw in clean(md).replace("\r\n", "\n").replace("\t", "    ").split("\n")) {
            val line = raw.trimEnd()
            val t = line.trim()
            if (t.startsWith("```")) { inCode = !inCode; continue }
            if (inCode) { wr.line(line, code, 8f); continue }
            if (t.isEmpty()) { wr.line("", body); continue }
            val h = H_RE.find(t)
            val b = B_RE.find(t)
            when {
                h != null -> {
                    val size = when (h.groupValues[1].length) { 1 -> 19f; 2 -> 15.5f; 3 -> 13.5f; else -> 12f }
                    wr.line(plainInline(h.groupValues[2]).replace("**", ""), wr.paint(size, bold = true), 0f, 8f)
                }
                b != null -> wr.line("•  " + plainInline(b.groupValues[1]).replace("**", ""), body, 10f)
                t.startsWith("|") && t.count { it == '|' } >= 2 -> {
                    if (t.all { it == '|' || it == '-' || it == ':' || it == ' ' }) continue
                    wr.line(t.trim('|').split("|").joinToString("   |   ") { it.trim() }.replace("**", ""), body)
                }
                else -> wr.line(plainInline(t).replace("**", ""), body)
            }
        }
        return wr.finish()
    }

    // ---------- simpan / bagikan ----------
    /** Simpan ke folder Download/AI (Android 10+ lewat MediaStore, tanpa izin tambahan). Jalankan di thread latar. */
    fun save(ctx: Context, f: AiOutFile): Saved {
        val data = bytes(f)
        if (Build.VERSION.SDK_INT >= 29) {
            val cr = ctx.contentResolver
            val cv = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, f.name)
                put(MediaStore.MediaColumns.MIME_TYPE, saveMime(f.name))
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/AI")
            }
            val uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv) ?: throw IOException("Gagal membuat file")
            try {
                (cr.openOutputStream(uri) ?: throw IOException("Gagal menulis file")).use { it.write(data) }
            } catch (e: Exception) {
                runCatching { cr.delete(uri, null, null) }
                throw e
            }
            return Saved(uri, "Download/AI/" + f.name)
        }
        // Android 8-9: folder pribadi aplikasi (tanpa izin penyimpanan), bisa dibuka/dibagikan dari tombol
        val dir = File(ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: ctx.cacheDir, "AI").apply { mkdirs() }
        var out = File(dir, f.name)
        var k = 1
        while (out.exists()) {
            val base = f.name.substringBeforeLast('.', f.name)
            val e = f.name.substringAfterLast('.', "")
            out = File(dir, base + " ($k)" + if (e.isNotEmpty()) ".$e" else "")
            k++
        }
        out.writeBytes(data)
        return Saved(provider(ctx, out), "Android/data/${ctx.packageName}/files/Download/AI/" + out.name)
    }

    /** Tulis ke cache lalu kembalikan URI untuk dibagikan. Jalankan di thread latar. */
    fun cacheUri(ctx: Context, f: AiOutFile): Uri {
        val dir = File(ctx.cacheDir, "ai/out").apply { mkdirs() }
        val file = File(dir, f.name)
        file.writeBytes(bytes(f))
        return provider(ctx, file)
    }

    private fun provider(ctx: Context, f: File): Uri =
        FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", f)

    fun openIntent(uri: Uri, name: String): Intent =
        Intent(Intent.ACTION_VIEW).setDataAndType(uri, viewMime(name))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

    fun shareIntent(uri: Uri, name: String): Intent {
        val send = Intent(Intent.ACTION_SEND)
            .setType(viewMime(name))
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newRawUri("", uri)
        return Intent.createChooser(send, "Bagikan $name")
    }
}

/** Membuka activity dari jendela overlay. Di Android 14+ memakai izin mulai-dari-latar yang disediakan SYSTEM_ALERT_WINDOW. */
object AiLaunch {
    private fun canResolve(ctx: Context, i: Intent): Boolean {
        if (i.component != null || i.action == Intent.ACTION_CHOOSER) return true
        @Suppress("DEPRECATION")
        return ctx.packageManager.resolveActivity(i, 0) != null
    }

    /** True kalau permintaan buka sudah dikirim. False kalau tidak ada aplikasi yang bisa menangani atau gagal. */
    fun start(ctx: Context, i: Intent): Boolean {
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (!canResolve(ctx, i)) return false
        if (Build.VERSION.SDK_INT >= 34) {
            try {
                val opts = ActivityOptions.makeBasic()
                    .setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
                val pi = PendingIntent.getActivity(
                    ctx, (System.nanoTime() and 0x7fffffff).toInt(), i,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT
                )
                pi.send(ctx, 0, null, null, null, null, opts.toBundle())
                return true
            } catch (e: Exception) {
                // lanjut ke cara biasa
            }
        }
        return try {
            ctx.startActivity(i)
            true
        } catch (e: Exception) {
            false
        }
    }
}
