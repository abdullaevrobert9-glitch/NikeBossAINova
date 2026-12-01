package com.nikeboss.ai.nova

/** Сравнивает сказанное название с названиями приложений на двух языках. */
object NovaMatch {

    // Что говорят -> как называется, когда по звучанию не угадать
    private val aliases = mapOf(
        "телега" to "telegram", "телегу" to "telegram",
        "вк" to "vk", "вконтакте" to "vk",
        "инста" to "instagram", "инсту" to "instagram",
        "гмейл" to "gmail", "джимейл" to "gmail", "почту" to "gmail",
        "чатгпт" to "chatgpt", "чатжпт" to "chatgpt", "чатджипити" to "chatgpt",
        "вотсап" to "whatsapp", "вацап" to "whatsapp",
        "плеймаркет" to "playmarket", "магазинприложений" to "playstore",
        "звонилку" to "телефон", "фотки" to "галерея", "смски" to "сообщения"
    )

    private val letters = mapOf(
        'а' to "a", 'б' to "b", 'в' to "v", 'г' to "g", 'д' to "d", 'е' to "e",
        'ж' to "zh", 'з' to "z", 'и' to "i", 'й' to "i", 'к' to "k", 'л' to "l",
        'м' to "m", 'н' to "n", 'о' to "o", 'п' to "p", 'р' to "r", 'с' to "s",
        'т' to "t", 'у' to "u", 'ф' to "f", 'х' to "h", 'ц' to "ts", 'ч' to "ch",
        'ш' to "sh", 'щ' to "sh", 'ъ' to "", 'ы' to "i", 'ь' to "", 'э' to "e",
        'ю' to "iu", 'я' to "ia"
    )

    fun normalize(value: String): String =
        value.lowercase().replace('ё', 'е').filter { it.isLetterOrDigit() }

    // Приводит русское и английское написание к общему «звучанию»
    fun sound(value: String): String {
        val text = StringBuilder()
        normalize(value).forEach { text.append(letters[it] ?: it.toString()) }
        var s = text.toString()
        listOf(
            "tch" to "ch", "dzh" to "g", "ck" to "k", "ph" to "f", "wh" to "v",
            "ch" to "h", "th" to "t", "ou" to "u", "oo" to "u", "ee" to "i",
            "au" to "o", "w" to "v", "y" to "i", "c" to "k", "q" to "k",
            "x" to "ks", "j" to "g"
        ).forEach { (from, to) -> s = s.replace(from, to) }
        s = s.replace(Regex("(.)\\1+"), "$1")
        if (s.length > 3 && s.endsWith("e")) s = s.dropLast(1)
        return s
    }

    private fun skeleton(value: String): String =
        value.filterIndexed { index, c -> index == 0 || c !in "aeiou" }

    private fun edits(a: String, b: String): Int {
        var row = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val next = IntArray(b.length + 1)
            next[0] = i
            for (j in 1..b.length) {
                val change = if (a[i - 1] == b[j - 1]) 0 else 1
                next[j] = minOf(next[j - 1] + 1, row[j] + 1, row[j - 1] + change)
            }
            row = next
        }
        return row[b.length]
    }

    private fun queries(spoken: String): List<String> {
        val base = normalize(spoken)
        val list = mutableListOf(base)
        // «камеру» -> «камера»
        if (base.endsWith("у")) list.add(base.dropLast(1) + "а")
        if (base.endsWith("ю")) list.add(base.dropLast(1) + "я")
        return (list.mapNotNull { aliases[it] } + list).filter { it.isNotEmpty() }.distinct()
    }

    // Оценка совпадения от 0 до 100
    fun score(spoken: String, name: String): Int {
        val target = normalize(name)
        if (target.isEmpty()) return 0
        var best = 0

        for (query in queries(spoken)) {
            if (query == target) return 100
            val a = sound(query)
            val b = sound(target)
            if (a.isEmpty() || b.isEmpty()) continue

            val longest = maxOf(a.length, b.length)
            val similar = 100 - edits(a, b) * 100 / longest
            val value = when {
                a == b -> 95
                a.length >= 4 && skeleton(a) == skeleton(b) && similar >= 60 -> 85
                a.length >= 3 && b.startsWith(a) -> 70 + 15 * a.length / b.length
                a.length >= 4 && b.contains(a) -> 66
                a.length >= 4 && similar >= 70 -> similar - 5
                else -> 0
            }
            best = maxOf(best, value)
        }
        return best
    }

    /** Лучший вариант: у каждого приложения может быть несколько названий. */
    fun <T> best(spoken: String, items: List<T>, names: (T) -> List<String>): T? {
        var winner: T? = null
        var top = 59
        var length = Int.MAX_VALUE

        for (item in items) {
            for (name in names(item)) {
                val value = score(spoken, name)
                if (value > top || (value == top && winner != null && name.length < length)) {
                    winner = item
                    top = value
                    length = name.length
                }
            }
        }
        return winner
    }
}
