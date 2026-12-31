package com.example.xvideodownloader

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipFile
import org.jsoup.Jsoup
import org.jsoup.parser.Parser

internal data class WordBlock(
    val text: String = "",
    val heading: Int = 0,
    val image: String? = null,
    val page: Boolean = false,
)

internal fun ZipFile.part(path: String, limit: Int): ByteArray? {
    val entry = getEntry(path) ?: return null
    require(entry.size in 0L..limit.toLong()) { tr("Document data too large", "文档内部数据过大", "文件內部資料過大") }
    val bytes = ByteArray(entry.size.toInt())
    getInputStream(entry).use { java.io.DataInputStream(it).readFully(bytes) }
    return bytes
}

internal fun wordBlocks(file: File): List<WordBlock> {
    if (file.inputStream().use { it.read() } != 80) {
        val text = legacyText(file.readBytes())
        return text.split('\r').map { WordBlock(it) }
    }
    return ZipFile(file).use { zip ->
        val parser = Parser.xmlParser()
        val rels =
            zip.part("word/_rels/document.xml.rels", 512 * 1024)
                ?.let {
                    Jsoup.parse(String(it), "", parser)
                        .getElementsByTag("Relationship")
                        .filter { r ->
                            r.attr("Target")
                                .matches(Regex("""media/[\w.-]+\.(?i:png|jpg|jpeg|webp|gif)"""))
                        }
                        .associate { r -> r.attr("Id") to "word/" + r.attr("Target") }
                }
                .orEmpty()
        val xml = zip.part("word/document.xml", 4 * 1024 * 1024) ?: error(tr("Missing Word document body", "未找到 Word 正文", "未找到 Word 正文"))
        val body =
            Jsoup.parse(String(xml), "", Parser.xmlParser()).getElementsByTag("w:body").first()
                ?: error(tr("Cannot read document body", "无法读取正文", "無法讀取正文"))
        val blocks = mutableListOf<WordBlock>()
        for (node in body.children()) {
            if (node.tagName() == "w:tbl") {
                for (row in node.getElementsByTag("w:tr")) {
                    val cells = row.children().filter { it.tagName() == "w:tc" }
                    blocks.add(
                        WordBlock(
                            cells.joinToString("  │  ") { cell ->
                                cell.getElementsByTag("w:t").joinToString("") { it.wholeText() }
                            }
                        )
                    )
                }
                continue
            }
            if (node.tagName() != "w:p") continue
            val style =
                node.getElementsByTag("w:pStyle").first()?.attr("w:val").orEmpty().lowercase()
            val heading =
                when (style) {
                    "title",
                    "heading1",
                    "1" -> 1
                    "heading2",
                    "heading3",
                    "2",
                    "3" -> 2
                    else -> 0
                }
            val text = StringBuilder()
            val start = blocks.size
            fun flush() {
                if (text.isNotEmpty()) blocks.add(WordBlock(text.toString(), heading))
                text.clear()
            }
            for (tag in node.allElements) {
                when (tag.tagName()) {
                    "w:t" -> text.append(tag.wholeText())
                    "w:tab" -> text.append("    ")
                    "w:cr" -> text.append('\n')
                    "w:br" ->
                        if (tag.attr("w:type") == "page") {
                            flush()
                            blocks.add(WordBlock(page = true))
                        } else text.append('\n')
                    "a:blip" ->
                        rels[tag.attr("r:embed")]?.let {
                            flush()
                            blocks.add(WordBlock(image = it))
                        }
                }
            }
            flush()
            if (blocks.size == start) blocks.add(WordBlock())
        }
        blocks
    }
}

// Word 97–2003 binary files store the main story as CP ranges in the CLX piece table.
private class CompoundDoc(private val data: ByteArray) {
    private val bytes = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
    private val size =
        when (bytes.getShort(30).toInt()) {
            9 -> 512
            12 -> 4096
            else -> error(tr("Cannot read DOC", "无法读取 DOC 文件", "無法讀取 DOC 檔案"))
        }
    private val count = data.size / size - 1
    private val fat = IntArray(count)

    private fun offset(id: Int): Int {
        require(id in 0 until count)
        return (id + 1) * size
    }

    private fun chain(
        start: Int,
        length: Int,
        table: IntArray = fat,
        small: ByteArray? = null,
    ): ByteArray {
        require(length in 0..data.size)
        val unit = if (small == null) size else 64
        val out = java.io.ByteArrayOutputStream()
        var id = start
        val seen = mutableSetOf<Int>()
        while (id != -2 && out.size() < length) {
            require(id in table.indices && seen.add(id))
            val at = if (small == null) offset(id) else id * 64
            out.write(small ?: data, at, minOf(unit, length - out.size()))
            id = table[id]
        }
        return out.toByteArray()
    }

    private val directory: ByteBuffer

    init {
        require(bytes.getLong(0) == 0xe11ab1a1e011cfd0UL.toLong()) { tr("Choose a DOC or DOCX file", "需要 DOC 或 DOCX 文件", "需要 DOC 或 DOCX 檔案") }
        val sectors = bytes.getInt(44)
        require(sectors in 1..count)
        var cursor = 76
        var remaining = 109
        var next = bytes.getInt(68)
        var index = 0
        repeat(sectors) {
            if (remaining == 0) {
                cursor = offset(next)
                next = bytes.getInt(cursor + size - 4)
                remaining = size / 4 - 1
            }
            val address = offset(bytes.getInt(cursor))
            for (i in 0 until size / 4) if (index < count)
                fat[index++] = bytes.getInt(address + 4 * i)
            cursor += 4
            remaining--
        }
        directory =
            ByteBuffer.wrap(chain(bytes.getInt(48), minOf(data.size, 1024 * 1024)))
                .order(ByteOrder.LITTLE_ENDIAN)
    }

    fun stream(name: String): ByteBuffer {
        for (pos in 0..directory.capacity() - 128 step 128) {
            val len = directory.getShort(pos + 64).toInt() - 2
            if (len !in 2..62 || String(directory.array(), pos, len, Charsets.UTF_16LE) != name)
                continue
            val id = directory.getInt(pos + 116)
            val length = directory.getInt(pos + 120)
            val result =
                if (length >= 4096) chain(id, length)
                else {
                    val mini = chain(directory.getInt(116), directory.getInt(120))
                    val mb =
                        ByteBuffer.wrap(
                                chain(bytes.getInt(60), minOf(data.size, bytes.getInt(64) * size))
                            )
                            .order(ByteOrder.LITTLE_ENDIAN)
                    chain(id, length, IntArray(mb.capacity() / 4) { mb.int }, mini)
                }
            require(result.size == length)
            return ByteBuffer.wrap(result).order(ByteOrder.LITTLE_ENDIAN)
        }
        error(tr("Unsupported DOC version", "不支持此 DOC 版本", "不支援此 DOC 版本"))
    }
}

internal fun legacyText(data: ByteArray): String {
    require(data.size <= 32 * 1024 * 1024) { tr("DOC file too large", "DOC 文件过大", "DOC 檔案過大") }
    require(
        data.size >= 512 &&
            ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN).getLong(0) ==
                0xe11ab1a1e011cfd0UL.toLong()
    ) {
        tr("Invalid Word 97–2003 document", "文件不是有效的 Word 97–2003 文档", "檔案不是有效的 Word 97–2003 文件")
    }
    val doc = CompoundDoc(data)
    val word = doc.stream("WordDocument")
    val flags = word.getShort(10).toInt()
    require(flags and 0x100 == 0) { tr("Encrypted documents are unsupported", "不支持加密文档", "不支援加密文件") }
    val chars = word.getInt(76)
    require(chars in 1..2_000_000)
    val table = doc.stream(if (flags and 0x200 != 0) "1Table" else "0Table")
    var pos = word.getInt(418)
    while (table[pos].toInt() == 1) pos += 3 + (table.getShort(pos + 1).toInt() and 65535)
    require(table[pos].toInt() == 2)
    val pieces = (table.getInt(pos + 1) - 4) / 12
    require(pieces in 1..100000)
    pos += 5
    val result = StringBuilder()
    for (i in 0 until pieces) {
        val start = table.getInt(pos + 4 * i)
        if (start >= chars) break
        require(start == result.length)
        val n = minOf(chars, table.getInt(pos + 4 * i + 4)) - start
        require(n in 0..chars)
        val fc = table.getInt(pos + 4 * (pieces + 1) + 8 * i + 2)
        if (fc and 0x40000000 != 0)
            result.append(String(word.array(), (fc and 0x3fffffff) / 2, n, charset("windows-1252")))
        else result.append(String(word.array(), fc, n * 2, Charsets.UTF_16LE))
    }
    require(result.length == chars)
    return result
        .toString()
        .replace('\u0007', '\t')
        .replace('\u000b', '\n')
        .replace(Regex("[\\x00-\\x06\\x08\\x0c\\x0e-\\x1f]"), "")
}
