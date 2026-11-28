package com.win11tv.launcher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import kotlin.math.max

object CircularIconFactory {

    private class ColorAcc {
        var r: Long = 0
        var g: Long = 0
        var b: Long = 0
        var n: Long = 0
    }

    private val cache = HashMap<String, BitmapDrawable>()

    fun get(context: Context, app: AppItem, sizePx: Int): Drawable {
        val key = "${app.packageName}/${app.activityName}/$sizePx"
        cache[key]?.let { return it }
        val bitmap = render(app.icon, sizePx)
        val drawable = BitmapDrawable(context.resources, bitmap)
        cache[key] = drawable
        return drawable
    }

    private fun render(source: Drawable, size: Int): Bitmap {
        val srcSize = (size * 4).coerceAtLeast(64)
        val src = Bitmap.createBitmap(srcSize, srcSize, Bitmap.Config.ARGB_8888)
        val srcCanvas = Canvas(src)
        source.setBounds(0, 0, srcSize, srcSize)
        source.draw(srcCanvas)

        val pixels = IntArray(srcSize * srcSize)
        src.getPixels(pixels, 0, srcSize, 0, 0, srcSize, srcSize)

        var minX = srcSize
        var minY = srcSize
        var maxX = -1
        var maxY = -1
        val buckets = HashMap<Int, ColorAcc>()
        for (y in 0 until srcSize) {
            for (x in 0 until srcSize) {
                val p = pixels[y * srcSize + x]
                if (Color.alpha(p) < 50) continue
                if (x < minX) minX = x
                if (x > maxX) maxX = x
                if (y < minY) minY = y
                if (y > maxY) maxY = y
                val bucket = ((Color.red(p) / 32) shl 8) or
                    ((Color.green(p) / 32) shl 4) or
                    (Color.blue(p) / 32)
                val acc = buckets[bucket] ?: ColorAcc().also { buckets[bucket] = it }
                acc.r += Color.red(p).toLong()
                acc.g += Color.green(p).toLong()
                acc.b += Color.blue(p).toLong()
                acc.n += 1L
            }
        }
        if (maxX < 0) {
            minX = 0
            minY = 0
            maxX = srcSize - 1
            maxY = srcSize - 1
        }

        val dominant = buckets.values.maxByOrNull { it.n }
        val bgColor = if (dominant != null && dominant.n > 0) {
            Color.rgb(
                (dominant.r / dominant.n).toInt(),
                (dominant.g / dominant.n).toInt(),
                (dominant.b / dominant.n).toInt()
            )
        } else Color.WHITE

        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val radius = size / 2f

        paint.color = bgColor
        canvas.drawCircle(radius, radius, radius, paint)

        val circle = Path().apply { addCircle(radius, radius, radius, Path.Direction.CW) }
        canvas.save()
        canvas.clipPath(circle)

        val contentW = (maxX - minX + 1).toFloat()
        val contentH = (maxY - minY + 1).toFloat()
        val scale = (size * 0.85f) / max(contentW, contentH)
        val dstW = contentW * scale
        val dstH = contentH * scale
        val left = (size - dstW) / 2f
        val top = (size - dstH) / 2f
        val srcRect = Rect(minX, minY, maxX + 1, maxY + 1)
        val dstRect = RectF(left, top, left + dstW, top + dstH)
        canvas.drawBitmap(src, srcRect, dstRect, paint)
        canvas.restore()

        return out
    }
}
