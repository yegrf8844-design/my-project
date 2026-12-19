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

    @Test fun personalKeyCannotBeSentToProxy() {
        val token = "a".repeat(32)
        Access("", "sk-" + token).validate()
        Access("https://example.org/ask", token).validate()
        assertThrows(IllegalArgumentException::class.java) { Access("https://example.org/ask", "sk-" + token).validate() }
        for (url in listOf("http://example.org/ask", "https://u@host.org/ask",
            "https://host.org/ask?data=x", "https://host.org/other", "https://host.org:8080/ask")) {
            assertThrows(IllegalArgumentException::class.java) { Access(url, token).validate() }
        }
    }

    @Test fun sendsOnlyQuestionToRelay() {
        val json = Protocol.request("2 + 2", false)
        assertEquals(1, json.length())
        assertEquals("2 + 2", json.getString("question"))
        val direct = Protocol.request("Як?", true)
        assertFalse(direct.getBoolean("store"))
        assertEquals("Як?", direct.getString("input"))
        val format = direct.getJSONObject("text").getJSONObject("format")
        assertTrue(format.getBoolean("strict"))
        val schema = format.getJSONObject("schema")
        val properties = schema.getJSONObject("properties")
        assertEquals(1, properties.length())
        assertTrue(properties.has("answer"))
        assertEquals(1, schema.getJSONArray("required").length())
        assertThrows(IllegalArgumentException::class.java) { Protocol.request(" ", false) }
        assertThrows(IllegalArgumentException::class.java) { Protocol.request("x".repeat(4001), true) }
    }

    @Test fun parsesResponsesApiAndRelay() {
        val response = JSONObject("""{"output":[{"type":"reasoning"},{"content":[{"type":"output_text"}]}]}""")
        val payload = JSONObject().put("answer", "4").put("why", "Дві пари.")
        response.getJSONArray("output").getJSONObject(1).getJSONArray("content")
            .getJSONObject(0).put("text", payload.toString())
        val expected = "4"
        assertEquals(expected, Protocol.parse(response, true))
        assertEquals(expected, Protocol.parse(payload, false))
        assertEquals(expected, Protocol.parse(JSONObject().put("answer", "4"), false))
    }

    @Test fun incompleteOrRefusedIsNotAnAnswer() {
        assertThrows(StudyError::class.java) { Protocol.parse(JSONObject("""{"output":[]}"""), true) }
        assertThrows(StudyError::class.java) { Protocol.parse(JSONObject("""{"status":"incomplete"}"""), true) }
        assertThrows(StudyError::class.java) { Protocol.parse(JSONObject("""{"output":[{"content":[{"type":"refusal"}]}]}"""), true) }
    }
}
