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
            ?: error("Missing $selector. Visible: " + device.findObjects(By.textContains("")).map { it.text }.take(12))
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
        val access = Access("https://example.org/ask", "x".repeat(36))
        try {
            vault.save(access)
            val stored = ctx.getSharedPreferences("vault", Context.MODE_PRIVATE).getString("record", "")!!
            assertFalse(stored.contains(access.secret))
            assertEquals(access, vault.read())
        } finally { vault.clear() }
        assertFalse(vault.configured)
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

    @Test fun floatingControlsAndCapture() {
        device.executeShellCommand("appops set " + ctx.packageName + " SYSTEM_ALERT_WINDOW allow")
        try {
            assertTrue(Settings.canDrawOverlays(ctx))
            launch()
            find(By.text("Показати плаваючу кнопку")).click()
            val bubble = find(By.desc("Відкрити Світло"))
            bubble.drag(android.graphics.Point(95, 380), 550)
            find(By.desc("Відкрити Світло")).click()
            find(By.text("Ввести запитання")).click()
            find(By.clazz("android.widget.EditText")).text = "Тест"
            device.pressBack()
            find(By.desc("Згорнути")).click()
            find(By.desc("Відкрити Світло")).click()
            find(By.text("Тест"))
            find(By.text("Очистити й повернутися")).click()
            find(By.text("Зробити знімок")).click()
            find(By.res("android", "button1")).click()
            find(By.textStartsWith("Розпізнати"), 12000)
            find(By.text("Скасувати")).click()
            find(By.desc("Закрити помічника")).click()
            assertTrue(device.wait(Until.gone(By.desc("Закрити помічника")), 5000))
        } finally {
            ctx.stopService(Intent(ctx, StudyService::class.java))
            device.executeShellCommand("appops set " + ctx.packageName + " SYSTEM_ALERT_WINDOW default")
        }
    }
}
