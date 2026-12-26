package com.example.data.parser

import com.example.data.model.ChapterContent
import com.example.data.model.FootnoteRef
import com.example.data.model.ParsedEpubBook
import com.example.data.model.TextBlock
import com.example.data.model.TextBlockType
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.StringReader
import java.net.URLDecoder
import java.util.zip.ZipFile

class CorruptedBookException(message: String, cause: Throwable? = null) : Exception(message, cause)

object EpubParser {

    private data class ManifestItem(
        val id: String,
        val href: String,
        val mediaType: String,
        val properties: String,
    )

    private const val FOOTNOTE_TOKEN_PREFIX = "\uE000FN"
    private const val FOOTNOTE_TOKEN_SUFFIX = "\uE001"
    private const val IMAGE_TOKEN_PREFIX = "\uE000IMG"
    private const val IMAGE_TOKEN_SUFFIX = "\uE001"

    fun parse(
        file: File,
        fallbackTitle: String = "Sans titre",
        assetsOutputDir: File? = null,
    ): ParsedEpubBook {
        if (!file.exists() || file.length() < 64L) {
            throw CorruptedBookException("Fichier EPUB vide ou introuvable.")
        }
        verifyZipHeader(file)

        return try {
            ZipFile(file).use { zip ->
                val containerXml = readEntryText(zip, "META-INF/container.xml")
                    ?: throw CorruptedBookException("Fichier META-INF/container.xml absent.")

                val opfPath = parseOpfPath(containerXml)
                    ?: throw CorruptedBookException("Chemin OPF introuvable dans container.xml.")

                val opfDir = opfPath.substringBeforeLast('/', missingDelimiterValue = "")
                val opfXml = readEntryText(zip, opfPath)
                    ?: throw CorruptedBookException("Fichier OPF introuvable : $opfPath")

                val opfData = parseOpf(opfXml, opfDir)
                val title = opfData.title.ifBlank { fallbackTitle }
                val author = opfData.author.ifBlank { "Auteur inconnu" }

                val tocTitles = parseTocTitles(zip, opfData, opfDir)
                val (coverBytes, coverExt) = extractCover(zip, opfData)

                // First pass: collect footnote definitions across all spine XHTML files
                val footnotesByTarget = mutableMapOf<String, String>()
                val spineHtmlCache = linkedMapOf<String, String>()
                opfData.spineIds.forEach { idRef ->
                    val item = opfData.manifest[idRef] ?: return@forEach
                    val normalizedHref = item.href.substringBefore('#')
                    val xhtml = readEntryText(zip, normalizedHref) ?: return@forEach
                    spineHtmlCache[normalizedHref] = xhtml
                    collectFootnotes(xhtml, normalizedHref, footnotesByTarget)
                }

                // Second pass: build chapters with inline footnote refs and extracted images
                val chapters = mutableListOf<ChapterContent>()
                var cumulativeBookChars = 0

                spineHtmlCache.forEach { (normalizedHref, xhtml) ->
                    val chapterDir = normalizedHref.substringBeforeLast('/', missingDelimiterValue = "")
                    val blocks = extractBlocksFromXhtml(
                        rawXhtml = xhtml,
                        chapterHref = normalizedHref,
                        chapterDir = chapterDir,
                        zip = zip,
                        assetsOutputDir = assetsOutputDir,
                        footnotesByTarget = footnotesByTarget,
                    )
                    if (blocks.isEmpty()) return@forEach

                    val chapterIndex = chapters.size
                    val firstHeading = blocks.firstOrNull {
                        it.type == TextBlockType.HEADING && it.text.length in 2..90
                    }?.text
                    val resolvedTitle = tocTitles[normalizedHref]
                        ?: tocTitles[normalizedHref.substringAfterLast('/')]
                        ?: firstHeading
                        ?: "Chapitre ${chapterIndex + 1}"

                    val totalChars = blocks.sumOf { it.text.length + 2 }
                    chapters.add(
                        ChapterContent(
                            index = chapterIndex,
                            title = cleanWhitespace(resolvedTitle),
                            href = normalizedHref,
                            blocks = blocks,
                            totalChars = totalChars,
                            bookCharStart = cumulativeBookChars,
                        )
                    )
                    cumulativeBookChars += totalChars
                }

                if (chapters.isEmpty()) {
                    throw CorruptedBookException("Aucun chapitre lisible trouvé dans cet EPUB.")
                }

                ParsedEpubBook(
                    title = cleanWhitespace(title),
                    author = cleanWhitespace(author),
                    chapters = chapters,
                    totalChars = cumulativeBookChars.coerceAtLeast(1),
                    coverBytes = coverBytes,
                    coverExtension = coverExt,
                )
            }
        } catch (e: CorruptedBookException) {
            throw e
        } catch (e: Exception) {
            throw CorruptedBookException("Archive EPUB corrompue ou format non pris en charge.", e)
        }
    }

    private fun collectFootnotes(
        rawXhtml: String,
        href: String,
        out: MutableMap<String, String>,
    ) {
        val cleaned = rawXhtml
            .replace(Regex("""<script\b[^>]*>.*?</script>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), "")
            .replace(Regex("""<style\b[^>]*>.*?</style>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), "")

        val containerRegex = Regex(
            """<(aside|div|li|p)\b([^>]*\bid\s*=\s*["']([^"']+)["'][^>]*)>(.*?)</\1>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        )
        containerRegex.findAll(cleaned).forEach { match ->
            val tag = match.groupValues[1].lowercase()
            val attrs = match.groupValues[2].lowercase()
            val id = match.groupValues[3]
            val inner = match.groupValues[4]

            val looksLikeFootnote =
                tag == "aside" ||
                    attrs.contains("footnote") ||
                    attrs.contains("endnote") ||
                    attrs.contains("doc-footnote") ||
                    attrs.contains("doc-rearnote") ||
                    id.startsWith("fn", ignoreCase = true) ||
                    id.startsWith("note", ignoreCase = true) ||
                    id.startsWith("ftn", ignoreCase = true) ||
                    id.startsWith("en", ignoreCase = true)

            if (looksLikeFootnote) {
                val noteText = htmlFragmentToText(inner)
                    .replace(Regex("""^[↩↵↑←\s]+|[↩↵↑←\s]+$"""), "")
                    .trim()
                if (noteText.length in 3..2500) {
                    out["$href#$id"] = noteText
                    out["${href.substringAfterLast('/')}#$id"] = noteText
                    out["#$id"] = noteText
                }
            }
        }
    }

    private fun verifyZipHeader(file: File) {
        val header = ByteArray(4)
        file.inputStream().use { input ->
            if (input.read(header) < 4) {
                throw CorruptedBookException("Fichier trop court pour être un EPUB valide.")
            }
        }
        val isZip = header[0] == 0x50.toByte() && header[1] == 0x4B.toByte()
        if (!isZip) {
            throw CorruptedBookException("Signature ZIP invalide.")
        }
    }

    private fun newPullParser(): XmlPullParser {
        val factory = XmlPullParserFactory.newInstance().apply {
            isNamespaceAware = false
            isValidating = false
        }
        return factory.newPullParser()
    }

    private fun parseOpfPath(containerXml: String): String? {
        return try {
            val parser = newPullParser()
            parser.setInput(StringReader(containerXml))
            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG && parser.name.substringAfter(':') == "rootfile") {
                    val path = parser.getAttributeValue(null, "full-path")
                    if (!path.isNullOrBlank()) return path
                }
                event = parser.next()
            }
            null
        } catch (_: Exception) {
            Regex("""full-path\s*=\s*["']([^"']+)["']""").find(containerXml)?.groupValues?.get(1)
        }
    }

    private data class OpfData(
        val title: String,
        val author: String,
        val manifest: Map<String, ManifestItem>,
        val spineIds: List<String>,
        val coverId: String?,
        val ncxId: String?,
        val navHref: String?,
    )

    private fun parseOpf(opfXml: String, opfDir: String): OpfData {
        var title = ""
        var author = ""
        var coverId: String? = null
        var ncxId: String? = null
        var navHref: String? = null
        val manifest = linkedMapOf<String, ManifestItem>()
        val spineIds = mutableListOf<String>()

        val parser = newPullParser()
        parser.setInput(StringReader(opfXml))
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG) {
                val localName = parser.name.substringAfter(':').lowercase()
                when (localName) {
                    "title" -> if (title.isBlank()) title = safeNextText(parser)
                    "creator" -> if (author.isBlank()) author = safeNextText(parser)
                    "meta" -> {
                        val name = parser.getAttributeValue(null, "name")
                        val content = parser.getAttributeValue(null, "content")
                        if (name.equals("cover", ignoreCase = true) && !content.isNullOrBlank()) {
                            coverId = content
                        }
                    }
                    "item" -> {
                        val id = parser.getAttributeValue(null, "id") ?: ""
                        val rawHref = parser.getAttributeValue(null, "href") ?: ""
                        val mediaType = parser.getAttributeValue(null, "media-type") ?: ""
                        val properties = parser.getAttributeValue(null, "properties") ?: ""
                        val resolved = resolvePath(opfDir, rawHref)
                        if (id.isNotBlank() && resolved.isNotBlank()) {
                            manifest[id] = ManifestItem(id, resolved, mediaType, properties)
                            if (properties.split(" ").any { it == "nav" }) navHref = resolved
                            if (properties.split(" ").any { it == "cover-image" }) coverId = id
                        }
                    }
                    "spine" -> {
                        val toc = parser.getAttributeValue(null, "toc")
                        if (!toc.isNullOrBlank()) ncxId = toc
                    }
                    "itemref" -> {
                        val idref = parser.getAttributeValue(null, "idref")
                        val linear = parser.getAttributeValue(null, "linear")
                        if (!idref.isNullOrBlank() && !linear.equals("no", ignoreCase = true)) {
                            spineIds.add(idref)
                        }
                    }
                }
            }
            event = parser.next()
        }

        return OpfData(title, author, manifest, spineIds, coverId, ncxId, navHref)
    }

    private fun safeNextText(parser: XmlPullParser): String {
        return try {
            parser.nextText()?.trim().orEmpty()
        } catch (_: Exception) {
            ""
        }
    }

    private fun parseTocTitles(zip: ZipFile, opf: OpfData, opfDir: String): Map<String, String> {
        val titles = mutableMapOf<String, String>()

        opf.navHref?.let { navPath ->
            val navXml = readEntryText(zip, navPath)
            if (navXml != null) {
                val navDir = navPath.substringBeforeLast('/', missingDelimiterValue = "")
                val anchorRegex = Regex(
                    """<a\b[^>]*href\s*=\s*["']([^"'#]+)(?:#[^"']*)?["'][^>]*>(.*?)</a>""",
                    setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
                )
                anchorRegex.findAll(navXml).forEach { match ->
                    val href = resolvePath(navDir, match.groupValues[1])
                    val label = cleanWhitespace(decodeHtmlEntities(match.groupValues[2].replace(Regex("<[^>]+>"), "")))
                    if (href.isNotBlank() && label.isNotBlank() && !titles.containsKey(href)) {
                        titles[href] = label
                        titles[href.substringAfterLast('/')] = label
                    }
                }
            }
        }

        if (titles.isNotEmpty()) return titles

        val ncxItem = opf.ncxId?.let { opf.manifest[it] }
            ?: opf.manifest.values.firstOrNull {
                it.mediaType.contains("dtbncx", ignoreCase = true) || it.href.endsWith(".ncx", ignoreCase = true)
            }

        ncxItem?.let { item ->
            val ncxXml = readEntryText(zip, item.href) ?: return@let
            val ncxDir = item.href.substringBeforeLast('/', missingDelimiterValue = "")
            val navPointRegex = Regex(
                """<navLabel>\s*<text[^>]*>(.*?)</text>\s*</navLabel>.*?<content[^>]*src\s*=\s*["']([^"'#]+)(?:#[^"']*)?["']""",
                setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
            )
            navPointRegex.findAll(ncxXml).forEach { match ->
                val label = cleanWhitespace(decodeHtmlEntities(match.groupValues[1].replace(Regex("<[^>]+>"), "")))
                val href = resolvePath(ncxDir, match.groupValues[2])
                if (href.isNotBlank() && label.isNotBlank() && !titles.containsKey(href)) {
                    titles[href] = label
                    titles[href.substringAfterLast('/')] = label
                }
            }
        }

        if (titles.isEmpty() && opfDir.isNotEmpty()) {
            // Leave empty so chapter heading / "Chapitre N" fallback handles cleanly.
        }
        return titles
    }

    private fun extractCover(zip: ZipFile, opf: OpfData): Pair<ByteArray?, String?> {
        val candidate = opf.coverId?.let { opf.manifest[it] }
            ?: opf.manifest.values.firstOrNull {
                it.mediaType.startsWith("image/") &&
                    (it.id.contains("cover", ignoreCase = true) || it.href.contains("cover", ignoreCase = true))
            }
            ?: opf.manifest.values.firstOrNull { it.mediaType.startsWith("image/") }

        candidate ?: return null to null
        val bytes = readEntryBytes(zip, candidate.href) ?: return null to null
        if (bytes.size < 128) return null to null
        val ext = when {
            candidate.mediaType.contains("png") || candidate.href.endsWith(".png", true) -> "png"
            candidate.mediaType.contains("webp") || candidate.href.endsWith(".webp", true) -> "webp"
            else -> "jpg"
        }
        return bytes to ext
    }

    private fun extractBlocksFromXhtml(
        rawXhtml: String,
        chapterHref: String,
        chapterDir: String,
        zip: ZipFile,
        assetsOutputDir: File?,
        footnotesByTarget: Map<String, String>,
    ): List<TextBlock> {
        val cleaned = rawXhtml
            .replace(Regex("""<head\b[^>]*>.*?</head>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), "")
            .replace(Regex("""<script\b[^>]*>.*?</script>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), "")
            .replace(Regex("""<style\b[^>]*>.*?</style>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), "")
            .replace(Regex("""<!--.*?-->""", RegexOption.DOT_MATCHES_ALL), "")

        val body = Regex("""<body\b[^>]*>(.*)</body>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(cleaned)?.groupValues?.get(1) ?: cleaned

        // Extract figures/images into temporary placeholder blocks so they preserve reading order
        val extractedImages = mutableListOf<Pair<String, String>>() // localPath to caption
        val bodyWithImgTokens = replaceImagesWithTokens(body, chapterDir, zip, assetsOutputDir, extractedImages)

        // Replace footnote anchor links with internal tokens to track exact character offsets later
        val extractedFootnotes = mutableListOf<Pair<String, String>>() // label to noteText
        val bodyWithTokens = replaceFootnoteAnchorsWithTokens(
            html = bodyWithImgTokens,
            chapterHref = chapterHref,
            chapterDir = chapterDir,
            footnotesByTarget = footnotesByTarget,
            outList = extractedFootnotes,
        )

        val result = mutableListOf<TextBlock>()
        var charCursor = 0

        val blockPattern = Regex(
            """<(h1|h2|h3|h4|p|blockquote|li|div)\b[^>]*>(.*?)</\1>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        )

        val normalizedBody = bodyWithTokens.replace(Regex("""<br\s*/?>""", RegexOption.IGNORE_CASE), "\n")
        val matches = blockPattern.findAll(normalizedBody).toList()

        fun emitImageTokenIfPresent(fragment: String) {
            Regex("""$IMAGE_TOKEN_PREFIX(\d+)$IMAGE_TOKEN_SUFFIX""").findAll(fragment).forEach { m ->
                val idx = m.groupValues[1].toIntOrNull() ?: return@forEach
                val (path, caption) = extractedImages.getOrNull(idx) ?: return@forEach
                result.add(
                    TextBlock(
                        index = result.size,
                        type = TextBlockType.IMAGE,
                        text = caption,
                        charOffsetInChapter = charCursor,
                        imagePath = path,
                        imageCaption = caption,
                    )
                )
            }
        }

        if (matches.isNotEmpty()) {
            for (match in matches) {
                val tag = match.groupValues[1].lowercase()
                val innerHtml = match.groupValues[2]
                if (tag == "div" && Regex("""<(p|h1|h2|h3|h4|blockquote|li|div)\b""", RegexOption.IGNORE_CASE).containsMatchIn(innerHtml)) {
                    continue
                }
                emitImageTokenIfPresent(innerHtml)
                val withoutImgTokens = innerHtml.replace(Regex("""$IMAGE_TOKEN_PREFIX\d+$IMAGE_TOKEN_SUFFIX"""), "")
                val (text, footnoteRefs) = resolveFootnoteTokens(
                    htmlFragmentToText(withoutImgTokens),
                    extractedFootnotes,
                )
                if (text.isBlank()) continue
                val type = when (tag) {
                    "h1", "h2" -> TextBlockType.HEADING
                    "h3", "h4" -> TextBlockType.SUBHEADING
                    "blockquote" -> TextBlockType.QUOTE
                    "li" -> TextBlockType.LIST_ITEM
                    else -> TextBlockType.PARAGRAPH
                }
                result.add(
                    TextBlock(
                        index = result.size,
                        type = type,
                        text = text,
                        charOffsetInChapter = charCursor,
                        footnotes = footnoteRefs,
                    )
                )
                charCursor += text.length + 2
            }
        } else {
            emitImageTokenIfPresent(normalizedBody)
            val withoutImgTokens = normalizedBody.replace(Regex("""$IMAGE_TOKEN_PREFIX\d+$IMAGE_TOKEN_SUFFIX"""), "")
            val plain = htmlFragmentToText(withoutImgTokens)
            plain.split(Regex("""\n\s*\n""")).forEach { chunk ->
                val (text, footnoteRefs) = resolveFootnoteTokens(cleanWhitespace(chunk), extractedFootnotes)
                if (text.isNotBlank()) {
                    result.add(
                        TextBlock(
                            index = result.size,
                            type = TextBlockType.PARAGRAPH,
                            text = text,
                            charOffsetInChapter = charCursor,
                            footnotes = footnoteRefs,
                        )
                    )
                    charCursor += text.length + 2
                }
            }
        }

        // Also catch any standalone images that sat directly in <body> outside <p>/<div>
        if (result.none { it.type == TextBlockType.IMAGE } && extractedImages.isNotEmpty()) {
            extractedImages.forEach { (path, caption) ->
                result.add(
                    TextBlock(
                        index = result.size,
                        type = TextBlockType.IMAGE,
                        text = caption,
                        charOffsetInChapter = charCursor,
                        imagePath = path,
                        imageCaption = caption,
                    )
                )
            }
        }

        return result
    }

    private fun replaceImagesWithTokens(
        html: String,
        chapterDir: String,
        zip: ZipFile,
        assetsOutputDir: File?,
        outImages: MutableList<Pair<String, String>>,
    ): String {
        if (assetsOutputDir == null) return html
        val imgRegex = Regex(
            """<(?:img|image)\b([^>]*?)(?:/>|>\s*</(?:img|image)>|>)""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        )
        return imgRegex.replace(html) { match ->
            val attrs = match.groupValues[1]
            val rawSrc = Regex("""(?:src|xlink:href|href)\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
                .find(attrs)?.groupValues?.get(1) ?: return@replace ""
            val caption = Regex("""alt\s*=\s*["']([^"']*)["']""", RegexOption.IGNORE_CASE)
                .find(attrs)?.groupValues?.get(1)?.let { cleanWhitespace(decodeHtmlEntities(it)) }.orEmpty()

            val resolvedPath = resolvePath(chapterDir, rawSrc)
            val bytes = readEntryBytes(zip, resolvedPath)
            if (bytes == null || bytes.size < 256) return@replace ""

            val safeName = resolvedPath.replace(Regex("""[^a-zA-Z0-9._-]"""), "_")
            val targetFile = File(assetsOutputDir, safeName)
            runCatching {
                assetsOutputDir.mkdirs()
                if (!targetFile.exists()) {
                    FileOutputStream(targetFile).use { it.write(bytes) }
                }
            }.onFailure { return@replace "" }

            val tokenIdx = outImages.size
            outImages.add(targetFile.absolutePath to caption)
            "<p>$IMAGE_TOKEN_PREFIX$tokenIdx$IMAGE_TOKEN_SUFFIX</p>"
        }
    }

    private fun replaceFootnoteAnchorsWithTokens(
        html: String,
        chapterHref: String,
        chapterDir: String,
        footnotesByTarget: Map<String, String>,
        outList: MutableList<Pair<String, String>>,
    ): String {
        if (footnotesByTarget.isEmpty()) return html
        val anchorRegex = Regex(
            """<a\b([^>]*href\s*=\s*["']([^"']*#([^"']+))["'][^>]*)>(.*?)</a>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        )
        return anchorRegex.replace(html) { match ->
            val attrs = match.groupValues[1].lowercase()
            val fullHref = match.groupValues[2]
            val fragmentId = match.groupValues[3]
            val rawLabel = cleanWhitespace(decodeHtmlEntities(match.groupValues[4].replace(Regex("<[^>]+>"), "")))

            val filePart = fullHref.substringBefore('#')
            val resolvedFile = if (filePart.isBlank()) chapterHref else resolvePath(chapterDir, filePart)
            val noteText = footnotesByTarget["$resolvedFile#$fragmentId"]
                ?: footnotesByTarget["${resolvedFile.substringAfterLast('/')}#$fragmentId"]
                ?: footnotesByTarget["#$fragmentId"]

            val isLikelyCallout = attrs.contains("noteref") ||
                attrs.contains("footnote") ||
                rawLabel.length <= 6 ||
                Regex("""^\[?\d+]$|^[*†‡]+$""").matches(rawLabel)

            if (noteText != null && isLikelyCallout && rawLabel.isNotBlank()) {
                val formattedLabel = if (rawLabel.startsWith("[")) rawLabel else "[$rawLabel]"
                val idx = outList.size
                outList.add(formattedLabel to noteText)
                "$FOOTNOTE_TOKEN_PREFIX$idx$FOOTNOTE_TOKEN_SUFFIX"
            } else {
                match.groupValues[4]
            }
        }
    }

    private fun resolveFootnoteTokens(
        rawText: String,
        extractedFootnotes: List<Pair<String, String>>,
    ): Pair<String, List<FootnoteRef>> {
        if (!rawText.contains(FOOTNOTE_TOKEN_PREFIX)) return rawText to emptyList()
        val tokenRegex = Regex("""$FOOTNOTE_TOKEN_PREFIX(\d+)$FOOTNOTE_TOKEN_SUFFIX""")
        val sb = StringBuilder()
        val refs = mutableListOf<FootnoteRef>()
        var cursor = 0
        tokenRegex.findAll(rawText).forEach { match ->
            sb.append(rawText.substring(cursor, match.range.first))
            val idx = match.groupValues[1].toIntOrNull()
            val pair = idx?.let { extractedFootnotes.getOrNull(it) }
            if (pair != null) {
                val (label, noteText) = pair
                val start = sb.length
                sb.append(label)
                refs.add(
                    FootnoteRef(
                        startOffset = start,
                        endOffset = sb.length,
                        label = label,
                        noteText = noteText,
                    )
                )
            }
            cursor = match.range.last + 1
        }
        sb.append(rawText.substring(cursor))
        return sb.toString() to refs
    }

    private fun htmlFragmentToText(fragment: String): String {
        val stripped = fragment.replace(Regex("""<[^>]+>"""), "")
        val decoded = decodeHtmlEntities(stripped)
        return decoded
            .lines()
            .map { cleanWhitespace(it) }
            .filter { it.isNotEmpty() }
            .joinToString("\n")
            .trim()
    }

    private fun decodeHtmlEntities(input: String): String {
        var result = input
            .replace("&nbsp;", " ")
            .replace("&#160;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&rsquo;", "’")
            .replace("&lsquo;", "‘")
            .replace("&rdquo;", "”")
            .replace("&ldquo;", "“")
            .replace("&laquo;", "«")
            .replace("&raquo;", "»")
            .replace("&mdash;", "—")
            .replace("&ndash;", "–")
            .replace("&hellip;", "…")
            .replace("&oelig;", "œ")
            .replace("&OElig;", "Œ")
            .replace("&agrave;", "à")
            .replace("&acirc;", "â")
            .replace("&eacute;", "é")
            .replace("&egrave;", "è")
            .replace("&ecirc;", "ê")
            .replace("&euml;", "ë")
            .replace("&icirc;", "î")
            .replace("&iuml;", "ï")
            .replace("&ocirc;", "ô")
            .replace("&ugrave;", "ù")
            .replace("&ucirc;", "û")
            .replace("&ccedil;", "ç")
            .replace("&Eacute;", "É")
            .replace("&Agrave;", "À")
            .replace("&Ccedil;", "Ç")

        result = Regex("""&#x([0-9a-fA-F]+);""").replace(result) { match ->
            match.groupValues[1].toIntOrNull(16)?.toChar()?.toString() ?: ""
        }
        result = Regex("""&#([0-9]+);""").replace(result) { match ->
            match.groupValues[1].toIntOrNull()?.toChar()?.toString() ?: ""
        }
        return result
    }

    private fun cleanWhitespace(value: String): String =
        value.replace(Regex("""[ \t\r]+"""), " ").trim()

    private fun resolvePath(baseDir: String, rawHref: String): String {
        val decoded = try {
            URLDecoder.decode(rawHref.substringBefore('#'), Charsets.UTF_8.name())
        } catch (_: Exception) {
            rawHref.substringBefore('#')
        }.replace('\\', '/')

        if (decoded.startsWith("/")) return decoded.trimStart('/')
        val combined = if (baseDir.isBlank()) decoded else "$baseDir/$decoded"
        val segments = ArrayDeque<String>()
        combined.split('/').forEach { part ->
            when {
                part.isEmpty() || part == "." -> Unit
                part == ".." -> if (segments.isNotEmpty()) segments.removeLast()
                else -> segments.addLast(part)
            }
        }
        return segments.joinToString("/")
    }

    private fun readEntryText(zip: ZipFile, path: String): String? {
        val bytes = readEntryBytes(zip, path) ?: return null
        return bytes.toString(Charsets.UTF_8)
    }

    private fun readEntryBytes(zip: ZipFile, path: String): ByteArray? {
        val exact = zip.getEntry(path)
        if (exact != null) {
            return zip.getInputStream(exact).use(InputStream::readBytes)
        }
        val lowered = path.lowercase()
        val entries = zip.entries()
        while (entries.hasMoreElements()) {
            val entry = entries.nextElement()
            if (entry.name.lowercase() == lowered || entry.name.replace('\\', '/').lowercase() == lowered) {
                return zip.getInputStream(entry).use(InputStream::readBytes)
            }
        }
        return null
    }
}
