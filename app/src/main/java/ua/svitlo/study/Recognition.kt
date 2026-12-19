package ua.svitlo.study

import android.content.Context
import android.graphics.*
import android.view.MotionEvent
import android.view.View
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.googlecode.tesseract.android.TessBaseAPI
import java.io.File
import kotlin.math.*

enum class Language(val title: String, val code: String) {
    UK("Укр", "ukr"), EN("Eng", "eng"), RU("Рос", "rus")
}

object Recognition {
    fun read(context: Context, bitmap: Bitmap, lang: Language, fullScreen: Boolean = false): String {
        if (lang == Language.EN) {
            val client = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            try {
                return Tasks.await(client.process(InputImage.fromBitmap(bitmap, 0))).text.trim()
            } finally { client.close() }
        }
        val dir = File(context.noBackupFilesDir, "ocr-4.1.0/tessdata")
        val model = File(dir, lang.code + ".traineddata")
        synchronized(this) {
            if (!model.exists()) {
                dir.mkdirs()
                val tmp = File.createTempFile("model", ".part", dir)
                try {
                    context.assets.open("tessdata/" + model.name).use { input ->
                        tmp.outputStream().use { output -> input.copyTo(output) }
                    }
                    check(tmp.renameTo(model))
                } finally { tmp.delete() }
            }
        }
        val engine = TessBaseAPI()
        try {
            check(engine.init(dir.parentFile!!.absolutePath, lang.code))
            engine.setPageSegMode(if (fullScreen) TessBaseAPI.PageSegMode.PSM_SPARSE_TEXT
                else TessBaseAPI.PageSegMode.PSM_SINGLE_BLOCK)
            engine.setImage(bitmap)
            return engine.getUTF8Text().orEmpty().trim()
        } finally { engine.recycle() }
    }
}

/** Image coordinates are normalized, so rotations and letterboxing never stretch a crop. */
class CropView(context: Context, private val frame: Bitmap) : View(context) {
    private val target = RectF()
    private val box = RectF()
    private val selected = RectF(0f, 0f, 1f, 1f)
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private var startX = 0f
    private var startY = 0f

    init { contentDescription = "Проведи пальцем по діагоналі потрібного фрагмента" }
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val factor = min(w.toFloat() / frame.width, h.toFloat() / frame.height)
        val dx = (w - frame.width * factor) / 2
        val dy = (h - frame.height * factor) / 2
        target.set(dx, dy, w - dx, h - dy)
    }
    override fun onDraw(c: Canvas) {
        if (frame.isRecycled) return
        c.drawBitmap(frame, null, target, null)
        box.set(target.left + selected.left * target.width(), target.top + selected.top * target.height(),
            target.left + selected.right * target.width(), target.top + selected.bottom * target.height())
        val save = c.save()
        c.clipOutRect(box)
        c.drawColor(0x99000000.toInt())
        c.restoreToCount(save)
        paint.color = Ink.mint
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = context.dp(2).toFloat()
        c.drawRect(box, paint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (target.isEmpty) return false
        val x = ((event.x - target.left) / target.width()).coerceIn(0f, 1f)
        val y = ((event.y - target.top) / target.height()).coerceIn(0f, 1f)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                startX = x
                startY = y
            }
            MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                selected.set(min(x, startX), min(y, startY), max(x, startX), max(y, startY))
                if (event.actionMasked == MotionEvent.ACTION_UP) {
                    if (selected.width() * frame.width < 20 || selected.height() * frame.height < 14) reset()
                    performClick()
                }
                invalidate()
            }
            MotionEvent.ACTION_CANCEL -> reset()
        }
        return true
    }
    override fun performClick(): Boolean { super.performClick(); return true }
    private fun reset() { selected.set(0f, 0f, 1f, 1f); invalidate() }
    fun crop(): Bitmap {
        val x = floor(selected.left * frame.width).toInt().coerceIn(0, frame.width - 1)
        val y = floor(selected.top * frame.height).toInt().coerceIn(0, frame.height - 1)
        val right = ceil(selected.right * frame.width).toInt().coerceIn(x + 1, frame.width)
        val bottom = ceil(selected.bottom * frame.height).toInt().coerceIn(y + 1, frame.height)
        return Bitmap.createBitmap(frame, x, y, right - x, bottom - y)
    }
}
