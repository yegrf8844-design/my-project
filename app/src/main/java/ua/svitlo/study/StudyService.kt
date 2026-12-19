package ua.svitlo.study

import android.app.Service
import android.content.*
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.*
import android.os.*
import android.provider.Settings
import android.view.*
import android.view.WindowManager.LayoutParams as Win
import android.view.inputmethod.InputMethodManager
import android.widget.*
import java.lang.ref.WeakReference
import java.net.SocketTimeoutException
import java.util.concurrent.Executors
import kotlin.math.*

class StudyService : Service() {
    companion object {
        private var reference = WeakReference<StudyService>(null)
        val current: StudyService? get() = reference.get()
    }
    private val captureService by lazy { Intent(this, SnapshotService::class.java) }
    private val wm by lazy { getSystemService(WindowManager::class.java) }
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val prefs by lazy { getSharedPreferences("float", MODE_PRIVATE) }
    private val vault by lazy { Vault(this) }
    @get:androidx.annotation.VisibleForTesting
    internal var window: View? = null
        private set
    private var editor: EditText? = null
    private var answer: String? = null
    private var manualCapture = false
    @get:androidx.annotation.VisibleForTesting
    internal var apiFactory: () -> StudyApi = { StudyApi() }
    private var draft = ""
    private var warning = ""
    private var busy = ""
    private var editing = false
    private var minimized = true
    private var request: Long? = null
    private var fullFrame: Bitmap? = null
    private var connection: StudyApi? = null
    private var generation = 0
    private var bubbleX = 0
    private var bubbleY = 0
    private var panelX = 0
    private var panelY = 0
    private var lang = Language.UK
    private var listening = false
    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_OFF) {
                clearSession(endCapture = true)
                minimized = true
                draw()
            }
        }
    }

    override fun onBind(intent: Intent?) = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "stop" || !Settings.canDrawOverlays(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (current === this) { draw(); return START_NOT_STICKY }
        try {
            val notification = studyNotification(false)
            if (Build.VERSION.SDK_INT >= 34) startForeground(301, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            else startForeground(301, notification)
            reference = WeakReference(this)
            val (w, h) = screenSize()
            bubbleX = prefs.getInt("x", w - dp(76))
            bubbleY = prefs.getInt("y", h / 3)
            panelX = max(dp(8), (w - dp(364)) / 2)
            panelY = dp(54)
            lang = Language.entries.getOrElse(prefs.getInt("lang", 0)) { Language.UK }
            val filter = IntentFilter(Intent.ACTION_SCREEN_OFF)
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(screenOff, filter, RECEIVER_NOT_EXPORTED)
            else @Suppress("DEPRECATION") registerReceiver(screenOff, filter)
            listening = true
            draw()
        } catch (_: Exception) {
            toast("Перевір дозвіл на показ поверх інших застосунків.")
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun detach() {
        editor?.let { draft = it.text.toString() }
        editor = null
        window?.let { v ->
            runCatching { getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(v.windowToken, 0) }
            runCatching { wm.removeViewImmediate(v) }
        }
        window = null
    }

    private fun show(view: View, width: Int, height: Int, focus: Boolean, drag: View? = null) {
        val opts = Win.FLAG_NOT_TOUCH_MODAL or Win.FLAG_SECURE or
            (if (focus) 0 else Win.FLAG_NOT_FOCUSABLE)
        val params = Win(width, height, Win.TYPE_APPLICATION_OVERLAY, opts, PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.START
            @Suppress("DEPRECATION")
            softInputMode = Win.SOFT_INPUT_ADJUST_RESIZE or Win.SOFT_INPUT_STATE_ALWAYS_HIDDEN
        }
        if (drag != null) {
            params.x = if (minimized) bubbleX else panelX
            params.y = if (minimized) bubbleY else panelY
            val (w, h) = screenSize()
            fun bound() {
                params.x = params.x.coerceIn(0, (w - width).coerceAtLeast(0))
                params.y = params.y.coerceIn(0, (h - max(view.height, dp(62)) - dp(84)).coerceAtLeast(0))
            }
            bound()
            view.post {
                if (window === view) {
                    bound()
                    runCatching { wm.updateViewLayout(view, params) }
                }
            }
            val slop = ViewConfiguration.get(this).scaledTouchSlop
            var dx = 0f
            var dy = 0f
            var initialX = 0
            var initialY = 0
            var moving = false
            drag.setOnTouchListener { handle, e ->
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        dx = e.rawX; dy = e.rawY
                        initialX = params.x; initialY = params.y
                        moving = false
                    }
                    MotionEvent.ACTION_MOVE -> {
                        if (abs(e.rawX - dx) > slop || abs(e.rawY - dy) > slop) moving = true
                        if (moving) {
                            params.x = initialX + (e.rawX - dx).roundToInt()
                            params.y = initialY + (e.rawY - dy).roundToInt()
                            bound()
                            runCatching { wm.updateViewLayout(view, params) }
                        }
                    }
                    MotionEvent.ACTION_UP -> {
                        if (moving && minimized) {
                            bubbleX = params.x; bubbleY = params.y
                            prefs.edit().putInt("x", bubbleX).putInt("y", bubbleY).apply()
                            // Refresh accessibility bounds after the window has settled.
                            view.post {
                                if (window === view) view.sendAccessibilityEvent(
                                    android.view.accessibility.AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)
                            }
                        } else if (moving) {
                            panelX = params.x; panelY = params.y
                        } else if (handle.isLongClickable && e.eventTime - e.downTime >= ViewConfiguration.getLongPressTimeout()) {
                            handle.performLongClick()
                        } else handle.performClick()
                    }
                }
                true
            }
        }
        try {
            wm.addView(view, params)
            window = view
        } catch (_: RuntimeException) {
            toast("Android заблокував плаваюче вікно. Перевір дозволи.")
            stopSelf()
        }
    }

    private fun draw() {
        if (current !== this || request != null) return
        detach()
        if (!Settings.canDrawOverlays(this)) { stopSelf(); return }
        fullFrame?.let { preview(it); return }
        if (minimized) {
            val button = ImageButton(this).apply {
                background = round(Ink.panel, 32, if (busy.isBlank()) Ink.mint else Ink.lilac)
                setImageResource(R.drawable.spark)
                scaleType = ImageView.ScaleType.FIT_CENTER
                pad(10)
                contentDescription = "Світло · Знімок і відповідь"
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
                setOnClickListener {
                    if (busy.isNotBlank()) { minimized = false; draw() }
                    else launchCapture()
                }
                setOnLongClickListener {
                    minimized = false
                    if (answer != null) clearSession()
                    draw()
                    true
                }
            }
            show(button, dp(58), dp(58), false, button)
            return
        }
        val (w, h) = screenSize()
        val result = answer
        if (result != null) {
            val box = stack(true).apply {
                pad(10, 8)
                background = round(Ink.panel, 22, Ink.line)
            }
            val text = box.put(label(result, 21, Ink.white, true).apply {
                minHeight = dp(48)
                gravity = Gravity.CENTER_VERTICAL
                pad(6, 0)
                setOnClickListener { minimizeAnswer() }
            }, share = 1f)
            box.put(action("−") { minimizeAnswer() }.apply {
                contentDescription = "Згорнути"; textSize = 20f
            }, 6)
            box.put(action("×") { stopSelf() }.apply {
                contentDescription = "Закрити помічника"; textSize = 20f
            }, 6)
            show(box, min(dp(350), w - dp(16)), Win.WRAP_CONTENT, false, text)
            return
        }
        val layout = card().apply { pad(14) }
        val row = layout.put(stack(true))
        val handle = row.put(label("⠿  Світло", 19, Ink.mint, true).apply {
            gravity = Gravity.CENTER_VERTICAL
            minHeight = dp(48)
            contentDescription = "Перетягни вікно за заголовок"
        }, share = 1f)
        row.put(action("−") { minimized = true; draw() }.apply {
            textSize = 20f
            contentDescription = "Згорнути"
        })
        row.put(action("×") { stopSelf() }.apply {
            textSize = 20f
            contentDescription = "Закрити помічника"
        }, 8)
        val content = stack().apply { pad(0, 4) }
        val scroll = object : ScrollView(this) {
            override fun onMeasure(width: Int, height: Int) {
                val limit = minOf(dp(490), (h - dp(185)).coerceAtLeast(dp(90)))
                val size = if (MeasureSpec.getMode(height) == MeasureSpec.UNSPECIFIED) limit
                    else minOf(limit, MeasureSpec.getSize(height))
                super.onMeasure(width, MeasureSpec.makeMeasureSpec(size, MeasureSpec.AT_MOST))
            }
        }.apply { addView(content, FrameLayout.LayoutParams(-1, -2)) }
        layout.put(scroll, 8)
        if (warning.isNotBlank()) content.put(label(warning, 14, Ink.bad), 4)
        when {
            busy.isNotBlank() -> {
                content.put(label(busy, 18, Ink.lilac, true), 10)
                content.put(ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                    isIndeterminate = true
                }, 12)
                if (connection != null) content.put(action("Скасувати") {
                    generation++
                    connection?.cancel()
                    connection = null
                    busy = ""
                    draw()
                }, 12)
            }
            editing -> {
                content.put(label("ПЕРЕВІР ТЕКСТ", 12, Ink.lilac, true), 6)
                editor = content.put(field("Уведи запитання…", multiline = true).apply {
                    setText(draft)
                }, 8)
                content.put(label("Прибери приватні дані. Текст запитання отримають Puter та OpenAI.", 13, Ink.quiet), 10)
                content.put(action("Отримати відповідь", true) { ask(editor?.text?.toString().orEmpty()) }, 12)
                if (!vault.configured || warning.isNotEmpty()) content.put(action("Налаштувати Puter") { openSettings() }, 10)
                content.put(action("Очистити й повернутися") { clearSession(); draw() }, 8)
            }
            else -> {
                content.put(label("Мова завдання", 15, Ink.quiet), 4)
                content.put(languages(), 8)
                content.put(action("Вибрати ділянку") { launchCapture(manual = true) }, 14)
                content.put(action("Ввести запитання") { editing = true; warning = ""; draw() }, 8)
                if (SnapshotService.current != null) {
                    content.put(action("Завершити сеанс") {
                        clearSession(endCapture = true)
                        minimized = true
                        draw()
                    }, 8)
                }
                content.put(label("Текст отримують Puter і OpenAI. Приклади з числами обчислюються на телефоні.", 13, Ink.quiet), 10)
            }
        }
        show(layout, min(dp(364), w - dp(16)), Win.WRAP_CONTENT,
            editing && busy.isBlank(), handle)
    }

    private fun languages() = stack(true).apply {
        Language.entries.forEachIndexed { i, language ->
            put(action(language.title, language == lang) {
                lang = language
                prefs.edit().putInt("lang", lang.ordinal).apply()
                draw()
            }, if (i == 0) 0 else 7, 1f)
        }
    }

    private fun openSettings() {
        minimized = true
        draw()
        runCatching { startActivity(Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra("settings", true)) }
            .onFailure { toast("Відкрий налаштування ШІ в застосунку «Світло».") }
    }

    private fun minimizeAnswer() {
        clearSession()
        minimized = true
        draw()
    }

    private fun launchCapture(manual: Boolean = false) {
        if (request != null || busy.isNotBlank()) return
        val active = SnapshotService.current
        if (active != null) {
            val token = beginRequest(manual)
            if (token >= 0) active.shoot(token)
            return
        }
        val initial = generation
        runCatching { startActivity(captureIntent().putExtra("manual", manual)) }
        main.postDelayed({
            if (initial == generation && request == null && fullFrame == null) {
                minimized = false
                warning = "Якщо MIUI блокує вікно, натисни «Знімок» у сповіщенні."
                draw()
            }
        }, 3000)
    }

    fun beginRequest(manual: Boolean): Long {
        if (current !== this || request != null || busy.isNotBlank() || fullFrame != null) return -1
        if (getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked) return -1
        clearSession()
        manualCapture = manual
        val token = SystemClock.elapsedRealtimeNanos()
        request = token
        main.postDelayed({ if (awaits(token)) received(token, null, "Час очікування минув.") }, 120000)
        return token
    }

    fun awaits(id: Long) = current === this && request == id
    fun received(id: Long, image: Bitmap?, message: String?) {
        if (!awaits(id)) { image?.recycle(); return }
        request = null
        minimized = false
        warning = message.orEmpty()
        if (image != null && !manualCapture) {
            recognize(image, quick = true)
            return
        }
        fullFrame = image
        draw()
    }

    private fun preview(frame: Bitmap) {
        val box = stack().apply { setBackgroundColor(Ink.bg); pad(12, 8) }
        box.put(label("Виділи завдання по діагоналі. Дотик скидає вибір.", 14, Ink.quiet))
        val crop = CropView(this, frame)
        box.addView(crop, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(8) })
        box.put(stack(true).apply {
            put(action("Скасувати") {
                detach()
                fullFrame = null
                frame.recycle()
                draw()
            }, share = 1f)
            put(action("Розпізнати · " + lang.title, true) {
                val selected = crop.crop()
                detach()
                fullFrame = null
                if (selected !== frame) frame.recycle()
                recognize(selected)
            }, 8, 1.55f)
        }, 8)
        show(box, Win.MATCH_PARENT, Win.MATCH_PARENT, false)
    }

    private fun recognize(bitmap: Bitmap, quick: Boolean = false) {
        val version = ++generation
        val language = lang
        editing = true
        answer = null
        draft = ""
        busy = "Розпізнаю текст на телефоні…"
        draw()
        worker.execute {
            val result = try { Recognition.read(applicationContext, bitmap, language, quick) }
                catch (_: Exception) { null } catch (_: LinkageError) { null }
                finally { bitmap.recycle() }
            main.post {
                if (current !== this || generation != version) return@post
                busy = ""
                draft = result.orEmpty().take(Protocol.LIMIT)
                warning = when {
                    result == null -> "Помилка розпізнавання. Введи текст вручну."
                    result.isBlank() -> "Текст не знайдено. Спробуй іншу мову або введи текст."
                    result.length > Protocol.LIMIT -> "Текст обрізано до 4000 символів."
                    else -> ""
                }
                if (quick && warning.isEmpty()) ask(draft) else draw()
            }
        }
    }

    private fun ask(raw: String) {
        val question = raw.trim()
        if (question.isEmpty()) { editor?.error = "Додай запитання"; return }
        val version = ++generation
        val api = apiFactory()
        connection = api
        busy = "Шукаю відповідь…"
        warning = ""
        draw()
        worker.execute {
            var failure = ""
            val reply = try {
                val cleaned = Homework.clean(question)
                if (cleaned.isBlank()) throw StudyError("Не видно завдання. Виділи лише запитання.")
                Homework.instant(cleaned) ?: run {
                    val access = runCatching { vault.read() }.getOrElse { throw StudyError(Protocol.LOGIN) }
                    api.ask(access, cleaned)
                }
            } catch (e: Exception) {
                failure = when (e) {
                    is StudyError -> e.detail
                    is SocketTimeoutException -> "Час очікування минув. Спробуй ще раз."
                    else -> "Не вдалося отримати відповідь. Перевір з’єднання й налаштування."
                }
                null
            }
            main.post {
                if (current !== this || version != generation) return@post
                connection = null
                busy = ""
                warning = failure
                answer = reply
                if (reply != null) {
                    draft = ""
                    editing = false
                }
                draw()
            }
        }
    }

    private fun clearSession(endCapture: Boolean = false) {
        generation++
        detach()
        request = null
        if (endCapture) {
            SnapshotService.current?.end()
            stopService(captureService)
        }
        connection?.cancel()
        connection = null
        fullFrame?.recycle()
        fullFrame = null
        answer = null
        busy = ""
        draft = ""
        warning = ""
        editing = false
    }

    override fun onConfigurationChanged(config: Configuration) {
        super.onConfigurationChanged(config)
        draw()
    }

    override fun onDestroy() {
        if (current === this) reference.clear()
        if (listening) unregisterReceiver(screenOff)
        clearSession(endCapture = true)
        main.removeCallbacksAndMessages(null)
        worker.shutdown()
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }
}
