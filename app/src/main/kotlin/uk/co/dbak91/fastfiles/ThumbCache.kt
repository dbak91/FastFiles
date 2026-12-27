package uk.co.dbak91.fastfiles

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.widget.ImageView
import java.io.File
import java.util.concurrent.Executors

/**
 * Ultra-fast asynchronous image thumbnail cache (downsampled via inSampleSize + RGB_565,
 * center-cropped with rounded corners, 8 MB LruCache, 3 background threads).
 */
object ThumbCache {
    private const val TARGET_PX = 96
    private val mainHandler = Handler(Looper.getMainLooper())
    private val executor = Executors.newFixedThreadPool(3)

    private val cache = object : LruCache<String, Bitmap>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    fun load(imageView: ImageView, file: File, cornerRadiusPx: Float, onFallback: () -> Unit) {
        val key = "${file.absolutePath}:${file.lastModified()}"
        imageView.tag = key

        cache.get(key)?.let { bmp ->
            imageView.setImageBitmap(bmp)
            return
        }

        onFallback()

        executor.execute {
            if (imageView.tag != key) return@execute
            val bmp = decodeRoundedThumb(file, cornerRadiusPx) ?: return@execute
            cache.put(key, bmp)
            mainHandler.post {
                if (imageView.tag == key) {
                    imageView.setImageBitmap(bmp)
                }
            }
        }
    }

    private fun decodeRoundedThumb(file: File, cornerRadiusPx: Float): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

            var sample = 1
            val halfW = bounds.outWidth / 2
            val halfH = bounds.outHeight / 2
            while ((halfW / sample) >= TARGET_PX && (halfH / sample) >= TARGET_PX) {
                sample *= 2
            }

            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            val raw = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return null
            val out = Bitmap.createBitmap(TARGET_PX, TARGET_PX, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            val rectF = RectF(0f, 0f, TARGET_PX.toFloat(), TARGET_PX.toFloat())
            canvas.drawRoundRect(rectF, cornerRadiusPx, cornerRadiusPx, paint)
            paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)

            val minSide = minOf(raw.width, raw.height)
            val left = (raw.width - minSide) / 2
            val top = (raw.height - minSide) / 2
            canvas.drawBitmap(raw, Rect(left, top, left + minSide, top + minSide), Rect(0, 0, TARGET_PX, TARGET_PX), paint)
            raw.recycle()
            out
        } catch (_: Throwable) {
            null
        }
    }
}
