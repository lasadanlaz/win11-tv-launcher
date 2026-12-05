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
import android.util.LruCache
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Membuat icon bulat untuk tile/taskbar.
 *
 * Optimasi memori:
 *  - Icon sumber dimuat on-demand dari PackageManager (tidak disimpan di [AppItem]).
 *  - Satu bitmap per app (ukuran kanonik), bukan satu per ukuran view.
 *  - Cache dibatasi 3 MB dan bisa dipangkas saat sistem kekurangan memori.
 */
object CircularIconFactory {

    private class ColorAcc {
        var r: Long = 0
        var g: Long = 0
        var b: Long = 0
        var n: Long = 0
    }

    private const val MAX_CACHE_KB = 3 * 1024

    private val cache = object : LruCache<String, BitmapDrawable>(MAX_CACHE_KB) {
        override fun sizeOf(key: String, value: BitmapDrawable): Int {
            return (value.bitmap?.byteCount ?: 0) / 1024
        }
    }

    /** Ukuran render tunggal (px) untuk semua pemakaian icon. */
    private fun canonicalSize(context: Context): Int {
        val density = context.resources.displayMetrics.density
        return (48f * density).roundToInt().coerceIn(48, 160)
    }

    fun get(context: Context, app: AppItem, sizePx: Int): Drawable {
        val key = "${app.packageName}/${app.activityName}/${app.iconOverrideRes}"
        synchronized(cache) { cache.get(key) }?.let { return it }

        val fallback = androidx.core.content.ContextCompat.getDrawable(context, R.drawable.ic_apps)
        val source = AppRepository.loadIcon(context, app) ?: fallback
        val canonical = canonicalSize(context).coerceAtLeast(sizePx.coerceAtMost(160))
        val bitmap = if (source != null) render(source, canonical) else null
        if (bitmap == null) {
            return fallback ?: BitmapDrawable(context.resources, Bitmap.createBitmap(1, 1, Bitmap.Config.ALPHA_8))
        }
        val drawable = BitmapDrawable(context.resources, bitmap)
        synchronized(cache) { cache.put(key, drawable) }
        return drawable
    }

    fun trimMemory() {
        synchronized(cache) { cache.trimToSize(cache.maxSize() / 2) }
    }

    fun clearCache() {
        synchronized(cache) { cache.evictAll() }
    }

    private fun render(source: Drawable, size: Int): Bitmap? {
        val srcSize = (size * 2).coerceAtLeast(64)
        val src = Bitmap.createBitmap(srcSize, srcSize, Bitmap.Config.ARGB_8888)
        val srcCanvas = Canvas(src)
        val drawable = source.constantState?.newDrawable()?.mutate() ?: source
        drawable.setBounds(0, 0, srcSize, srcSize)
        drawable.draw(srcCanvas)

        val pixels = IntArray(srcSize * srcSize)
        src.getPixels(pixels, 0, srcSize, 0, 0, srcSize, srcSize)

        var minX = srcSize
        var minY = srcSize
        var maxX = -1
        var maxY = -1
        val buckets = HashMap<Int, ColorAcc>()
        var opaqueCount = 0
        for (y in 0 until srcSize) {
            for (x in 0 until srcSize) {
                val p = pixels[y * srcSize + x]
                if (Color.alpha(p) < 50) continue
                opaqueCount++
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
        // Pixels no longer needed; let GC reclaim before allocating the output.
        if (maxX < 0) {
            minX = 0
            minY = 0
            maxX = srcSize - 1
            maxY = srcSize - 1
        }

        val dominant = buckets.values.maxByOrNull { it.n }
        val dominantColor = if (dominant != null && dominant.n > 0) {
            Color.rgb(
                (dominant.r / dominant.n).toInt(),
                (dominant.g / dominant.n).toInt(),
                (dominant.b / dominant.n).toInt()
            )
        } else Color.WHITE

        // Icons whose artwork has no background of its own (transparent padding
        // around the logo) get a white disc so the original artwork stays visible.
        val opaqueRatio = opaqueCount.toFloat() / (srcSize * srcSize).toFloat()
        val transparentBg = opaqueRatio < 0.55f && hasTransparentBackground(pixels, srcSize)
        val bgColor = if (transparentBg) Color.WHITE else dominantColor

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
        val scale = if (transparentBg) {
            // Fit the whole logo inside the white disc.
            (size * 0.72f) / max(contentW, contentH)
        } else {
            // Full-bleed artwork covers the whole disc.
            size / min(contentW, contentH)
        }
        val dstW = contentW * scale
        val dstH = contentH * scale
        val left = (size - dstW) / 2f
        val top = (size - dstH) / 2f
        val srcRect = Rect(minX, minY, maxX + 1, maxY + 1)
        val dstRect = RectF(left, top, left + dstW, top + dstH)
        canvas.drawBitmap(src, srcRect, dstRect, paint)
        canvas.restore()
        src.recycle()

        return out
    }

    private fun hasTransparentBackground(pixels: IntArray, size: Int): Boolean {
        val inset = 2
        val step = (size / 24).coerceAtLeast(1)
        var transparent = 0
        var total = 0
        var i = inset
        while (i < size - inset) {
            total += 4
            if (Color.alpha(pixels[inset * size + i]) < 40) transparent++
            if (Color.alpha(pixels[(size - 1 - inset) * size + i]) < 40) transparent++
            if (Color.alpha(pixels[i * size + inset]) < 40) transparent++
            if (Color.alpha(pixels[i * size + (size - 1 - inset)]) < 40) transparent++
            i += step
        }
        return total > 0 && transparent.toFloat() / total > 0.6f
    }
}
