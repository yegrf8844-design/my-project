package ua.svitlo.study

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class StudyTest {
    @Test fun allTasksArePlayable() {
        assertEquals(15, Bank.topics.values.sumOf { it.size })
        for (topic in Bank.topics.keys) {
            val quiz = Quiz(topic, Random(44))
            quiz.next()
            assertEquals(0, quiz.index)
            while (!quiz.done) {
                assertEquals(3, quiz.options.distinct().size)
                assertTrue(quiz.current.correct in quiz.options)
                quiz.choose(quiz.current.correct)
                quiz.choose(quiz.current.wrong.first())
                quiz.next()
            }
            assertEquals(5, quiz.score)
            assertNull(quiz.retry())
        }
    }

    @Test fun retryContainsOnlyMistakes() {
        val quiz = Quiz("Математика", Random(1))
        val missed = quiz.current
        quiz.choose(missed.wrong.first())
        quiz.next()
        while (!quiz.done) { quiz.choose(quiz.current.correct); quiz.next() }
        assertEquals(4, quiz.score)
        val again = checkNotNull(quiz.retry())
        assertEquals(1, again.size)
        assertEquals(missed, again.current)
    }

    @Test fun mathUsesOrderAndNeverExecutesText() {
        assertEquals("42", Homework.instant("6 × 7 = ?"))
        assertEquals("14", Homework.instant("Обчисли: 2 + 3 * 4"))
        assertEquals("36", Homework.instant("15% від 240"))
        assertEquals("8", Homework.instant("(9 - 5)² / 2"))
        assertEquals("1,75", Homework.instant("1,5 + 0,25"))
        assertEquals("-9", Homework.instant("-3²"))
        assertEquals("20", Homework.instant(Homework.clean("10:23\n4 × 5")))
        assertNull(Homework.instant("3/0"))
        assertNull(Homework.instant("2+3;4"))
        assertNull(Homework.instant("два + 2"))
        assertNull(Homework.instant("2^500"))
    }

    @Test fun protectsPuterTokenAndSendsOnlyText() {
        assertThrows(IllegalArgumentException::class.java) { Access("sk-" + "a".repeat(36)).validate() }
        val access = Access("q".repeat(50))
        assertFalse(access.toString().contains(access.secret))
        val body = Protocol.request("Яке місто?", access)
        assertEquals("puter-chat-completion", body.getString("interface"))
        assertEquals("ai-chat", body.getString("driver"))
        val args = body.getJSONObject("args")
        assertEquals(Protocol.MODEL, args.getString("model"))
        assertFalse(args.has("tools"))
        assertFalse(args.has("images"))
        assertEquals("Яке місто?", args.getJSONArray("messages").getJSONObject(1).getString("content"))
        assertThrows(IllegalArgumentException::class.java) { Protocol.request("", access) }
    }

    @Test fun insufficientAndUnknownCreditFailClosed() {
        val usage = JSONObject("""{"allowanceInfo":{"monthUsageAllowance":1000000,"remaining":500000}}""")
        assertEquals(500000L, Protocol.available(usage, 200000))
        assertThrows(StudyError::class.java) { Protocol.available(usage, 500001) }
        assertThrows(StudyError::class.java) { Protocol.available(JSONObject(), 30) }
        usage.getJSONObject("allowanceInfo").put("remaining", 1000010)
        assertThrows(StudyError::class.java) { Protocol.available(usage, 10) }
        usage.getJSONObject("allowanceInfo").put("remaining", 0)
        assertThrows(StudyError::class.java) { Protocol.available(usage, 1) }
        assertEquals(Protocol.QUOTA, Protocol.failure(402))
    }

    @Test fun reservesForInputAndMaximumOutputOrStopsOnPriceChange() {
        val model = JSONObject("""{"costs_currency":"usd-cents","input_cost_key":"prompt_tokens","output_cost_key":"completion_tokens","costs":{"tokens":1000000,"prompt_tokens":75,"completion_tokens":450}}""")
            .put("puterId", Protocol.MODEL)
        val catalog = JSONObject().put("models", org.json.JSONArray().put(model))
        val minimum = Protocol.reserve(catalog, "A")
        assertTrue(minimum > 640L * 450L)
        assertTrue(Protocol.reserve(catalog, "У".repeat(100)) > minimum)
        model.getJSONObject("costs").put("prompt_tokens", 76)
        assertThrows(StudyError::class.java) { Protocol.reserve(catalog, "abc") }
        assertThrows(StudyError::class.java) { Protocol.reserve(JSONObject(), "abc") }
    }

    @Test fun replyIsOnlyTheAnswer() {
        val normal = JSONObject("""{"success":true,"result":{"message":{"content":"Відповідь: **В. Париж**\nНаступний рядок"}}}""")
        assertEquals("В. Париж", Protocol.parse(normal))
        val parts = JSONObject("""{"result":{"message":{"content":[{"type":"text","text":"Київ"}]}}}""")
        assertEquals("Київ", Protocol.parse(parts))
        assertThrows(StudyError::class.java) { Protocol.parse(JSONObject("""{"success":false,"error":{"code":"insufficient_funds"}}""")) }
        assertThrows(StudyError::class.java) { Protocol.parse(JSONObject()) }
    }
}
