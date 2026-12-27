package uk.co.dbak91.fastfiles

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable

class DriveDrawable : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun draw(canvas: Canvas) {
        val w = bounds.width().toFloat()
        val h = bounds.height().toFloat()
        val top = Path().apply {
            moveTo(w * 0.16f, h * 0.10f)
            lineTo(w * 0.84f, h * 0.10f)
            lineTo(w * 0.96f, h * 0.58f)
            lineTo(w * 0.04f, h * 0.58f)
            close()
        }
        paint.color = Color.parseColor("#D2D5DD")
        canvas.drawPath(top, paint)

        paint.color = Color.parseColor("#9EA4B0")
        canvas.drawRoundRect(RectF(w * 0.04f, h * 0.54f, w * 0.96f, h * 0.88f), w * 0.10f, w * 0.10f, paint)

        paint.color = Color.WHITE
        canvas.drawCircle(w * 0.68f, h * 0.71f, w * 0.055f, paint)
        canvas.drawCircle(w * 0.82f, h * 0.71f, w * 0.055f, paint)
    }
    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(cf: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

class CategoryDrawable(private val category: FileCategory) : Drawable() {
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    override fun draw(canvas: Canvas) {
        val w = bounds.width().toFloat()
        val h = bounds.height().toFloat()
        val cx = w / 2f
        val cy = h / 2f
        stroke.strokeWidth = w * 0.078f

        when (category) {
            FileCategory.DOWNLOADS -> {
                stroke.color = Color.parseColor("#4F8CFF")
                canvas.drawLine(cx, h * 0.16f, cx, h * 0.66f, stroke)
                canvas.drawLine(cx - w * 0.20f, h * 0.46f, cx, h * 0.66f, stroke)
                canvas.drawLine(cx + w * 0.20f, h * 0.46f, cx, h * 0.66f, stroke)
                canvas.drawLine(w * 0.22f, h * 0.84f, w * 0.78f, h * 0.84f, stroke)
            }
            FileCategory.VIDEOS -> {
                val c = Color.parseColor("#5B8DEF")
                stroke.color = c
                fill.color = c
                canvas.drawRoundRect(RectF(w * 0.12f, h * 0.20f, w * 0.88f, h * 0.80f), w * 0.14f, w * 0.14f, stroke)
                val tri = Path().apply {
                    moveTo(cx - w * 0.10f, cy - h * 0.14f)
                    lineTo(cx + w * 0.16f, cy)
                    lineTo(cx - w * 0.10f, cy + h * 0.14f)
                    close()
                }
                canvas.drawPath(tri, fill)
            }
            FileCategory.IMAGES -> {
                val c = Color.parseColor("#E86A7D")
                stroke.color = c
                fill.color = c
                canvas.drawRoundRect(RectF(w * 0.12f, h * 0.18f, w * 0.88f, h * 0.82f), w * 0.14f, w * 0.14f, stroke)
                canvas.drawCircle(w * 0.34f, h * 0.38f, w * 0.08f, fill)
                val mtn = Path().apply {
                    moveTo(w * 0.20f, h * 0.74f)
                    lineTo(w * 0.42f, h * 0.50f)
                    lineTo(w * 0.56f, h * 0.64f)
                    lineTo(w * 0.68f, h * 0.52f)
                    lineTo(w * 0.82f, h * 0.74f)
                    close()
                }
                canvas.drawPath(mtn, fill)
            }
            FileCategory.AUDIO -> {
                val c = Color.parseColor("#F59E0B")
                stroke.color = c
                fill.color = c
                canvas.drawLine(w * 0.44f, h * 0.22f, w * 0.78f, h * 0.16f, stroke)
                canvas.drawLine(w * 0.44f, h * 0.22f, w * 0.44f, h * 0.72f, stroke)
                canvas.drawLine(w * 0.78f, h * 0.16f, w * 0.78f, h * 0.64f, stroke)
                canvas.drawCircle(w * 0.34f, h * 0.74f, w * 0.13f, fill)
                canvas.drawCircle(w * 0.68f, h * 0.66f, w * 0.13f, fill)
            }
            FileCategory.DOCUMENTS -> {
                stroke.color = Color.parseColor("#F0B429")
                canvas.drawRoundRect(RectF(w * 0.20f, h * 0.12f, w * 0.80f, h * 0.88f), w * 0.12f, w * 0.12f, stroke)
                canvas.drawLine(w * 0.32f, h * 0.38f, w * 0.68f, h * 0.38f, stroke)
                canvas.drawLine(w * 0.32f, h * 0.54f, w * 0.68f, h * 0.54f, stroke)
                canvas.drawLine(w * 0.32f, h * 0.70f, w * 0.56f, h * 0.70f, stroke)
            }
            FileCategory.APKS -> {
                stroke.color = Color.parseColor("#10B981")
                canvas.drawRoundRect(RectF(w * 0.16f, h * 0.22f, w * 0.84f, h * 0.84f), w * 0.14f, w * 0.14f, stroke)
                canvas.drawLine(w * 0.16f, h * 0.42f, w * 0.84f, h * 0.42f, stroke)
                canvas.drawLine(cx, h * 0.22f, cx, h * 0.42f, stroke)
            }
        }
    }
    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(cf: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

class RowBadgeDrawable(
    private val isDir: Boolean,
    private val isHidden: Boolean,
    private val ext: String,
    private val palette: Palette
) : Drawable() {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
    }

    override fun draw(canvas: Canvas) {
        val w = bounds.width().toFloat()
        val h = bounds.height().toFloat()
        if (isDir) {
            fill.color = if (isHidden) palette.hiddenFolderFill else palette.folderFill
            canvas.drawRoundRect(RectF(w * 0.04f, h * 0.08f, w * 0.46f, h * 0.40f), w * 0.10f, w * 0.10f, fill)
            canvas.drawRoundRect(RectF(w * 0.04f, h * 0.20f, w * 0.96f, h * 0.92f), w * 0.13f, w * 0.13f, fill)
            return
        }

        val c = when (ext) {
            in FileOps.imageExts -> Color.parseColor("#E86A7D")
            in FileOps.videoExts -> Color.parseColor("#5B8DEF")
            in FileOps.audioExts -> Color.parseColor("#F59E0B")
            "pdf" -> Color.parseColor("#EF4444")
            "zip", "rar", "7z" -> Color.parseColor("#8B5CF6")
            "apk" -> Color.parseColor("#10B981")
            else -> Color.parseColor("#94A3B8")
        }

        val rect = RectF(w * 0.10f, h * 0.06f, w * 0.90f, h * 0.94f)
        fill.color = Color.argb(36, Color.red(c), Color.green(c), Color.blue(c))
        canvas.drawRoundRect(rect, w * 0.16f, w * 0.16f, fill)
        stroke.color = c
        stroke.strokeWidth = w * 0.042f
        canvas.drawRoundRect(rect, w * 0.16f, w * 0.16f, stroke)

        val label = (if (ext.isEmpty()) "FILE" else ext.uppercase()).take(4)
        textPaint.color = c
        textPaint.textSize = w * 0.23f
        val fm = textPaint.fontMetrics
        val y = h / 2f - (fm.ascent + fm.descent) / 2f
        canvas.drawText(label, w / 2f, y, textPaint)
    }
    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(cf: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
