package ua.svitlo.study

import android.Manifest
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.view.*
import android.widget.*
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private val assistantIntent by lazy { Intent(this, StudyService::class.java) }
    private val vault by lazy { Vault(this) }
    private val io = Executors.newSingleThreadExecutor()
    private lateinit var area: LinearLayout
    private var screen = "home"
    private var quiz: Quiz? = null
    private var saving = false
    private var waitingForOverlay = false

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        if (Build.VERSION.SDK_INT >= 31) window.setHideOverlayWindows(true)
        if (Build.VERSION.SDK_INT >= 30) androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, false)
        area = stack().apply { pad(20, 24) }
        val scroller = ScrollView(this).apply {
            setBackgroundColor(Ink.bg)
            isFillViewport = true
            addView(area, FrameLayout.LayoutParams(-1, -2))
            if (Build.VERSION.SDK_INT >= 30) setOnApplyWindowInsetsListener { v, insets ->
                val edges = insets.getInsets(WindowInsets.Type.systemBars() or
                    WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
                v.setPadding(edges.left, edges.top, edges.right, edges.bottom)
                insets
            }
        }
        setContentView(scroller)
        if (state == null && intent.getBooleanExtra("settings", false)) settings()
        else if (state != null) {
            @Suppress("DEPRECATION")
            quiz = lastNonConfigurationInstance as? Quiz
            when (state.getString("screen")) {
                "quiz" -> if (quiz != null) question() else topics()
                "topics" -> topics()
                "settings" -> settings()
            }
        }
    }

    override fun onNewIntent(newIntent: Intent) {
        super.onNewIntent(newIntent)
        intent = newIntent
        if (newIntent.getBooleanExtra("settings", false)) settings()
    }

    override fun onRetainNonConfigurationInstance(): Any? = quiz
    override fun onSaveInstanceState(out: Bundle) {
        out.putString("screen", screen)
        super.onSaveInstanceState(out)
    }

    override fun onResume() {
        super.onResume()
        if (screen == "home") {
            home()
            if (waitingForOverlay && Settings.canDrawOverlays(this)) startAssistant()
        }
        waitingForOverlay = false
    }

    private fun page(name: String, header: String? = null) {
        screen = name
        area.removeAllViews()
        (area.parent as ScrollView).scrollTo(0, 0)
        if (header == null) area.put(brand())
        else area.put(stack(true).apply {
            put(action("‹") { back() }.apply { contentDescription = "Назад"; textSize = 23f })
            put(label(header, 23, Ink.white, true), 14, 1f)
        })
    }

    private fun home() {
        page("home")
        val active = StudyService.current != null
        val allowed = Settings.canDrawOverlays(this)
        area.put(label("Що вивчимо\nсьогодні?", 33, Ink.white, true), 26)
        area.put(card().apply {
            put(label(if (active) "●  ПОМІЧНИК УВІМКНЕНО" else "ПОМІЧНИК НА ЕКРАНІ", 12, Ink.mint, true))
            put(label("Запитання з екрана", 22, Ink.white, true), 10)
            put(label("Дотик до зірки одразу надсилає розпізнаний текст екрана до ШІ. Знімок залишається на телефоні. Затисни зірку для меню.", 15, Ink.quiet), 6)
            val caption = when {
                active -> "Вимкнути помічника"
                !allowed -> "Дозволити показ поверх вікон"
                else -> "Показати плаваючу кнопку"
            }
            put(action(caption, !active) {
                when {
                    active -> {
                        stopService(assistantIntent)
                        area.postDelayed({ if (screen == "home") home() }, 250)
                    }
                    !allowed -> {
                        waitingForOverlay = true
                        runCatching { startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:$packageName"))) }.onFailure {
                            waitingForOverlay = false
                            toast("Увімкни показ поверх інших застосунків у налаштуваннях Android.")
                        }
                    }
                    else -> startAssistant()
                }
            }, 16)
        }, 22)
        area.put(card().apply {
            put(label("ТРЕНУВАННЯ  •  ОФЛАЙН", 12, Ink.lilac, true))
            put(label("Мінітести", 22, Ink.white, true), 8)
            put(label("3 теми по 5 запитань. Розбери пояснення й повтори складні завдання.", 15, Ink.quiet), 6)
            put(action("Обрати тему") { topics() }, 14)
        }, 14)
        area.put(action(if (vault.configured) "Доступ збережено  ·  Налаштування" else "Налаштувати OpenAI") { settings() }, 18)
        area.put(label("Для розпізнавання й тестів ключ не потрібен. Відповіді ШІ варто перевіряти.", 14, Ink.quiet), 12)
    }

    private fun startAssistant() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED &&
            !getSharedPreferences("ui", 0).getBoolean("asked", false)) {
            getSharedPreferences("ui", 0).edit().putBoolean("asked", true).apply()
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 9)
            return
        }
        if (!Settings.canDrawOverlays(this)) return
        runCatching {
            startForegroundService(assistantIntent)
            moveTaskToBack(true)
        }.onFailure { toast("Не вдалося показати кнопку. Перевір дозволи.") }
    }

    override fun onRequestPermissionsResult(code: Int, names: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, names, results)
        if (code == 9) startAssistant()
    }

    private fun settings() {
        page("settings", "З’єднання з ШІ")
        area.put(label(if (vault.configured) "●  Доступ збережено" else "Доступ не налаштовано", 16, Ink.mint), 20)
        area.put(label("Рекомендовано використовувати власний сервер. На телефоні зберігатиметься лише токен доступу. Для особистого ключа доступний прямий режим.", 15, Ink.quiet), 12)
        val relay = area.put(Switch(this).apply {
            setText(R.string.relay)
            textSize = 16f
            setTextColor(Ink.white)
            isChecked = true
            minimumHeight = dp(52)
        }, 14)
        val url = area.put(field("https://мій-сервер/ask"), 10)
        val key = area.put(field("Токен сервера", secret = true), 12)
        val hint = area.put(label("Надсилай текст лише на власний сервер. Ключ OpenAI має бути на ньому.", 14, Ink.quiet), 10)
        relay.setOnCheckedChangeListener { _, checked ->
            key.text.clear()
            url.visibility = if (checked) View.VISIBLE else View.GONE
            key.hint = if (checked) "Токен сервера" else "Особистий ключ sk-…"
            hint.text = if (checked) "Уводь лише токен свого сервера."
                else "Ключ шифрується через Android Keystore. На скомпрометованому пристрої його можуть викрасти. Не вводь спільний ключ."
        }
        area.put(label("Кожен дотик до зірки автоматично надсилає розпізнаний текст до OpenAI. Не натискай на приватних екранах. Запити можуть бути платними.", 14, Ink.lilac), 14)
        area.put(action("Зберегти доступ", true) {
            val access = Access(if (relay.isChecked) url.text.toString().trim() else "", key.text.toString().trim())
            try { access.validate() } catch (e: IllegalArgumentException) {
                toast(e.message ?: "Перевір дані")
                return@action
            }
            key.text.clear()
            changeKey { vault.save(access) }
        }, 18)
        if (vault.configured) area.put(action("Видалити доступ") {
            AlertDialog.Builder(this@MainActivity).setMessage("Видалити збережені дані доступу з телефона?")
                .setPositiveButton("Видалити") { _, _ -> changeKey { vault.clear() } }
                .setNegativeButton("Скасувати", null).show()
        }, 10)
    }

    private fun changeKey(block: () -> Unit) {
        if (saving) return
        saving = true
        io.execute {
            val ok = runCatching(block).isSuccess
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                saving = false
                toast(if (ok) "Налаштування оновлено" else "Сховище ключів недоступне. Спробуй ще раз.")
                if (ok && screen == "settings") home()
            }
        }
    }

    private fun topics() {
        quiz = null
        page("topics", "Мінітести")
        area.put(label("Обери тему", 26, Ink.white, true), 26)
        for ((topic, _) in Bank.topics) {
            val best = getSharedPreferences("results", 0).getInt(topic, -1)
            area.put(card().apply {
                put(label(if (best < 0) "5 запитань" else "Найкращий результат  ·  $best / 5", 14, Ink.lilac))
                put(action(topic) { quiz = Quiz(topic); question() }, 10)
            }, 14)
        }
    }

    private fun question() {
        val q = quiz ?: return topics()
        page("quiz", q.topic)
        if (q.done) {
            val prefs = getSharedPreferences("results", 0)
            if (q.size == 5 && q.score > prefs.getInt(q.topic, -1)) prefs.edit().putInt(q.topic, q.score).apply()
            area.put(label("Твій результат", 18, Ink.quiet), 36)
            area.put(label("${q.score} / ${q.size}", 48, Ink.mint, true), 4)
            if (q.score != q.size) area.put(action("Повторити помилки", true) {
                quiz = q.retry()
                question()
            }, 20)
            else area.put(label("Усі відповіді правильні!", 20), 8)
            area.put(action("Обрати іншу тему") { topics() }, 14)
            return
        }
        area.put(label("Запитання ${q.index + 1} із ${q.size}", 15, Ink.lilac, true), 24)
        area.put(ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = q.size
            progress = q.index + 1
        }, 10)
        val item = q.current
        area.put(label(item.question, 24, Ink.white, true), 24)
        for (option in q.options) {
            val mark = when {
                q.chosen == null -> ""
                item.correct == option -> "✓  "
                q.chosen == option -> "×  "
                else -> ""
            }
            area.put(action(mark + option, q.chosen != null && option == item.correct) {
                q.choose(option)
                question()
            }.apply { isEnabled = q.chosen == null }, 12)
        }
        if (q.chosen != null) {
            val ok = q.chosen == item.correct
            area.put(card().apply {
                put(label(if (ok) "Правильно!" else "Розберімо відповідь", 17, if (ok) Ink.mint else Ink.bad, true))
                put(label(item.note, 16), 8)
            }, 20)
            area.put(action(if (q.index + 1 == q.size) "Завершити" else "Далі", true) {
                q.next()
                question()
            }, 14)
            area.post { (area.parent as? ScrollView)?.fullScroll(View.FOCUS_DOWN) }
        }
    }

    private fun back() {
        when (screen) {
            "quiz" -> topics()
            "home" -> finish()
            else -> home()
        }
    }
    @Deprecated("Legacy Activity navigation")
    override fun onBackPressed() = back()
    override fun onDestroy() {
        io.shutdown()
        super.onDestroy()
    }
}
