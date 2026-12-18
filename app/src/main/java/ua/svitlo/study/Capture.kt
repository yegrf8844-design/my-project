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
        .setContentText(if (capture) "Отримую один знімок…" else "Плаваюча кнопка активна")
        .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true)
        .setVisibility(Notification.VISIBILITY_PRIVATE)
    if (!capture) {
        val shoot = PendingIntent.getActivity(this, 12, captureIntent(), flags)
        notification.addAction(Notification.Action.Builder(null, "Знімок", shoot).build())
    }
    return notification.addAction(Notification.Action.Builder(null, "Вимкнути", stop).build()).build()
}

/** One interactive consent per frame. No cached tokens or shared virtual displays. */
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
        request = study.beginConsent()
        if (request < 0) { finish(); return }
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
    private var reader: ImageReader? = null
    private var display: VirtualDisplay? = null
    private var projection: MediaProjection? = null
    private val main = Handler(Looper.getMainLooper())
    private var id = -1L
    private var ended = false
    private val callback = object : MediaProjection.Callback() {
        override fun onStop() { finish(null, "Android зупинив захоплення.") }
    }
    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (id != -1L) return START_NOT_STICKY
        id = intent?.getLongExtra("id", -1L) ?: -1L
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
            // Let the permission dialog and translucent activity leave the screen.
            main.postDelayed({ takeFrame(p) }, 600)
            main.postDelayed({ finish(null, "Не отримано кадр. Спробуй інше вікно.") }, 6500)
        } catch (_: Exception) { finish(null, "Немає дозволу на знімок.") }
        return START_NOT_STICKY
    }

    private fun takeFrame(p: MediaProjection) {
        if (ended) return
        try {
            check(StudyService.current?.awaits(id) == true)
            val (w, h) = screenSize()
            val scale = minOf(1f, 2400f / maxOf(w, h))
            val width = (w * scale).roundToInt()
            val height = (h * scale).roundToInt()
            val r = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
            reader = r
            r.setOnImageAvailableListener({ source ->
                if (!ended) {
                    try {
                        val image = source.acquireLatestImage() ?: return@setOnImageAvailableListener
                        val bitmap = image.use { toBitmap(it) }
                        finish(bitmap, null)
                    } catch (_: Exception) { finish(null, "Не вдалося прочитати кадр.") }
                }
            }, main)
            display = checkNotNull(p.createVirtualDisplay("SingleStudyFrame", width, height,
                resources.configuration.densityDpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                r.surface, null, main))
        } catch (_: Exception) { finish(null, "Не вдалося створити знімок.") }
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

    private fun releaseAll() {
        main.removeCallbacksAndMessages(null)
        runCatching { reader?.setOnImageAvailableListener(null, null) }
        runCatching { display?.release() }
        runCatching { reader?.close() }
        runCatching { projection?.unregisterCallback(callback) }
        runCatching { projection?.stop() }
        projection = null
        display = null
        reader = null
    }

    private fun finish(bitmap: Bitmap?, warning: String?) {
        if (ended) { bitmap?.recycle(); return }
        ended = true
        releaseAll()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        val service = StudyService.current
        if (service != null) service.received(id, bitmap, warning) else bitmap?.recycle()
    }

    override fun onDestroy() {
        if (!ended) {
            ended = true
            releaseAll()
            StudyService.current?.received(id, null, "Захоплення зупинено.")
        }
        super.onDestroy()
    }
}
