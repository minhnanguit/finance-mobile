package com.uit.finance.core.voice.domain

/**
 * Số tiền trong câu nói tiếng Việt, đã bỏ dấu + viết thường (`foldForSearch`). Hiểu cả chữ số ("45k",
 * "45.000", "1tr2", "1,5 triệu") lẫn chữ ("bốn lăm nghìn", "một trăm hai mươi nghìn", "hai trăm rưỡi",
 * "một triệu hai", "năm củ"). Số nhỏ hơn 1.000 không kèm đơn vị hiểu là nghìn đồng ("năm trăm" =
 * 500.000), như cách nói hằng ngày (VOICE-INPUT-PLAN L2).
 */
object VoiceAmountParser {

    /** Kết quả kèm vị trí trong câu, để bộ đọc bỏ phần số tiền khỏi ghi chú. */
    data class Match(val amountMinor: Long, val range: IntRange)

    fun parse(folded: String): Long? = find(folded)?.amountMinor

    /** Số trơn dưới 1.000 xét cuối cùng: trong "mua 2 bánh 40 nghìn" nó là số lượng. */
    fun find(folded: String): Match? =
        findDigits(folded, allowBare = false) ?: findWords(folded) ?: findDigits(folded, allowBare = true)

    /** Có số tiền rõ ràng: kèm đơn vị, từ 1.000, hoặc số trơn không đếm thứ gì ("cà phê 30", "gửi xe 5 bằng momo"; "2 áo" là số lượng). */
    fun isClear(folded: String): Boolean =
        (findDigits(folded, allowBare = false) ?: findWords(folded)) != null ||
            findDigits(folded, allowBare = true)?.let { AFTER_MONEY.containsMatchIn(folded.substring(it.range.last + 1)) } == true

    /** Sau số tiền là hết đoạn, hoặc cách trả / thời điểm; danh từ theo sau thì con số là số lượng. */
    private val AFTER_MONEY = Regex("^ *(?:$|(?:bang|qua|x+|tu|vi|hom|sang|trua|chieu|toi)(?![a-z0-9]))")

    // ---- Chữ số ----

    private const val UNIT = """(k|nghin|ngan|tr|trieu|cu|ty|ti)"""
    // Đuôi "1tr2" phải dính liền đơn vị; "25/11", "9:15" là ngày giờ, không phải tiền.
    private val DIGITS = Regex("""(?<![\w.,/:])(\d{1,3}(?:[.,]\d{3})+|\d+(?:[.,]\d+)?)\s*$UNIT?(\d{1,3})?(?![\w/:])""")

    /** Số đứng sau những từ này là ngày, giờ, tháng: "ngày 25", "lúc 9", "tháng 11". */
    private val DATE_PREFIX = Regex("""(ngay|thang|luc|nam|thu|tuan|gio|so)\s*$""")
    private val TIME_SUFFIX = Regex("""^\s*(h|g|gio|phut|ly|cai|chiec|nguoi|lan|ngay|thang|tuan)(?![a-z])""")

    private fun findDigits(folded: String, allowBare: Boolean): Match? {
        for (match in DIGITS.findAll(folded)) {
            val unitWord = match.groupValues[2]
            if (unitWord.isEmpty()) {
                if (DATE_PREFIX.containsMatchIn(folded.substring(0, match.range.first))) continue
                if (TIME_SUFFIX.containsMatchIn(folded.substring(match.range.last + 1))) continue
            }
            val number = match.groupValues[1]
            val unit = match.groupValues[2]
            val tail = match.groupValues[3]
            val multiplier = unitValue(unit)
            val value: Double = when {
                // "45.000", "1,250,000": phân cách hàng nghìn
                Regex("""\d{1,3}(?:[.,]\d{3})+""").matches(number) -> number.filter(Char::isDigit).toDouble()
                else -> number.replace(',', '.').toDoubleOrNull() ?: continue
            }
            var amount = value * (multiplier ?: 1L)
            // "1tr2" = 1,2 triệu; "2k5" = 2.500
            if (tail.isNotEmpty() && multiplier != null) {
                amount += tail.toDouble() * multiplier / pow10(tail.length)
            } else if (tail.isNotEmpty()) {
                continue
            }
            if (multiplier == null && amount < 1_000 && !allowBare) continue
            if (multiplier == null && amount < 1_000) amount *= 1_000 // "45" trong câu nói = 45 nghìn
            val result = amount.toLong()
            if (result in 1..MAX_AMOUNT) return Match(result, match.range)
        }
        return null
    }

    private fun pow10(n: Int): Long = (1..n).fold(1L) { acc, _ -> acc * 10 }

    private fun unitValue(unit: String): Long? = when (unit) {
        "k", "nghin", "ngan" -> 1_000L
        "tr", "trieu", "cu" -> 1_000_000L
        "ty", "ti" -> 1_000_000_000L
        else -> null
    }

    // ---- Chữ ----

    private val DIGIT_WORDS = mapOf(
        "khong" to 0, "mot" to 1, "hai" to 2, "ba" to 3, "bon" to 4, "tu" to 4,
        "nam" to 5, "lam" to 5, "nham" to 5, "sau" to 6, "bay" to 7, "tam" to 8, "chin" to 9,
    )
    private val TENS = setOf("muoi")
    private val TENS_ONLY_UNITS = setOf("lam", "nham")
    private val HUNDRED = setOf("tram")
    private val ZERO_LINK = setOf("linh", "le")
    private val HALF = setOf("ruoi", "ruou", "ruo")
    private val BIG = mapOf(
        "nghin" to 1_000L, "ngan" to 1_000L, "k" to 1_000L,
        "trieu" to 1_000_000L, "cu" to 1_000_000L, "tr" to 1_000_000L,
        "ty" to 1_000_000_000L, "ti" to 1_000_000_000L,
    )

    internal fun isNumberWord(word: String) =
        word in DIGIT_WORDS || word in TENS || word in HUNDRED || word in ZERO_LINK || word in HALF || word in BIG

    private val WORD = Regex("""[a-z]+""")

    private fun findWords(folded: String): Match? {
        val words = WORD.findAll(folded).toList()
        var i = 0
        while (i < words.size) {
            if (words[i].value !in DIGIT_WORDS && words[i].value !in TENS && words[i].value !in HUNDRED) {
                i++
                continue
            }
            // "lăm", "nhăm" chỉ đứng sau hàng chục; đứng đầu thì là chữ khác bỏ dấu trùng ("đi làm" → "lam").
            if (words[i].value in TENS_ONLY_UNITS) {
                i++
                continue
            }
            var j = i
            while (j < words.size && isNumberWord(words[j].value)) j++
            val run = words.subList(i, j).map { it.value }
            val value = evaluate(run)
            // Một chữ số đứng riêng ("ba", "tư") thường không phải số tiền: chỉ nhận khi có đơn vị.
            val meaningful = run.size > 1 || run.any { it in BIG }
            if (value != null && meaningful && value in 1..MAX_AMOUNT) {
                return Match(value, words[i].range.first..words[j - 1].range.last)
            }
            i = j
        }
        return null
    }

    /** Đọc một dãy chữ số tiếng Việt liền nhau. [plain]: lấy đúng số đã nói, không hiểu số nhỏ là nghìn (ngoại tệ). */
    internal fun evaluate(run: List<String>, plain: Boolean = false): Long? {
        var total = 0L
        var section = 0L // phần dưới 1.000 của đơn vị lớn đang đọc
        var pending: Int? = null // chữ số chưa biết nhân với gì
        var afterTens = false // vừa đọc "mươi" hoặc "linh": chữ số kế tiếp là hàng đơn vị
        var afterHundred = false
        var lastBig = 0L
        var sawBig = false
        for (word in run) {
            when {
                word in DIGIT_WORDS -> {
                    val d = DIGIT_WORDS.getValue(word)
                    when {
                        afterTens -> { section += d; afterTens = false }
                        // "bốn lăm" = 45, "hai trăm năm" sau "trăm" vẫn là hàng chục ("hai trăm năm" = 250)
                        pending != null -> { section += pending * 10L + d; pending = null }
                        else -> pending = d
                    }
                }
                word in TENS -> {
                    section += (pending ?: 1) * 10L
                    pending = null
                    afterTens = true
                }
                word in HUNDRED -> {
                    section += (pending ?: 1) * 100L
                    pending = null
                    afterHundred = true
                    afterTens = false
                }
                word in ZERO_LINK -> afterTens = true
                word in HALF -> {
                    when {
                        pending == null && afterHundred && section % 100 == 0L -> section += 50
                        pending == null && section == 0L && lastBig > 0 -> total += lastBig / 2
                        else -> return null
                    }
                }
                word in BIG -> {
                    val unit = BIG.getValue(word)
                    // "hai trăm năm" → pending 5 sau "trăm" là hàng chục: 250
                    if (pending != null && afterHundred) { section += pending * 10L; pending = null }
                    section += pending ?: 0
                    pending = null
                    total += (if (section == 0L) 1L else section) * unit
                    section = 0
                    lastBig = unit
                    sawBig = true
                    afterTens = false
                    afterHundred = false
                }
            }
        }
        pending?.let { d ->
            when {
                // "một triệu hai" = 1.200.000, "ba nghìn rưỡi" đã xử lý ở HALF
                section == 0L && lastBig > 0 -> total += d * lastBig / 10
                afterHundred -> section += d * 10L
                else -> section += d
            }
        }
        total += section
        if (!plain && !sawBig && total in 1 until 1_000) total *= 1_000
        return total.takeIf { it > 0 }
    }

    /** 10^15, cùng giới hạn số tiền của ledger. */
    const val MAX_AMOUNT = 1_000_000_000_000_000L
}
