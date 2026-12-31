package com.example.xvideodownloader

import android.graphics.*
import android.graphics.pdf.PdfDocument
import android.text.StaticLayout
import android.text.TextPaint
import java.io.File
import java.util.zip.ZipFile

internal fun writeWordPdf(file: File, output: File, control: TransferControl) {
    val blocks = wordBlocks(file)
    require(blocks.any { it.text.isNotBlank() || it.image != null }) { tr("No text or images to convert", "未找到可转换的正文", "未找到可轉換的正文") }
    val zip = if (blocks.any { it.image != null }) ZipFile(file) else null
    try {
        val pdf = PdfDocument()
        try {
            var number = 0
            fun start(): PdfDocument.Page {
                check(++number <= 500) { tr("More than 500 pages", "超过 500 页", "超過 500 頁") }
                return pdf.startPage(PdfDocument.PageInfo.Builder(595, 842, number).create())
            }
            var page: PdfDocument.Page? = start()
            var y = 50
            fun next() {
                pdf.finishPage(page!!)
                page = null
                page = start()
                y = 50
            }
            val paint = TextPaint(Paint.ANTI_ALIAS_FLAG)
            var imagePixels = 0L
            try {
                for (block in blocks) {
                    control.checkPoint()
                    if (block.page) {
                        next()
                        continue
                    }
                    if (block.image != null) {
                        val data = zip!!.part(block.image, 12 * 1024 * 1024) ?: continue
                        val opt =
                            BitmapFactory.Options().apply {
                                inJustDecodeBounds = true
                                inSampleSize = 1
                            }
                        BitmapFactory.decodeByteArray(data, 0, data.size, opt)
                        if (opt.outWidth <= 0 || opt.outHeight <= 0) continue
                        while (maxOf(opt.outWidth, opt.outHeight) / opt.inSampleSize > 1500) opt
                            .inSampleSize *= 2
                        opt.inJustDecodeBounds = false
                        val bmp = BitmapFactory.decodeByteArray(data, 0, data.size, opt) ?: continue
                        imagePixels += bmp.width.toLong() * bmp.height
                        require(imagePixels <= 20_000_000) { tr("Too many document images", "文档图片过多", "文件圖片過多") }
                        val scale = minOf(495f / bmp.width, 715f / bmp.height, 1f)
                        val height = (bmp.height * scale).toInt()
                        if (y + height > 792) next()
                        page!!
                            .canvas
                            .drawBitmap(
                                bmp,
                                null,
                                RectF(
                                    50f,
                                    y.toFloat(),
                                    50 + scale * bmp.width,
                                    y + scale * bmp.height,
                                ),
                                Paint(Paint.FILTER_BITMAP_FLAG),
                            )
                        y += height + 8
                        bmp.recycle()
                        continue
                    }
                    paint.textSize =
                        when (block.heading) {
                            1 -> 20f
                            2 -> 15f
                            else -> 11.5f
                        }
                    paint.isFakeBoldText = block.heading > 0
                    val layout =
                        StaticLayout.Builder.obtain(block.text, 0, block.text.length, paint, 495)
                            .setIncludePad(false)
                            .setLineSpacing(2f, 1.2f)
                            .build()
                    var first = 0
                    while (first < layout.lineCount) {
                        val top = layout.getLineTop(first)
                        var end = first
                        while (
                            end < layout.lineCount && layout.getLineBottom(end) - top + y <= 792
                        ) end++
                        if (end == first) {
                            check(y > 50)
                            next()
                            continue
                        }
                        val h = layout.getLineBottom(end - 1) - top
                        val canvas = page!!.canvas
                        canvas.save()
                        canvas.clipRect(50, y, 545, y + h)
                        canvas.translate(50f, (y - top).toFloat())
                        layout.draw(canvas)
                        canvas.restore()
                        y += h
                        first = end
                        if (first < layout.lineCount) next()
                    }
                    y += 5
                }
            } finally {
                page?.let { pdf.finishPage(it) }
            }
            control.checkPoint()
            output.outputStream().use { pdf.writeTo(it) }
        } finally {
            pdf.close()
        }
    } finally {
        zip?.close()
    }
}
