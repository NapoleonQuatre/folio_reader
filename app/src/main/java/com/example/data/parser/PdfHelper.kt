package com.example.data.parser

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.example.data.model.SearchResult
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.zip.Inflater
import kotlin.math.min

data class PdfMetadata(
    val title: String,
    val pageCount: Int,
    val coverBytes: ByteArray?,
)

object PdfHelper {

    fun inspectAndExtractCover(file: File, fallbackTitle: String): PdfMetadata {
        if (!file.exists() || file.length() < 16L) {
            throw CorruptedBookException("Fichier PDF vide ou introuvable.")
        }
        verifyPdfHeader(file)

        val descriptor = try {
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        } catch (e: Exception) {
            throw CorruptedBookException("Impossible d'ouvrir le fichier PDF.", e)
        }

        return descriptor.use { pfd ->
            val renderer = try {
                PdfRenderer(pfd)
            } catch (e: Exception) {
                throw CorruptedBookException("Ce PDF est corrompu ou protégé par un mot de passe.", e)
            }

            renderer.use { pdf ->
                val pageCount = pdf.pageCount
                if (pageCount <= 0) {
                    throw CorruptedBookException("Ce fichier PDF ne contient aucune page.")
                }

                val coverBytes = try {
                    pdf.openPage(0).use { page ->
                        val maxWidth = 540
                        val scale = min(2f, maxWidth.toFloat() / page.width.coerceAtLeast(1))
                        val targetWidth = (page.width * scale).toInt().coerceAtLeast(1)
                        val targetHeight = (page.height * scale).toInt().coerceAtLeast(1)
                        val bitmap = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888)
                        bitmap.eraseColor(Color.WHITE)
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        val out = ByteArrayOutputStream()
                        bitmap.compress(Bitmap.CompressFormat.JPEG, 82, out)
                        bitmap.recycle()
                        out.toByteArray()
                    }
                } catch (_: Exception) {
                    null
                }

                val extractedTitle = extractPdfTitle(file) ?: fallbackTitle
                PdfMetadata(
                    title = extractedTitle.ifBlank { fallbackTitle },
                    pageCount = pageCount,
                    coverBytes = coverBytes,
                )
            }
        }
    }

    fun renderPageToBitmap(
        renderer: PdfRenderer,
        pageIndex: Int,
        targetWidthPx: Int,
    ): Bitmap? {
        if (pageIndex !in 0 until renderer.pageCount) return null
        return renderer.openPage(pageIndex).use { page ->
            val safeWidth = targetWidthPx.coerceIn(320, 2200)
            val aspect = page.height.toFloat() / page.width.coerceAtLeast(1).toFloat()
            val height = (safeWidth * aspect).toInt().coerceIn(320, 3200)
            val bitmap = Bitmap.createBitmap(safeWidth, height, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(Color.WHITE)
            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            bitmap
        }
    }

    fun saveBytesToFile(bytes: ByteArray, file: File) {
        file.parentFile?.mkdirs()
        FileOutputStream(file).use { it.write(bytes) }
    }

    private fun verifyPdfHeader(file: File) {
        val header = ByteArray(5)
        file.inputStream().use { input ->
            if (input.read(header) < 5) {
                throw CorruptedBookException("Fichier trop court pour être un PDF valide.")
            }
        }
        val sig = String(header, Charsets.US_ASCII)
        if (!sig.startsWith("%PDF-")) {
            throw CorruptedBookException("Signature PDF invalide.")
        }
    }

    private fun extractPdfTitle(file: File): String? {
        return try {
            val headBytes = ByteArray(min(file.length(), 16_384L).toInt())
            file.inputStream().use { it.read(headBytes) }
            val text = String(headBytes, Charsets.ISO_8859_1)
            val match = Regex("""/Title\s*\(([^)]{2,120})\)""").find(text)
            match?.groupValues?.get(1)
                ?.replace("\\(", "(")
                ?.replace("\\)", ")")
                ?.trim()
                ?.takeIf { it.isNotBlank() && it.none { ch -> ch.code < 32 } }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Lightweight offline text search across uncompressed and FlateDecode PDF content streams.
     */
    fun searchTextInPdf(file: File, query: String, maxResults: Int = 60): List<SearchResult> {
        val trimmed = query.trim()
        if (trimmed.length < 2) return emptyList()
        val loweredQuery = trimmed.lowercase()
        val results = mutableListOf<SearchResult>()

        return try {
            val bytes = file.readBytes()
            val raw = String(bytes, Charsets.ISO_8859_1)
            val streamRegex = Regex("""stream\r?\n(.*?)\r?\nendstream""", RegexOption.DOT_MATCHES_ALL)
            var streamIndex = 0

            for (match in streamRegex.findAll(raw)) {
                if (results.size >= maxResults) break
                val startByte = match.groups[1]?.range?.first ?: continue
                val endByte = (match.groups[1]?.range?.last ?: continue) + 1
                if (endByte <= startByte || endByte > bytes.size) continue

                val streamData = bytes.copyOfRange(startByte, endByte)
                val decodedText = tryInflateStream(streamData)
                    ?: String(streamData, Charsets.ISO_8859_1)

                val extracted = extractPdfTextOperators(decodedText)
                if (extracted.isBlank()) continue
                streamIndex++

                val lower = extracted.lowercase()
                var idx = lower.indexOf(loweredQuery)
                while (idx >= 0 && results.size < maxResults) {
                    val snippetStart = (idx - 42).coerceAtLeast(0)
                    val snippetEnd = (idx + trimmed.length + 58).coerceAtMost(extracted.length)
                    val prefix = if (snippetStart > 0) "…" else ""
                    val suffix = if (snippetEnd < extracted.length) "…" else ""
                    val snippet = prefix + extracted.substring(snippetStart, snippetEnd).replace('\n', ' ') + suffix
                    val matchStart = prefix.length + (idx - snippetStart)
                    val estimatedPage = (streamIndex - 1).coerceAtLeast(0)
                    results.add(
                        SearchResult(
                            id = "pdf_${streamIndex}_$idx",
                            chapterIndex = 0,
                            blockIndex = estimatedPage,
                            chapterTitle = "Section PDF $streamIndex",
                            estimatedPage = estimatedPage + 1,
                            snippet = snippet,
                            matchStartInSnippet = matchStart,
                            matchEndInSnippet = (matchStart + trimmed.length).coerceAtMost(snippet.length),
                        )
                    )
                    idx = lower.indexOf(loweredQuery, idx + trimmed.length)
                }
            }
            results
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun tryInflateStream(data: ByteArray): String? {
        return try {
            val inflater = Inflater()
            inflater.setInput(data)
            val buffer = ByteArray(4096)
            val out = ByteArrayOutputStream()
            while (!inflater.finished()) {
                val count = inflater.inflate(buffer)
                if (count == 0) {
                    if (inflater.needsInput() || inflater.needsDictionary()) break
                } else {
                    out.write(buffer, 0, count)
                    if (out.size() > 512_000) break
                }
            }
            inflater.end()
            if (out.size() > 0) out.toString(Charsets.ISO_8859_1.name()) else null
        } catch (_: Exception) {
            null
        }
    }

    private fun extractPdfTextOperators(streamText: String): String {
        if (!streamText.contains("Tj") && !streamText.contains("TJ")) return ""
        val sb = StringBuilder()
        val tjRegex = Regex("""\(([^()\\]*(?:\\.[^()\\]*)*)\)\s*Tj""")
        val tjArrayRegex = Regex("""\[(.*?)]\s*TJ""", RegexOption.DOT_MATCHES_ALL)
        val innerStringRegex = Regex("""\(([^()\\]*(?:\\.[^()\\]*)*)\)""")

        val combined = Regex("""\(([^()\\]*(?:\\.[^()\\]*)*)\)\s*Tj|\[(.*?)]\s*TJ""", RegexOption.DOT_MATCHES_ALL)
        combined.findAll(streamText).forEach { match ->
            val single = match.groupValues[1]
            val array = match.groupValues[2]
            if (single.isNotEmpty()) {
                sb.append(unescapePdfString(single)).append(' ')
            } else if (array.isNotEmpty()) {
                innerStringRegex.findAll(array).forEach { inner ->
                    sb.append(unescapePdfString(inner.groupValues[1]))
                }
                sb.append(' ')
            }
        }
        // Keep references used cleanly without unused warnings
        if (sb.isEmpty() && (tjRegex.containsMatchIn(streamText) || tjArrayRegex.containsMatchIn(streamText))) {
            return ""
        }
        return sb.toString().replace(Regex("""\s+"""), " ").trim()
    }

    private fun unescapePdfString(s: String): String =
        s.replace("\\n", "\n")
            .replace("\\r", " ")
            .replace("\\t", " ")
            .replace("\\(", "(")
            .replace("\\)", ")")
            .replace("\\\\", "\\")
}
