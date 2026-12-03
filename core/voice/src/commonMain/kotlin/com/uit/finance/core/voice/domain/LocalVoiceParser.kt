package com.uit.finance.core.voice.domain

import com.uit.finance.core.common.text.foldForSearch
import com.uit.finance.core.ledger.domain.model.Account
import com.uit.finance.core.ledger.domain.model.Category
import com.uit.finance.core.ledger.domain.model.CategoryKind
import com.uit.finance.core.ledger.domain.model.TransactionType
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.minus

/**
 * Bộ đọc câu nói chạy trên máy (VOICE-INPUT-PLAN L1–L7): dùng khi tắt AI, mất mạng hoặc dịch vụ AI
 * lỗi, và để đối chiếu số tiền với AI (L8). Kotlin thuần, không cần mạng.
 */
object LocalVoiceParser {

    /**
     * Một từ của câu gốc (giữ dấu, để làm ghi chú) và dạng đã bỏ dấu (để so khớp). [amount] là dạng bỏ dấu dùng để tìm
     * số tiền: từ chỉ trùng chữ số sau khi bỏ dấu ("từ"/"tư", "bà"/"ba", "máy bay"/"bảy") bị thay bằng "x…".
     */
    private class Token(val original: String, val folded: String, val amount: String)

    /** Một đoạn câu: các từ và chuỗi đã bỏ dấu ghép bằng một dấu cách, kèm vị trí từng từ trong chuỗi đó. */
    private class Segment(val tokens: List<Token>) {
        val folded: String = tokens.joinToString(" ") { it.folded }
        val amountText: String = tokens.joinToString(" ") { it.amount }
        val ranges: List<IntRange> = buildList {
            var start = 0
            tokens.forEach { token ->
                add(start until start + token.folded.length)
                start += token.folded.length + 1
            }
        }

        fun foreign(): VoiceForeignAmount.Match? =
            VoiceForeignAmount.find(tokens.map { it.original.lowercase() }, tokens.map { it.amount })

        fun hasAmount(): Boolean = foreign() != null || VoiceAmountParser.isClear(amountText)
    }

    /** Đoạn giữa hai chỗ ngắt; [separator] là từ nối đứng trước nó ("và", "rồi", "với"), `null` khi ngắt bằng dấu phẩy. */
    private class Piece(val separator: Token?, val tokens: List<Token>)

    fun parse(text: String, context: VoiceContext): List<VoiceDraft> {
        val accented = text.any { it.code > 127 }
        val tokens = text.split(Regex("""\s+""")).filter { it.isNotBlank() }.mapNotNull { raw ->
            val folded = raw.foldForSearch()
            if (folded.trimEnd(',', ';', '.').isBlank()) null else Token(raw, folded, amountForm(raw, folded, accented))
        }
        if (tokens.isEmpty()) return emptyList()
        val all = Segment(tokens.map { it.trimmed() })
        val segments = merge(split(tokens))
        val sharedDate = parseDate(all.folded, context.today)
        // Cả câu chỉ nhắc một ví thì ví đó áp cho mọi khoản (N11).
        val sharedAccount = mentions(all.folded, context.accounts).map { it.account.id }.distinct().singleOrNull()
        return segments.take(MAX_DRAFTS).map { segment -> parseOne(segment, context, sharedDate, sharedAccount) }
    }

    private fun Token.trimmed(): Token = Token(
        original.trimEnd(',', ';', '.'),
        folded.trimEnd(',', ';', '.'),
        amount.trimEnd(',', ';', '.'),
    )

    private fun amountForm(raw: String, folded: String, accented: Boolean): String {
        val word = raw.lowercase().trimEnd(',', ';', '.')
        val foldedWord = folded.trimEnd(',', ';', '.')
        // Câu gõ không dấu, hoặc chữ ở dạng tổ hợp (NFD): không phân biệt được, giữ nguyên.
        if (!accented || word.any { it in '\u0300'..'\u036F' }) return folded
        if (!VoiceAmountParser.isNumberWord(foldedWord) || word in NUMBER_WORDS) return folded
        return "x".repeat(foldedWord.length) + folded.substring(foldedWord.length)
    }

    /** Cắt câu ở dấu phẩy, chấm phẩy và các từ "và", "rồi", "với". */
    private fun split(tokens: List<Token>): List<Piece> {
        val result = mutableListOf<Piece>()
        var separator: Token? = null
        var current = mutableListOf<Token>()
        fun close() {
            if (current.isNotEmpty()) result += Piece(separator, current)
            separator = null
            current = mutableListOf()
        }
        tokens.forEachIndexed { index, token ->
            val previous = tokens.getOrNull(index - 1)?.folded
            val word = token.original.lowercase()
            if (word in SEPARATORS && !(token.folded == "roi" && previous in PAST_MARKERS)) {
                close()
                separator = token
                return@forEachIndexed
            }
            current += token.trimmed()
            if (token.folded.endsWith(',') || token.folded.endsWith(';')) close()
        }
        close()
        return result
    }

    /**
     * Mỗi khoản phải có số tiền riêng (L8). Đoạn không có thì nhập vào khoản sau ("hôm qua, cà phê 30"; "ăn phở và cà phê
     * 70 nghìn"), hoặc khoản trước khi nó là phần đuôi ("30 nghìn với bạn", "…, phí 1 nghìn").
     */
    private fun merge(pieces: List<Piece>): List<Segment> {
        val result = mutableListOf<MutableList<Token>>()
        val carry = mutableListOf<Token>()
        var carrySeparator: Token? = null
        pieces.forEach { piece ->
            val segment = Segment(piece.tokens)
            val previous = result.lastOrNull()
            val isFee = piece.tokens.first().folded == "phi" && previous != null && carry.isEmpty() &&
                TRANSFER_VERB.containsMatchIn(Segment(previous).folded)
            when {
                isFee -> previous?.addAll(piece.tokens)
                segment.hasAmount() -> {
                    if (carry.isNotEmpty()) piece.separator?.let { carry += it }
                    result += (carry + piece.tokens).toMutableList()
                    carry.clear()
                }
                previous != null && carry.isEmpty() && piece.separator?.folded == "voi" -> {
                    previous += piece.separator
                    previous += piece.tokens
                }
                else -> {
                    if (carry.isEmpty()) carrySeparator = piece.separator else piece.separator?.let { carry += it }
                    carry += piece.tokens
                }
            }
        }
        if (carry.isNotEmpty()) {
            val last = result.lastOrNull()
            if (last == null) {
                result += carry
            } else {
                carrySeparator?.let { last += it }
                last += carry
            }
        }
        return result.map(::Segment)
    }

    // ---- Ví và chuyển tiền ----

    private class Mention(val account: Account, val range: IntRange)

    /** Các ví được nhắc, theo thứ tự trong câu. Tên dài thắng tên ngắn nằm trong nó. */
    private fun mentions(folded: String, accounts: List<Account>): List<Mention> {
        val found = accounts.filter { !it.archived }.flatMap { account ->
            val name = account.name.foldForSearch()
            if (name.isBlank()) {
                emptyList()
            } else {
                Regex("""(?<![a-z0-9])${Regex.escape(name)}(?![a-z0-9])""").findAll(folded).map { Mention(account, it.range) }.toList()
            }
        }.sortedByDescending { it.range.last - it.range.first }
        val kept = mutableListOf<Mention>()
        found.forEach { candidate ->
            if (kept.none { it.range.first <= candidate.range.last && candidate.range.first <= it.range.last }) kept += candidate
        }
        return kept.sortedBy { it.range.first }
    }

    private class Transfer(val from: Account?, val to: Account)

    /**
     * Chuyển tiền chỉ khi câu đưa tiền tới một ví của chính người dùng (N4): có ví nhận, và có ví đi hoặc động từ chuyển.
     * "Chuyển khoản … qua momo" là trả tiền bằng momo, không phải chuyển tiền, trừ khi nêu đủ hai ví.
     */
    private fun transferOf(folded: String, mentions: List<Mention>): Transfer? {
        fun before(mention: Mention) = folded.substring(0, mention.range.first)
        val from = mentions.firstOrNull { FROM_ROLE.containsMatchIn(before(it)) }
        val to = mentions.firstOrNull { it !== from && TO_ROLE.containsMatchIn(before(it)) }
            ?: mentions.firstOrNull { from != null && it !== from && TOP_UP_ROLE.containsMatchIn(before(it)) }
            ?: return null
        if (from?.account?.id == to.account.id) return null
        val verb = TRANSFER_VERB.containsMatchIn(folded) && !folded.contains("chuyen khoan")
        return if (from != null || verb) Transfer(from?.account, to.account) else null
    }

    private fun parseOne(segment: Segment, context: VoiceContext, sharedDate: LocalDate?, sharedAccountId: String?): VoiceDraft {
        val folded = segment.folded
        val mentions = mentions(folded, context.accounts)
        val date = parseDate(folded, context.today) ?: sharedDate
        // Tên ví và chữ "từ" đứng trước nó không phải số tiền ("hai triệu từ VCB", gõ không dấu là "hai trieu tu").
        val amountText = mentions.fold(segment.amountText) { text, mention ->
            val role = FROM_ROLE.find(text.substring(0, mention.range.first))?.range?.first ?: mention.range.first
            text.mask(role..mention.range.last)
        }
        transferOf(folded, mentions)?.let { return transferDraft(it, segment, amountText, date, context) }

        // Tiền tệ theo câu nói, không theo ví (N6): nêu ngoại tệ thì không đọc theo kiểu tiền Việt nữa.
        val foreign = segment.foreign()
        val amount = if (foreign == null) VoiceAmountParser.find(amountText) else null
        val amountRange = foreign?.let { segment.ranges[it.tokens.first].first..segment.ranges[it.tokens.last].last } ?: amount?.range
        // "được mẹ cho", "được anh tặng" → so khớp như "được cho" / "được tặng".
        val meaning = GIVEN.replace(folded) { "duoc " + it.groupValues[1] }
        val income = INCOME_WORDS.containsMatchIn(meaning)
        val kind = if (income) CategoryKind.INCOME else CategoryKind.EXPENSE
        val account = mentions.maxByOrNull { it.range.last - it.range.first }
        return VoiceDraft(
            type = if (income) TransactionType.INCOME else TransactionType.EXPENSE,
            amountMinor = if (foreign != null) foreign.amountMinor else amount?.amountMinor,
            currency = foreign?.currency ?: VND,
            categoryId = findCategory(meaning, kind, context.categories)?.id,
            accountId = account?.account?.id ?: sharedAccountId,
            occurredOn = date,
            note = noteOf(segment, listOfNotNull(amountRange, account?.range)),
        )
    }

    private fun transferDraft(
        transfer: Transfer,
        segment: Segment,
        amountText: String,
        date: LocalDate?,
        context: VoiceContext,
    ): VoiceDraft {
        val source = transfer.from ?: context.accounts.firstOrNull { it.id == context.defaultAccountId && !it.archived }
        // Ví nhận phải khác ví đi và cùng tiền tệ (N5); sai thì để người dùng chọn.
        val counter = transfer.to.takeIf { source != null && it.id != source.id && it.currency == source.currency }
        val feeAt = FEE_WORD.find(amountText)?.range
        val foreign = segment.foreign()
        val main = if (feeAt == null) amountText else amountText.substring(0, feeAt.first)
        val fee = feeAt?.let { VoiceAmountParser.parse(amountText.substring(it.last + 1)) }
        return VoiceDraft(
            type = TransactionType.TRANSFER,
            amountMinor = if (foreign != null) foreign.amountMinor else VoiceAmountParser.parse(main),
            currency = foreign?.currency ?: VND,
            categoryId = null,
            accountId = source?.id,
            occurredOn = date,
            note = null,
            feeMinor = fee.takeIf { foreign == null },
            counterAccountId = counter?.id,
        )
    }

    private fun String.mask(range: IntRange): String = replaceRange(range, "x".repeat(range.last - range.first + 1))

    private val FROM_ROLE = Regex("""(?<![a-z0-9])tu\s+(?:(?:vi|tai khoan|the)\s+)?$""")
    private val TO_ROLE = Regex("""(?<![a-z0-9])(?:sang|qua|vao|ve|den)\s+(?:(?:vi|tai khoan|the)\s+)?$""")
    private val TOP_UP_ROLE = Regex("""(?<![a-z0-9])nap\s+(?:tien\s+)?(?:cho\s+)?(?:(?:vi|tai khoan|the)\s+)?$""")
    private val TRANSFER_VERB = Regex("""(?<![a-z0-9])(?:chuyen|rut|nap)(?![a-z0-9])""")
    private val FEE_WORD = Regex("""(?<![a-z0-9])phi(?![a-z0-9])""")
    private val SEPARATORS = setOf("và", "va", "rồi", "roi", "với", "voi")
    private val PAST_MARKERS = setOf("tuan", "hom", "thang", "nam", "bua")

    /** Cách viết có dấu của các chữ số và đơn vị. */
    private val NUMBER_WORDS = setOf(
        "không", "một", "mốt", "hai", "ba", "bốn", "tư", "năm", "lăm", "nhăm", "sáu", "bảy", "bẩy", "tám", "chín", "mười", "mươi",
        "trăm", "linh", "lẻ", "rưỡi", "rưởi", "nghìn", "ngàn", "triệu", "củ", "tỷ", "tỉ", "k", "tr",
    )

    // ---- Danh mục ----

    /** Từ khoá theo `templateKey` của danh mục mặc định server tạo sẵn. */
    private val KEYWORDS: Map<String, List<String>> = mapOf(
        "food" to listOf("an", "uong", "pho", "com", "bun", "mi", "banh", "ca phe", "cafe", "tra sua", "nha hang", "an trua",
            "an sang", "an toi", "do an", "nuoc", "highlands", "starbucks", "lau", "nuong", "che", "kem"),
        "transport" to listOf("grab", "be", "xang", "gui xe", "taxi", "xe om", "ve xe", "xe buyt", "bus", "do xang", "sua xe", "ve may bay", "gojek"),
        "shopping" to listOf("mua", "ao", "quan", "giay", "dep", "sieu thi", "shopee", "lazada", "tiki", "my pham", "tui"),
        "bills" to listOf("tien dien", "tien nuoc", "internet", "wifi", "dien thoai", "nap tien", "hoa don", "cuoc"),
        "housing" to listOf("tien nha", "thue nha", "tien phong", "phi quan ly"),
        "health" to listOf("thuoc", "kham", "benh vien", "bac si", "nha khoa", "bao hiem"),
        "education" to listOf("hoc phi", "sach", "khoa hoc", "hoc them", "tai lieu"),
        "entertainment" to listOf("xem phim", "phim", "game", "karaoke", "du lich", "netflix", "spotify", "choi"),
        "family" to listOf("bo me", "con", "gia dinh", "dam cuoi", "dam gio", "mung", "bieu"),
        "fee" to listOf("phi", "phi giao dich", "phi chuyen"),
        "salary" to listOf("luong"),
        "bonus" to listOf("thuong"),
        "investment" to listOf("lai", "co tuc", "chung khoan", "dau tu"),
        "gift" to listOf("duoc cho", "qua", "li xi", "mung tuoi"),
    )

    private fun findCategory(segment: String, kind: CategoryKind, categories: List<Category>): Category? {
        val usable = categories.filter { it.kind == kind && !it.archived }
        // 1. Tên danh mục người dùng đặt xuất hiện trong câu (dài nhất thắng).
        usable.map { it to it.name.foldForSearch() }
            .filter { (_, name) -> name.length >= 3 && Regex("""\b${Regex.escape(name)}\b""").containsMatchIn(segment) }
            .maxByOrNull { (_, name) -> name.length }
            ?.let { return it.first }
        // 2. Từ khoá theo danh mục mặc định: khớp dài nhất thắng ("phi giao dich" hơn "phi").
        val best = KEYWORDS.flatMap { (key, words) -> words.map { key to it } }
            .filter { (_, word) -> Regex("""\b${Regex.escape(word)}\b""").containsMatchIn(segment) }
            .maxByOrNull { (_, word) -> word.length }
            ?: return null
        return usable.firstOrNull { it.templateKey == best.first }
    }

    // ---- Ngày ----

    private val WEEKDAYS = mapOf(
        "thu hai" to DayOfWeek.MONDAY, "thu ba" to DayOfWeek.TUESDAY, "thu tu" to DayOfWeek.WEDNESDAY,
        "thu nam" to DayOfWeek.THURSDAY, "thu sau" to DayOfWeek.FRIDAY, "thu bay" to DayOfWeek.SATURDAY,
        "chu nhat" to DayOfWeek.SUNDAY,
    )
    private val DAY_MONTH = Regex("""\b(\d{1,2})\s*(?:/|thang)\s*(\d{1,2})\b""")
    private val DAY_ONLY = Regex("""\bngay\s+(\d{1,2})\b""")

    internal fun parseDate(folded: String, today: LocalDate): LocalDate? {
        when {
            Regex("""\bhom kia\b""").containsMatchIn(folded) -> return today.minus(DatePeriod(days = 2))
            Regex("""\b(hom qua|toi qua|dem qua|sang qua|trua qua|chieu qua)\b""").containsMatchIn(folded) ->
                return today.minus(DatePeriod(days = 1))
            Regex("""\b(hom nay|sang nay|trua nay|chieu nay|toi nay)\b""").containsMatchIn(folded) -> return today
        }
        WEEKDAYS.entries.firstOrNull { (words, _) -> Regex("""\b$words\b""").containsMatchIn(folded) }?.let { (_, day) ->
            val lastWeek = Regex("""\btuan (truoc|roi)\b""").containsMatchIn(folded)
            var back = (today.dayOfWeek.isoDayNumber - day.isoDayNumber + 7) % 7
            if (lastWeek) back += 7
            return today.minus(DatePeriod(days = back))
        }
        DAY_MONTH.find(folded)?.let { match ->
            val day = match.groupValues[1].toInt()
            val month = match.groupValues[2].toInt()
            val candidate = runCatching { LocalDate(today.year, month, day) }.getOrNull() ?: return null
            return if (candidate > today) runCatching { LocalDate(today.year - 1, month, day) }.getOrNull() else candidate
        }
        DAY_ONLY.find(folded)?.let { match ->
            val day = match.groupValues[1].toInt()
            val thisMonth = runCatching { LocalDate(today.year, today.month, day) }.getOrNull() ?: return null
            return if (thisMonth > today) thisMonth.minus(DatePeriod(months = 1)) else thisMonth
        }
        return null
    }

    // ---- Ghi chú ----

    private val NOISE = Regex(
        """\b(hom nay|hom qua|hom kia|sang nay|trua nay|chieu nay|toi nay|toi qua|dem qua|sang qua|trua qua|chieu qua|""" +
            """tuan truoc|tuan roi|thu hai|thu ba|thu tu|thu nam|thu sau|thu bay|chu nhat|ngay \d{1,2}|""" +
            """\d{1,2}\s*(?:/|thang)\s*\d{1,2}|bang|qua|tu|vi|the|tai khoan|tien mat|het|mat)\b""",
    )

    /** Ghi chú = các từ gốc (giữ dấu) còn lại sau khi bỏ số tiền, tên ví, từ chỉ ngày và từ nối. */
    private fun noteOf(segment: Segment, removed: List<IntRange>): String? {
        val noise = NOISE.findAll(segment.folded).map { it.range }.toList() + removed
        val kept = segment.tokens.filterIndexed { index, _ ->
            val range = segment.ranges[index]
            noise.none { it.first <= range.last && range.first <= it.last }
        }
        val note = kept.joinToString(" ") { it.original }.trim()
        if (note.length < 2) return null
        return note.replaceFirstChar { it.uppercase() }.take(MAX_NOTE)
    }

    private val INCOME_WORDS = Regex("""\b(nhan|luong|thuong|duoc cho|duoc tang|hoan tien|ban duoc|thu nhap|tien lai|co tuc|li xi)\b""")
    private val GIVEN = Regex("""\bduoc(?: [a-z]+){1,2} (cho|tang|bieu)\b""")
    private const val MAX_DRAFTS = 5
    private const val MAX_NOTE = 500
}
