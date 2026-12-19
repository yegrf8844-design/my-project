package ua.svitlo.study

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

object Homework {
    const val LIMIT = 4000
    private val clock = Regex("""^\d{1,2}:\d{2}(\s+[^\p{L}]*)?$""")
    private val mathPrefix = Regex("""^(?:обчисли(?:ти)?|скільки (?:буде|дорівнює)|вычисли(?:ть)?|сколько будет|calculate|what is)\s*[:=]?\s*""", RegexOption.IGNORE_CASE)
    private val of = Regex("""(\d+(?:[.,]\d+)?)\s*%\s*(?:від|от|of)\s*(\d+(?:[.,]\d+)?)""", RegexOption.IGNORE_CASE)

    fun clean(input: String): String = input.lineSequence()
        .map { it.trim().replace("<|", "‹").replace("|>", "›") }
        .filter { it.isNotBlank() && !clock.matches(it) }
        .joinToString("\n").take(LIMIT)

    fun instant(text: String): String? {
        if (text.isBlank()) return null
        for (task in Bank.topics.values.flatten()) {
            if (text.equals(task.question, ignoreCase = true)) return task.correct
        }
        val lines = text.lines()
        val line = if (lines.size == 1) text else lines.singleOrNull {
            it.endsWith("=?") || it.endsWith("= ?") || it.endsWith("=") || mathPrefix.containsMatchIn(it)
        } ?: return null
        if (line.length > 128) return null
        var expr = line.replaceFirst(mathPrefix, "").trim().trimEnd('?', '=', ' ')
        of.matchEntire(expr)?.let {
            expr = it.groupValues[1] + "/100*" + it.groupValues[2]
        }
        expr = expr.replace('×', '*').replace('∙', '*').replace('·', '*')
            .replace('÷', '/').replace('−', '-').replace(',', '.')
            .replace("²", "^2").replace("³", "^3")
        if (!expr.any { it in "+*/^-" } || !expr.all { it.isDigit() || it in " .()+-*/^" }) return null
        return try {
            val parsed = Calculator(expr).parse()
            if (parsed.scale() !in -100..100 || parsed.precision() > 80) null
            else {
                val precise = parsed.stripTrailingZeros()
                val rounded = if (precise.scale() > 12) precise.setScale(12, RoundingMode.HALF_UP) else precise
                val result = if (rounded.signum() == 0 && precise.signum() != 0) precise else rounded
                (if (result.compareTo(precise) == 0) "" else "≈ ") +
                    result.stripTrailingZeros().toPlainString().replace('.', ',')
            }
        } catch (_: IllegalArgumentException) { null }
          catch (_: ArithmeticException) { null }
    }

    // Expressions are parsed directly. No scripting engine is involved.
    private class Calculator(private val input: String) {
        private var pos = 0
        private val mc = MathContext.DECIMAL128
        private fun spaces() { while (input.getOrNull(pos) == ' ') pos++ }
        private fun consume(c: Char): Boolean {
            spaces()
            if (input.getOrNull(pos) != c) return false
            pos++
            return true
        }
        fun parse(): BigDecimal {
            val value = sum()
            spaces()
            require(pos == input.length)
            return value
        }
        private fun sum(): BigDecimal {
            var x = product()
            while (true) x = when {
                consume('+') -> x.add(product(), mc)
                consume('-') -> x.subtract(product(), mc)
                else -> return x
            }
        }
        private fun product(): BigDecimal {
            var x = unary()
            while (true) x = when {
                consume('*') -> x.multiply(unary(), mc)
                consume('/') -> x.divide(unary(), mc)
                else -> return x
            }
        }
        private fun unary(): BigDecimal {
            if (consume('-')) return unary().negate()
            if (consume('+')) return unary()
            val base = if (consume('(')) {
                val n = sum()
                require(consume(')'))
                n
            } else {
                spaces()
                val start = pos
                while (pos < input.length && (input[pos].isDigit() || input[pos] == '.')) pos++
                require(pos > start)
                input.substring(start, pos).toBigDecimal()
            }
            if (!consume('^')) return base
            val power = unary().intValueExact()
            require(power in 0..12 && !(power == 0 && base.signum() == 0))
            return base.pow(power, mc)
        }
    }

    fun shortAnswer(raw: String): String = raw.substringAfterLast("</think>")
        .substringBefore("<think>").substringBefore("<|").trim()
        .lineSequence().firstOrNull { it.isNotBlank() }.orEmpty()
        .replace(Regex("""^(?:Відповідь|Ответ|Answer)\s*:\s*""", RegexOption.IGNORE_CASE), "")
        .replace("**", "").trim().take(250)
}
