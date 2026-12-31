package com.example.xvideodownloader

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Test

// PdfDocument requires the Android framework native PDF backend.
class PdfDeviceTest {
    @Test
    fun wordToPdf() {
        val dir = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir.resolve("pdf-test").apply { mkdirs() }
        try {
            val doc = dir.resolve("sample.docx")
            java.util.zip.ZipOutputStream(doc.outputStream()).use {
                it.putNextEntry(java.util.zip.ZipEntry("word/document.xml"))
                it.write("<w:document xmlns:w='urn:w'><w:body><w:p><w:r><w:t>Tualo</w:t></w:r></w:p></w:body></w:document>".toByteArray())
            }
            val output = dir.resolve("sample.pdf")
            writeWordPdf(doc, output, TransferControl())
            assertEquals("%PDF-", output.readBytes().take(5).toByteArray().decodeToString())
            val fd = android.os.ParcelFileDescriptor.open(output, android.os.ParcelFileDescriptor.MODE_READ_ONLY)
            android.graphics.pdf.PdfRenderer(fd).use { renderer ->
                assertEquals(1, renderer.pageCount)
                renderer.openPage(0).use { page ->
                    assertEquals(595, page.width)
                    assertEquals(842, page.height)
                }
            }
        } finally {
            dir.deleteRecursively()
        }
    }
}
