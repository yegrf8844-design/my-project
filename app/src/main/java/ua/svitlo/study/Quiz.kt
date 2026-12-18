package ua.svitlo.study

import kotlin.random.Random

data class Task(val question: String, val correct: String, val wrong: List<String>, val note: String) {
    fun options(random: Random) = (wrong + correct).shuffled(random)
}

object Bank {
    private fun q(prompt: String, right: String, b: String, c: String, note: String) =
        Task(prompt, right, listOf(b, c), note)
    val topics = linkedMapOf(
        "Математика" to listOf(
            q("Скільки буде 15 % від 240?", "36", "24", "40", "10 % — це 24, а 5 % — ще 12. Разом 36."),
            q("Розв’яжи рівняння 3x − 7 = 14.", "7", "3", "21", "Додай 7 до обох частин. Отримаєш 3x = 21. Поділи на 3."),
            q("Яка площа трикутника з основою 8 см і висотою до неї 5 см?", "20 см²", "40 см²", "13 см²", "Помнож основу на висоту й поділи навпіл. Маємо 8 × 5 ÷ 2 = 20."),
            q("Обчисли 2³ × 2².", "32", "64", "16", "За однакових основ додаємо показники. Отже, 2⁵ = 32."),
            q("Яке число є середнім арифметичним чисел 3, 5 і 13?", "7", "5", "10", "Сума чисел дорівнює 21. Ділимо її на кількість чисел, тобто на 3.")
        ),
        "Українська мова" to listOf(
            q("У якому слові правильно позначено наголос?", "катало́г", "ката́лог", "ка́талог", "В українській мові у слові «каталог» наголошуємо останній склад."),
            q("Яке слово є прислівником?", "швидко", "швидкий", "швидкість", "«Швидко» описує спосіб дії та відповідає на запитання «як?»."),
            q("Знайди правильне написання.", "пів яблука", "пів’яблука", "пів-яблука", "Коли йдеться про половину предмета, «пів» із родовим відмінком іменника пишемо окремо."),
            q("Як правильно звернутися до Олени?", "Олено!", "Олену!", "Олена!", "Для звертання використовуємо кличний відмінок. Форма імені Олена — Олено."),
            q("У якому слові потрібен апостроф?", "м…ята", "св…ято", "бур…як", "У слові «м’ята» після губного м перед я чути звук [й].")
        ),
        "Англійська мова" to listOf(
            q("She ___ to school every day.", "goes", "go", "going", "У Present Simple після she до go додаємо -es."),
            q("Choose the past tense of “write”.", "wrote", "written", "writed", "Форми неправильного дієслова — write, wrote, written. Для Past Simple потрібна друга."),
            q("There ___ two books on the desk.", "are", "is", "am", "Two books — множина, тож обираємо are."),
            q("I have lived here ___ 2020.", "since", "for", "during", "Since вказує на початок періоду. For вживаємо для його тривалості."),
            q("This box is ___ than that one.", "heavier", "heaviest", "more heavy", "У вищому ступені прикметника heavy замінюємо y на i й додаємо -er.")
        )
    )
}

class Quiz(val topic: String, private val random: Random = Random.Default,
           private val items: List<Task> = Bank.topics.getValue(topic).shuffled(random)) {
    var index = 0
        private set
    var chosen: String? = null
        private set
    private val mistakes = mutableListOf<Task>()
    val size get() = items.size
    val done get() = index == size
    val current get() = items[index]
    val score get() = index - mistakes.size
    var options = current.options(random)
        private set

    fun choose(value: String) {
        if (done || chosen != null || value !in options) return
        chosen = value
    }
    fun next() {
        if (done || chosen == null) return
        if (chosen != current.correct) mistakes += current
        index++
        chosen = null
        if (!done) options = current.options(random)
    }
    fun retry(): Quiz? = if (done && mistakes.isNotEmpty()) Quiz(topic, random, mistakes.shuffled(random)) else null
}
