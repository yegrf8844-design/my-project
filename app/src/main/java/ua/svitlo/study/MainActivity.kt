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
    private var checking = false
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
        if (screen == "settings") settings()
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
        area.put(label("Що вивчимо сьогодні?", 26, Ink.white, true), 16)
        area.put(action(if (vault.configured) "Puter  ·  Перевірити квоту" else "Підключити Puter", !vault.configured) { settings() }, 14)
        area.put(card().apply {
            put(label(if (active) "●  ПОМІЧНИК УВІМКНЕНО" else "ПОМІЧНИК НА ЕКРАНІ", 12, Ink.mint, true))
            put(label("Запитання з екрана", 22, Ink.white, true), 10)
            put(label("Дотик надсилає текст до Puter та OpenAI. Знімок залишається на телефоні. Утримуй зірку для меню.", 15, Ink.quiet), 6)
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
            put(label("15 запитань із повторенням помилок.", 15, Ink.quiet), 6)
            put(action("Обрати тему") { topics() }, 14)
        }, 14)
        area.put(label("Прості приклади обчислюються на телефоні. ШІ може помилятися.", 14, Ink.quiet), 12)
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
        page("settings", "Puter")
        val linked = vault.configured
        val info = area.put(card().apply {
            put(label(if (linked) "●  Доступ збережено" else "Без ключа OpenAI", 20, Ink.mint, true))
            put(label("Користуйся безкоштовним акаунтом Puter без придбаних кредитів і поповнень. Не додавай картку.", 16), 10)
            put(label("Перед онлайн-запитом перевіряється місячна квота. Якщо її бракує, Світло зупиниться. Прості приклади й тести працюють без входу.", 15, Ink.quiet), 10)
        }, 20)
        val status = info.put(label("", 15, Ink.lilac), 8)
        if (linked) {
            area.put(action("Перевірити залишок", true) {
                if (checking) return@action
                checking = true
                status.text = "Перевіряю квоту…"
                io.execute {
                    val message = try {
                        val result = StudyApi().balance(vault.read())
                        "Залишок місячної квоти  ·  $result %"
                    } catch (e: StudyError) { e.detail }
                      catch (_: Exception) { "Не вдалося перевірити квоту. Перевір з’єднання та вхід." }
                    runOnUiThread {
                        checking = false
                        if (!isDestroyed) status.text = message
                    }
                }
            }, 16)
        }
        area.put(action(if (linked) "Увійти повторно" else "Увійти у браузері", !linked) {
            stopService(assistantIntent)
            startActivity(Intent(this, PuterLogin::class.java))
        }, 12)
        if (linked) area.put(action("Від’єднати Puter") {
            stopService(assistantIntent)
            io.execute {
                val cleared = runCatching { vault.clear() }.isSuccess
                runOnUiThread {
                    if (!isDestroyed) {
                        toast(if (cleared) "Сеанс видалено з телефона" else "Не вдалося видалити сеанс")
                        if (screen == "settings") settings()
                    }
                }
            }
        }, 12)
        area.put(label("Дотик до зірки передає розпізнаний текст Puter та OpenAI. Не знімай приватні дані. Для ручної перевірки затисни зірку й обери ділянку.", 14, Ink.quiet), 16)
        area.put(action("На головну") { home() }, 16)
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
