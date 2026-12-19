package ua.svitlo.study

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.provider.Settings
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val ctx = instrumentation.targetContext
    private val device = UiDevice.getInstance(instrumentation)
    private fun find(selector: BySelector, timeout: Long = 8000L): UiObject2 {
        return device.wait(Until.findObject(selector), timeout)
            ?: error("Missing $selector. Visible: " + device.findObjects(By.textContains("")).mapNotNull { it.text ?: it.contentDescription }.take(32))
    }
    private fun launch() {
        ctx.startActivity(Intent(ctx, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        find(By.text("Обрати тему"))
    }

    @Test fun offlineTraining() {
        launch()
        find(By.text("Обрати тему")).click()
        find(By.text("Математика")).click()
        find(By.text("Запитання 1 із 5"))
        val buttons = device.findObjects(By.clazz("android.widget.Button"))
        assertTrue(buttons.size >= 3)
        buttons.last().click()
        find(By.text("Далі")).click()
        find(By.text("Запитання 2 із 5"))
        device.pressHome()
    }

    @Test fun vaultRoundTrip() {
        val vault = Vault(ctx)
        val access = Access("x".repeat(36))
        try {
            vault.save(access)
            val stored = ctx.getSharedPreferences("vault", Context.MODE_PRIVATE).getString("record", "")!!
            assertFalse(stored.contains(access.secret))
            assertEquals(access.secret, vault.read().secret)
        } finally { vault.clear() }
        assertFalse(vault.configured)
    }

    @Test fun puterBrowserCallbackStoresOnlyAppAccess() {
        val fake = "t".repeat(48)
        var saved: Access? = null
        LoginPage("login test") { saved = it }.use { listener ->
            val done = java.util.concurrent.FutureTask<Boolean> { listener.receive() }
            Thread(done).start()
            val url = java.net.URI(listener.url)
            fun send(request: String): String = java.net.Socket(url.host, url.port).use { socket ->
                socket.soTimeout = 5000
                socket.getOutputStream().apply { write(request.toByteArray()); flush() }
                socket.getInputStream().bufferedReader().use { it.readText() }
            }
            val header = "Host: " + url.authority + "\r\n"
            val page = send("GET " + url.path + " HTTP/1.1\r\n" + header + "\r\n")
            assertTrue(page.endsWith("login test"))
            val data = org.json.JSONObject().put("token", fake).toString()
            val request = "POST " + url.path + "/connect HTTP/1.1\r\n" + header +
                "Origin: http://" + url.authority + "\r\nContent-Type: application/json\r\n" +
                "Content-Length: " + data.toByteArray().size + "\r\n\r\n" + data
            assertTrue(send(request).startsWith("HTTP/1.1 200"))
            assertTrue(done.get(4, java.util.concurrent.TimeUnit.SECONDS))
            assertEquals(fake, saved?.secret)
        }
    }

    @Test fun mathWorksBeforeSigningIn() = withAssistant {
        device.waitForIdle()
        holdStar()
        find(By.text("Ввести запитання")).click()
        find(By.clazz("android.widget.EditText")).text = "12 * 13"
        find(By.text("Отримати відповідь")).click()
        find(By.text("156"))
        find(By.desc("Закрити помічника")).click()
    }

    private fun assertOcr(lang: Language, word: String) {
        val image = Bitmap.createBitmap(850, 170, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(image)
        canvas.drawColor(Color.WHITE)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; textSize = 86f }
        canvas.drawText(word, 45f, 112f, paint)
        val result = Recognition.read(ctx, image, lang)
        image.recycle()
        assertTrue("Expected $word, found $result", result.contains(word, ignoreCase = true))
    }

    @Test fun ukrainian() = assertOcr(Language.UK, "Україна")
    @Test fun russian() = assertOcr(Language.RU, "Задача")
    @Test fun english() = assertOcr(Language.EN, "Question")

    private fun withAssistant(test: () -> Unit) {
        device.executeShellCommand("appops set " + ctx.packageName + " SYSTEM_ALERT_WINDOW allow")
        try {
            assertTrue(Settings.canDrawOverlays(ctx))
            launch()
            find(By.text("Показати плаваючу кнопку")).click()
            find(By.desc("Світло · Знімок і відповідь"))
            test()
        } finally {
            ctx.stopService(Intent(ctx, StudyService::class.java))
            instrumentation.waitForIdleSync()
            device.executeShellCommand("appops set " + ctx.packageName + " SYSTEM_ALERT_WINDOW default")
            device.pressHome()
        }
    }

    private fun buttonCenter(): android.graphics.Point {
        var center = android.graphics.Point()
        instrumentation.runOnMainSync {
            val view = checkNotNull(StudyService.current?.window) { "No attached overlay" }
            assertTrue(view.isShown && view.isAttachedToWindow)
            assertEquals("Світло · Знімок і відповідь", view.contentDescription)
            val point = IntArray(2)
            view.getLocationOnScreen(point)
            center = android.graphics.Point(point[0] + view.width / 2, point[1] + view.height / 2)
        }
        return center
    }

    private fun holdStar(point: android.graphics.Point = buttonCenter()) {
        assertTrue(device.swipe(point.x, point.y, point.x, point.y, 170))
    }

    private fun allowProjection() {
        val allow = device.wait(Until.findObject(By.res("android", "button1")), 5000)
            ?: find(By.text(java.util.regex.Pattern.compile("(?i)start now")))
        allow.click()
    }

    @Test fun floatingControls() = withAssistant {
            device.waitForIdle()
            val from = buttonCenter()
            val targetX = if (from.x > device.displayWidth / 2) device.displayWidth / 4 else device.displayWidth * 3 / 4
            assertTrue(device.swipe(from.x, from.y, targetX, device.displayHeight / 3, 55))
            device.waitForIdle()
            val moved = buttonCenter()
            assertTrue("Initial $from / final $moved / target X $targetX", kotlin.math.abs(moved.x - from.x) > 80)
            holdStar(moved)
            find(By.text("Ввести запитання")).click()
            find(By.clazz("android.widget.EditText")).text = "Тест"
            find(By.desc("Згорнути")).click()
            device.waitForIdle()
            val restored = buttonCenter()
            holdStar(restored)
            find(By.text("Тест"))
            find(By.text("Очистити й повернутися")).click()
            find(By.desc("Закрити помічника")).click()
            assertTrue(device.wait(Until.gone(By.desc("Закрити помічника")), 5000))
    }

    @Test fun manualSelectionIsStillAvailable() = withAssistant {
        device.waitForIdle()
        holdStar()
        find(By.text("Вибрати ділянку")).click()
        allowProjection()
        find(By.textStartsWith("Розпізнати"), 15000)
        find(By.text("Скасувати")).click()
        find(By.desc("Закрити помічника")).click()
        assertTrue(device.wait(Until.gone(By.desc("Закрити помічника")), 5000))
    }

    @Test fun twoDifferentScreensOneConsentAndAnswerOnly() {
        val vault = Vault(ctx)
        val preferences = ctx.getSharedPreferences("float", Context.MODE_PRIVATE)
        preferences.edit().putInt("lang", Language.EN.ordinal).commit()
        val calls = java.util.concurrent.atomic.AtomicInteger()
        try {
            vault.save(Access("x".repeat(36)))
            withAssistant {
                val fake = object : StudyApi() {
                    override fun ask(credentials: Access, question: String): String {
                        calls.incrementAndGet()
                        return when {
                            question.contains("Alpha", true) -> "A17"
                            question.contains("Beta", true) -> "B28"
                            else -> "OCR mismatch"
                        }
                    }
                }
                instrumentation.runOnMainSync {
                    checkNotNull(StudyService.current).apiFactory = { fake }
                }
                ctx.startActivity(Intent(ctx, SampleActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                find(By.text("Question Alpha"))
                device.waitForIdle()
                val star = buttonCenter()
                assertTrue(device.click(star.x, star.y))
                allowProjection()
                find(By.text("A17"), 25000)
                assertFalse(device.hasObject(By.text("ЧОМУ")))
                assertFalse(device.hasObject(By.text("ПЕРЕВІР ТЕКСТ")))
                var session: SnapshotService? = null
                instrumentation.runOnMainSync { session = checkNotNull(SnapshotService.current) }
                find(By.desc("Згорнути")).click()
                device.waitForIdle()
                find(By.text("Question Alpha")).click()
                find(By.text("Question Beta"))
                val next = buttonCenter()
                assertTrue(device.click(next.x, next.y))
                // No permission dialog, crop screen or send button is handled on this path.
                find(By.text("B28"), 20000)
                assertEquals(2, calls.get())
                instrumentation.runOnMainSync { assertSame(session, SnapshotService.current) }
                find(By.desc("Закрити помічника")).click()
                device.waitForIdle()
                instrumentation.runOnMainSync { assertNull(SnapshotService.current) }
            }
        } finally {
            vault.clear()
            preferences.edit().remove("lang").commit()
        }
    }
}
