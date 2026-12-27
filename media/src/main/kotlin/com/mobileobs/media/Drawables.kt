@file:Suppress("DEPRECATION")
package com.mobileobs.media

import android.content.Context
import android.graphics.*
import android.net.Uri
import android.text.*
import com.mobileobs.domain.Layer

internal fun textBitmap(l: Layer, width: Int, height: Int, canvasHeight: Int): Bitmap {
    val image = Bitmap.createBitmap(width.coerceIn(1, 2048), height.coerceIn(1, 2048), Bitmap.Config.ARGB_8888)
    val canvas = Canvas(image)
    canvas.drawColor(l.bg)
    val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = l.textSize * canvasHeight
        color = l.color
        val family = listOf(Typeface.SANS_SERIF, Typeface.SERIF, Typeface.MONOSPACE)[l.font.coerceIn(0, 2)]
        typeface = Typeface.create(family, (if (l.bold) 1 else 0) + (if (l.italic) 2 else 0))
        if (l.shadow) setShadowLayer(textSize * .08f, textSize * .05f, textSize * .05f, Color.BLACK)
    }
    val align = listOf(Layout.Alignment.ALIGN_NORMAL, Layout.Alignment.ALIGN_CENTER, Layout.Alignment.ALIGN_OPPOSITE)
    var top = 0f
    l.content.split("\n").forEach { paragraph ->
        val layout = StaticLayout.Builder.obtain(paragraph, 0, paragraph.length, paint, image.width)
            .setAlignment(align[l.align.coerceIn(0, 2)]).setLineSpacing(0f, l.spacing).build()
        canvas.save()
        canvas.translate(0f, top)
        if (l.outline) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = paint.textSize * .12f
            paint.color = Color.BLACK
            layout.draw(canvas)
            paint.style = Paint.Style.FILL
            paint.color = l.color
        }
        layout.draw(canvas)
        canvas.restore()
        top += layout.height + l.paraGap * paint.textSize
    }
    return image
}

