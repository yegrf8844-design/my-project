package ua.svitlo.study

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.*
import android.util.DisplayMetrics
import android.view.WindowManager
import java.lang.ref.WeakReference
import kotlin.math.roundToInt

fun Context.screenSize(): Pair<Int, Int> {
    val wm = getSystemService(WindowManager::class.java)
    if (Build.VERSION.SDK_INT >= 30) {
        val rect = wm.maximumWindowMetrics.bounds
        return rect.width() to rect.height()
    }
    val metrics = DisplayMetrics()
    @Suppress("DEPRECATION")
    wm.defaultDisplay.getRealMetrics(metrics)
    return metrics.widthPixels to metrics.heightPixels
}

fun Context.captureIntent() = Intent(this, ConsentActivity::class.java)
    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)

fun Service.studyNotification(capture: Boolean): Notification {
    val channel = "study"
    val manager = getSystemService(NotificationManager::class.java)
    manager.createNotificationChannel(NotificationChannel(channel, "Плаваючий помічник",
        NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
    val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    val open = PendingIntent.getActivity(this, 10, Intent(this, MainActivity::class.java), flags)
    val stop = PendingIntent.getService(this, 11, Intent(this, StudyService::class.java).setAction("stop"), flags)
    val notification = Notification.Builder(this, channel)
        .setSmallIcon(R.drawable.spark).setContentTitle("Світло")
        .setContentText(if (capture) "Сеанс активний · Знімок лише за дотиком" else "Дотик до зірки надсилає розпізнаний текст")
        .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true)
        .setVisibility(Notification.VISIBILITY_PRIVATE)
    if (!capture) {
        val shoot = PendingIntent.getActivity(this, 12, captureIntent(), flags)
        notification.addAction(Notification.Action.Builder(null, "Знімок", shoot).build())
    }
    return notification.addAction(Notification.Action.Builder(null, "Вимкнути", stop).build()).build()
}

/** Consent creates one projection session. A user tap requests exactly one frame. */
class ConsentActivity : Activity() {
    private var request = -1L
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val study = StudyService.current
        if (study == null) { finish(); return }
        if (state != null) {
            request = state.getLong("id")
            return
        }
        request = study.beginRequest(intent.getBooleanExtra("manual", false))
        if (request < 0) { finish(); return }
        val existing = SnapshotService.current
        if (existing != null) {
            existing.shoot(request, 450)
            finishAndRemoveTask()
            return
        }
        try {
            val mgr = getSystemService(MediaProjectionManager::class.java)
            @Suppress("DEPRECATION")
            startActivityForResult(mgr.createScreenCaptureIntent(), 70)
        } catch (_: Exception) {
            study.received(request, null, "Android не надав доступ до захоплення.")
            finish()
        }
    }

    override fun onSaveInstanceState(out: Bundle) {
        out.putLong("id", request)
        super.onSaveInstanceState(out)
    }

    @Deprecated("Platform Activity result")
    override fun onActivityResult(code: Int, result: Int, data: Intent?) {
        super.onActivityResult(code, result, data)
        val study = StudyService.current
        if (code == 70 && study?.awaits(request) == true) {
            if (result == RESULT_OK && data != null) {
                try {
                    startForegroundService(Intent(this, SnapshotService::class.java)
                        .putExtra("id", request).putExtra("token", data))
                } catch (_: Exception) { study.received(request, null, "Не вдалося запустити захоплення.") }
            } else study.received(request, null, "Захоплення скасовано.")
        }
        finishAndRemoveTask()
    }
}

class SnapshotService : Service() {
    companion object {
        private var reference = WeakReference<SnapshotService>(null)
        val current: SnapshotService? get() = reference.get()
    }

    private var reader: ImageReader? = null
    private var display: VirtualDisplay? = null
    private var projection: MediaProjection? = null
    private val main = Handler(Looper.getMainLooper())
    private var frameId: Long? = null
    private var ended = false
    private var size: Pair<Int, Int>? = null
    private val callback = object : MediaProjection.Callback() {
        override fun onStop() { end("Сеанс завершено системою.") }
    }

    override fun onBind(intent: Intent?) = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val id = intent?.getLongExtra("id", -1L) ?: -1L
        if (projection != null || ended) {
            StudyService.current?.received(id, null, "Попередній сеанс ще завершується.")
            return START_NOT_STICKY
        }
        try {
            val n = studyNotification(true)
            if (Build.VERSION.SDK_INT >= 29) startForeground(302, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
            else startForeground(302, n)
            check(StudyService.current?.awaits(id) == true)
            @Suppress("DEPRECATION")
            val data = checkNotNull(intent?.getParcelableExtra<Intent>("token"))
            val p = checkNotNull(getSystemService(MediaProjectionManager::class.java)
                .getMediaProjection(Activity.RESULT_OK, data))
            projection = p
            p.registerCallback(callback, main)
            reference = WeakReference(this)
            shoot(id, 640)
        } catch (_: Exception) {
            StudyService.current?.received(id, null, "Не вдалося розпочати сеанс захоплення.")
            end()
        }
        return START_NOT_STICKY
    }

    // Called only from the main thread, once per explicit tap. No timers sample the screen.
    fun shoot(id: Long, delayMs: Long = 155) {
        if (ended || frameId != null || projection == null) {
            StudyService.current?.received(id, null, "Зачекай і натисни зірку ще раз.")
            return
        }
        frameId = id
        main.postDelayed({ if (frameId == id) takeFrame(id) }, delayMs)
        main.postDelayed({
            if (frameId == id) complete(null, "Не отримано кадр. Перевір відкрите вікно.")
        }, 6500)
    }

    private fun takeFrame(id: Long) {
        if (ended) return
        if (StudyService.current?.awaits(id) != true || getSystemService(KeyguardManager::class.java).isKeyguardLocked) {
            end("Сеанс завершено.")
            return
        }
        try {
            val (w, h) = screenSize()
            val scale = minOf(1f, 2400f / maxOf(w, h))
            val width = (w * scale).roundToInt()
            val height = (h * scale).roundToInt()
            val dpi = resources.configuration.densityDpi
            val r = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
            reader = r
            r.setOnImageAvailableListener({ source ->
                if (frameId != id || reader !== source || ended) return@setOnImageAvailableListener
                try {
                    val image = source.acquireLatestImage() ?: return@setOnImageAvailableListener
                    val bitmap = image.use { toBitmap(it) }
                    complete(bitmap, null)
                } catch (_: Exception) { complete(null, "Не вдалося прочитати кадр.") }
            }, main)
            val activeDisplay = display
            if (activeDisplay == null) {
                display = checkNotNull(checkNotNull(projection).createVirtualDisplay("StudySession",
                    width, height, dpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, r.surface, null, main))
            } else {
                if (size != (width to height)) activeDisplay.resize(width, height, dpi)
                activeDisplay.surface = r.surface
            }
            size = width to height
        } catch (_: Exception) { end("Не вдалося отримати знімок. Розпочни новий сеанс.") }
    }

    private fun toBitmap(image: Image): Bitmap {
        val plane = image.planes[0]
        val w = image.width
        val h = image.height
        require(plane.pixelStride == 4 && plane.rowStride >= w * 4)
        val buffer = plane.buffer
        val target = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        if (plane.rowStride == w * 4) target.copyPixelsFromBuffer(buffer)
        else {
            // The last row need not have any trailing padding.
            val row = Bitmap.createBitmap(w, 1, Bitmap.Config.ARGB_8888)
            val canvas = android.graphics.Canvas(target)
            for (i in 0 until h) {
                buffer.position(i * plane.rowStride)
                row.copyPixelsFromBuffer(buffer)
                canvas.drawBitmap(row, 0f, i.toFloat(), null)
            }
            row.recycle()
        }
        return target
    }

    private fun detachReader() {
        main.removeCallbacksAndMessages(null)
        runCatching { reader?.setOnImageAvailableListener(null, null) }
        runCatching { display?.surface = null }
        runCatching { reader?.close() }
        reader = null
    }

    private fun complete(bitmap: Bitmap?, warning: String?) {
        val id = frameId
        frameId = null
        detachReader()
        val service = StudyService.current
        if (service == null || id == null || ended) bitmap?.recycle()
        else service.received(id, bitmap, warning)
    }

    fun end(message: String? = null) {
        if (ended) return
        ended = true
        if (current === this) reference.clear()
        val pending = frameId
        frameId = null
        detachReader()
        runCatching { display?.release() }
        runCatching { projection?.unregisterCallback(callback) }
        runCatching { projection?.stop() }
        projection = null
        display = null
        if (pending != null) StudyService.current?.received(pending, null, message ?: "Сеанс завершено.")
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        end()
        super.onDestroy()
    }
}
