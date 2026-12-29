package com.example.xvideodownloader

import java.io.File
import java.nio.file.Files
import java.util.zip.*
import org.junit.Assert.*
import org.junit.Test

class ConversionTest {
    @Test
    fun docxStructure() {
        val file = File.createTempFile("word", ".docx")
        try {
            ZipOutputStream(file.outputStream()).use { z ->
                fun write(path: String, txt: String) {
                    z.putNextEntry(ZipEntry(path))
                    z.write(txt.toByteArray())
                    z.closeEntry()
                }
                write(
                    "word/_rels/document.xml.rels",
                    """<Relationships><Relationship Id="x" Target="media/image1.png"/><Relationship Id="y" Target="https://example.org/private.jpg"/></Relationships>""",
                )
                write(
                    "word/document.xml",
                    """<w:document><w:body>
                <w:p><w:pPr><w:pStyle w:val="Heading1"/></w:pPr><w:r><w:t>标题</w:t></w:r></w:p>
                <w:p><w:r><w:t>甲 &amp; </w:t><w:t>乙</w:t><w:br w:type="page"/><a:blip r:embed="x"/><a:blip r:embed="y"/></w:r></w:p>
                <w:tbl><w:tr><w:tc><w:p><w:r><w:t>A</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>B</w:t></w:r></w:p></w:tc></w:tr></w:tbl></w:body></w:document>""",
                )
            }
            val blocks = wordBlocks(file)
            assertEquals(WordBlock("标题", 1), blocks[0])
            assertEquals("甲 & 乙", blocks[1].text)
            assertTrue(blocks[2].page)
            assertEquals("word/media/image1.png", blocks[3].image)
            assertEquals("A  │  B", blocks[4].text)
            assertEquals(5, blocks.size)
        } finally {
            file.delete()
        }
    }

    @Test
    fun rejectCorruptWord() {
        assertThrows(IllegalArgumentException::class.java) { legacyText(ByteArray(512)) }
    }

    @Test
    fun coverDomains() {
        assertTrue(validCover("https://pbs.twimg.com/media/pic.jpg"))
        assertTrue(validCover("https://i0.hdslb.com/pic.jpg"))
        assertFalse(validCover("https://pbs.twimg.com.evil.test/media/pic.jpg"))
        assertFalse(validCover("file:///data/data"))
        assertFalse(validCover("https://foo@i.pximg.net/a"))
    }

    @Test
    fun localGifScale() {
        org.junit.Assume.assumeTrue(File("/usr/bin/ffmpeg").canExecute())
        val dir = Files.createTempDirectory("localGif").toFile()
        fun run(args: List<String>): String {
            val p = ProcessBuilder(args).directory(dir).redirectErrorStream(true).start()
            val out = p.inputStream.bufferedReader().readText()
            assertEquals(out, 0, p.waitFor())
            return out.trim()
        }
        try {
            for ((ext, shape) in
                listOf("mp4" to "640x360", "webm" to "360x640", "mkv" to "160x90")) {
                run(
                    listOf(
                        "ffmpeg",
                        "-v",
                        "error",
                        "-f",
                        "lavfi",
                        "-i",
                        "testsrc2=size=$shape:rate=8:duration=1",
                        "-threads",
                        "1",
                        "test.$ext",
                    )
                )
                File(dir, "test.$ext").copyTo(File(dir, "source.bin"), true)
                run(listOf("ffmpeg") + gifArgs("source.bin", "$ext.gif", 320, true))
                val actual =
                    run(
                        listOf(
                            "ffprobe",
                            "-v",
                            "error",
                            "-show_entries",
                            "stream=width,height,nb_frames",
                            "-of",
                            "csv=p=0",
                            "$ext.gif",
                        )
                    )
                assertEquals(
                    when (ext) {
                        "mp4" -> "320,180,8"
                        "webm" -> "180,320,8"
                        else -> "160,90,8"
                    },
                    actual,
                )
            }
        } finally {
            dir.deleteRecursively()
        }
    }
}
