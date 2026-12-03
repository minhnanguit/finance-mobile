package com.uit.finance.core.voice.domain

import com.uit.finance.core.common.money.Currencies

/**
 * Số tiền ngoại tệ trong câu nói ("12 đô", "12.5 usd", "mười hai đô rưỡi", "$5"), theo đơn vị chính, không áp quy
 * tắc "số trơn là nghìn" (VOICE-INPUT-PLAN-v3 L3). So khớp trên chữ **có dấu**: bỏ dấu thì "đô" trùng "đồ", "đỏ".
 */
internal object VoiceForeignAmount {

    /**
     * @param amountMinor `null` khi câu nêu ngoại tệ mà không đọc chắc được số: để trống, không đoán
     * @param tokens vị trí các từ của số tiền, để bỏ khỏi ghi chú
     */
    class Match(val currency: String, val amountMinor: Long?, val tokens: IntRange)

    private val UNITS = mapOf(
        "đô" to "USD", "đo\u0302" to "USD", "usd" to "USD", "dollar" to "USD", "dollars" to "USD", "$" to "USD",
        "euro" to "EUR", "eur" to "EUR", "€" to "EUR",
        "yên" to "JPY", "won" to "KRW", "tệ" to "CNY",
    )
    private val PLAIN = Regex("""\d{1,12}(?:[.,]\d{1,2})?""")
    private val GROUPED = Regex("""\d{1,3}(?:[.,]\d{3})+""")
    private val GLUED = Regex("""(\$|€)?(\d[\d.,]*)(\$|€|usd|eur)?""")

    /** [originals]: từ gốc viết thường còn dấu; [folded]: cùng từ đó đã bỏ dấu. */
    fun find(originals: List<String>, folded: List<String>): Match? {
        originals.forEachIndexed { index, word ->
            GLUED.matchEntire(word)?.let { glued ->
                val unit = glued.groupValues[1].ifEmpty { glued.groupValues[3] }
                val currency = UNITS[unit] ?: return@let
                return Match(currency, toMinor(glued.groupValues[2], currency), index..index)
            }
            val currency = UNITS[word] ?: return@forEachIndexed
            val start = numberStart(folded, index) ?: return@forEachIndexed
            return read(folded, start, index, currency)
        }
        return null
    }

    /** Từ đầu tiên của dãy số đứng ngay trước đơn vị; `null` khi trước đó không phải số ("thủ đô"). */
    private fun numberStart(folded: List<String>, unit: Int): Int? {
        var start = unit
        while (start > 0 && isNumber(folded[start - 1])) start--
        return start.takeIf { it < unit }
    }

    private fun isNumber(word: String) = word.first().isDigit() || VoiceAmountParser.isNumberWord(word)

    private fun read(folded: List<String>, start: Int, unit: Int, currency: String): Match {
        val number = folded.subList(start, unit)
        var minor = if (number.size == 1 && number[0].first().isDigit()) {
            toMinor(number[0], currency)
        } else if (number.none { it.first().isDigit() }) {
            VoiceAmountParser.evaluate(number, plain = true)?.let { scale(it, currency) }
        } else {
            null // "2 nghìn đô": trộn chữ số và chữ, để trống
        }
        var end = unit
        if (folded.getOrNull(end + 1) == "la") end++ // "đô la"
        val next = folded.getOrNull(end + 1)
        if (next == "ruoi") {
            end++
            val half = scale(1, currency)?.takeIf { it % 2 == 0L }?.div(2)
            minor = if (minor != null && half != null) minor + half else null
        } else if (next != null && isNumber(next)) {
            minor = null // "mười hai đô năm mươi": có thể là xu, không đoán
        }
        return Match(currency, minor?.takeIf { it in 1..VoiceAmountParser.MAX_AMOUNT }, start..end)
    }

    private fun toMinor(text: String, currency: String): Long? {
        if (GROUPED.matches(text)) return text.filter(Char::isDigit).toLongOrNull()?.let { scale(it, currency) }
        if (!PLAIN.matches(text)) return null
        val parts = text.split('.', ',')
        val fraction = parts.getOrElse(1) { "" }
        val digits = Currencies.minorDigits(currency)
        if (fraction.length > digits) return null
        return (parts[0] + fraction.padEnd(digits, '0')).toLongOrNull()?.takeIf { it in 1..VoiceAmountParser.MAX_AMOUNT }
    }

    private fun scale(major: Long, currency: String): Long? {
        var result = major
        repeat(Currencies.minorDigits(currency)) { result *= 10 }
        return result.takeIf { major in 1..VoiceAmountParser.MAX_AMOUNT && it in 1..VoiceAmountParser.MAX_AMOUNT }
    }
}
