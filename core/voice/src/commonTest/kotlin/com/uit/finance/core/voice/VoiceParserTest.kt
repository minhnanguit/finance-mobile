package com.uit.finance.core.voice

import com.uit.finance.core.common.money.Money
import com.uit.finance.core.common.text.foldForSearch
import com.uit.finance.core.ledger.domain.model.Account
import com.uit.finance.core.ledger.domain.model.AccountType
import com.uit.finance.core.ledger.domain.model.Category
import com.uit.finance.core.ledger.domain.model.CategoryKind
import com.uit.finance.core.ledger.domain.model.TransactionType
import com.uit.finance.core.voice.domain.LocalVoiceParser
import com.uit.finance.core.voice.domain.VoiceAmountParser
import com.uit.finance.core.voice.domain.VoiceContext
import com.uit.finance.core.voice.domain.VoiceDraft
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.datetime.LocalDate

/* Tên test không dùng dấu phẩy / hai chấm / ngoặc / dấu chấm: Kotlin/Native không cho phép trong identifier. */
class VoiceParserTest {

    private val today = LocalDate(2026, 11, 29) // Chủ nhật

    private fun category(id: String, kind: CategoryKind, name: String, key: String?) =
        Category(id, kind, name, null, null, null, key, false)

    private val context = VoiceContext(
        today = today,
        timeZone = "Asia/Ho_Chi_Minh",
        categories = listOf(
            category("food", CategoryKind.EXPENSE, "Ăn uống", "food"),
            category("move", CategoryKind.EXPENSE, "Di chuyển", "transport"),
            category("shop", CategoryKind.EXPENSE, "Mua sắm", "shopping"),
            category("bill", CategoryKind.EXPENSE, "Hoá đơn", "bills"),
            category("home", CategoryKind.EXPENSE, "Nhà cửa", "housing"),
            category("salary", CategoryKind.INCOME, "Lương", "salary"),
            category("gift", CategoryKind.INCOME, "Được tặng", "gift"),
        ),
        accounts = listOf(
            Account("cash", "Tiền mặt", AccountType.CASH, Money(0, "VND"), 0, false),
            Account("momo", "Momo", AccountType.EWALLET, Money(0, "VND"), 1, false),
            Account("vcb", "VCB", AccountType.BANK, Money(0, "VND"), 2, false),
        ),
    )

    private fun amount(text: String): Long? = VoiceAmountParser.parse(text.foldForSearch())

    private fun one(text: String): VoiceDraft = LocalVoiceParser.parse(text, context).single()

    // ---- Số tiền ----

    @Test
    fun `so tien viet bang chu so`() {
        assertEquals(45_000, amount("cà phê 45k"))
        assertEquals(45_000, amount("45.000 đồng"))
        assertEquals(45_000, amount("45 nghìn"))
        assertEquals(1_200_000, amount("1tr2"))
        assertEquals(1_500_000, amount("1,5 triệu"))
        assertEquals(30_000, amount("cà phê 30"))
        assertEquals(5_000_000, amount("5 củ tiền nhà"))
    }

    @Test
    fun `so tien viet bang chu`() {
        assertEquals(45_000, amount("bốn lăm nghìn"))
        assertEquals(45_000, amount("bốn mươi lăm nghìn"))
        assertEquals(120_000, amount("một trăm hai mươi nghìn"))
        assertEquals(250_000, amount("hai trăm rưỡi"))
        assertEquals(250_000, amount("hai trăm năm mươi nghìn"))
        assertEquals(1_200_000, amount("một triệu hai"))
        assertEquals(1_500_000, amount("một triệu rưỡi"))
        assertEquals(15_000_000, amount("mười lăm triệu"))
        assertEquals(500_000, amount("năm trăm"))
        assertEquals(5_000_000, amount("năm củ"))
        assertEquals(1_000_000_000, amount("một tỷ"))
        assertEquals(2_300_000, amount("hai triệu ba trăm nghìn"))
        assertEquals(3_500, amount("ba nghìn rưỡi"))
    }

    @Test
    fun `ngay gio va so luong khong bi hieu la tien`() {
        assertEquals(45_000, amount("ngày 25 ăn phở 45k"))
        assertEquals(45_000, amount("25/11 ăn phở 45k"))
        assertEquals(30_000, amount("lúc 9 giờ cà phê 30k"))
        assertNull(amount("thứ tư đi chợ"))
        assertEquals(40_000, amount("mua 2 bánh mì 40 nghìn"))
        assertEquals(40_000, amount("mua 2 bánh mì bốn mươi nghìn"))
        assertNull(amount("ăn trưa"))
    }

    @Test
    fun `doc lai dung so voi dang co phan cach`() {
        val random = Random(7)
        repeat(300) {
            val value = random.nextLong(1_000, 1_000_000_000_000)
            val grouped = value.toString().reversed().chunked(3).joinToString(".").reversed()
            assertEquals(value, amount("$grouped đồng"), grouped)
        }
    }

    // ---- Từ bỏ dấu trùng chữ số ----

    @Test
    fun `tu ba bay bo dau trung chu so khong bi doc thanh tien`() {
        assertEquals(2_000_000, one("nhận hai triệu từ mẹ").amountMinor)
        assertEquals(2_000_000, one("biếu hai triệu bà nội").amountMinor)
        assertEquals(2_000_000, one("mua vé máy bay hai triệu").amountMinor)
        assertEquals(2_400_000, one("mua tủ hai triệu tư").amountMinor)
    }

    @Test
    fun `doc lai dung so viet bang chu`() {
        val random = Random(11)
        repeat(500) {
            val thousands = random.nextLong(1, 999_999)
            val words = toWords(thousands * 1_000)
            assertEquals(thousands * 1_000, one("ăn $words").amountMinor, words)
        }
    }

    private val digits = listOf("không", "một", "hai", "ba", "bốn", "năm", "sáu", "bảy", "tám", "chín")

    private fun group(n: Int, full: Boolean): String {
        val parts = mutableListOf<String>()
        val (h, t, u) = Triple(n / 100, n / 10 % 10, n % 10)
        if (h > 0 || full) parts += "${digits[h]} trăm"
        when {
            t == 0 && u > 0 && (h > 0 || full) -> parts += "linh"
            t == 1 -> parts += "mười"
            t > 1 -> parts += "${digits[t]} mươi"
        }
        if (u > 0) {
            parts += when {
                u == 1 && t > 1 -> "mốt"
                u == 5 && t > 0 -> "lăm"
                else -> digits[u]
            }
        }
        return parts.joinToString(" ")
    }

    private fun toWords(value: Long): String {
        val millions = (value / 1_000_000).toInt()
        val thousands = (value / 1_000 % 1_000).toInt()
        return listOfNotNull(
            if (millions > 0) "${group(millions, false)} triệu" else null,
            if (thousands > 0) "${group(thousands, millions > 0)} nghìn" else null,
        ).joinToString(" ")
    }

    // ---- Chuyển tiền (VOICE-INPUT-PLAN-v3 N4, N5, L7) ----

    private fun transfer(text: String, default: String? = "cash") =
        LocalVoiceParser.parse(text, context.copy(defaultAccountId = default)).single()

    @Test
    fun `chuyen tien giua hai vi`() {
        val draft = transfer("chuyển hai triệu từ VCB sang momo")
        assertEquals(TransactionType.TRANSFER, draft.type)
        assertEquals(2_000_000, draft.amountMinor)
        assertEquals("vcb", draft.accountId)
        assertEquals("momo", draft.counterAccountId)
        assertNull(draft.categoryId)
        assertEquals(2_000_000, transfer("chuyen hai trieu tu VCB sang momo").amountMinor)

        val cash = transfer("rút năm trăm nghìn từ VCB về tiền mặt")
        assertEquals("vcb" to "cash", cash.accountId to cash.counterAccountId)
        val topUp = transfer("nạp momo 200 nghìn từ VCB")
        assertEquals("vcb" to "momo", topUp.accountId to topUp.counterAccountId)
    }

    @Test
    fun `chuyen tien khong neu vi di thi lay vi dang chon va co phi`() {
        val draft = transfer("chuyển sang momo một triệu phí một nghìn")
        assertEquals(TransactionType.TRANSFER, draft.type)
        assertEquals("cash" to "momo", draft.accountId to draft.counterAccountId)
        assertEquals(1_000_000, draft.amountMinor)
        assertEquals(1_000, draft.feeMinor)
        assertEquals(1_000, transfer("chuyển sang momo một triệu, phí một nghìn").feeMinor)
        assertNull(transfer("chuyển sang momo một triệu", default = "momo").counterAccountId)
    }

    @Test
    fun `chuyen khoan tra tien van la chi`() {
        val rent = one("chuyển khoản tiền nhà năm triệu")
        assertEquals(TransactionType.EXPENSE, rent.type)
        assertEquals("home", rent.categoryId)
        assertEquals(TransactionType.EXPENSE, one("chuyển khoản tiền nhà qua momo năm triệu").type)
        assertEquals(TransactionType.EXPENSE, one("ăn phở qua momo 45 nghìn").type)
        assertEquals(TransactionType.EXPENSE, one("nạp tiền điện thoại 50 nghìn").type)
    }

    // ---- Nhiều khoản (L8, N11) ----

    private fun many(text: String) = LocalVoiceParser.parse(text, context)

    @Test
    fun `chi tach khi moi khoan co so tien rieng`() {
        assertEquals(listOf<Long?>(70_000), many("ăn phở và cà phê 70 nghìn").map { it.amountMinor })
        assertEquals(listOf<Long?>(500_000), many("mua 2 áo và 3 quần 500 nghìn").map { it.amountMinor })
        assertEquals(listOf<Long?>(320_000), many("ăn lẩu với bạn 320 nghìn").map { it.amountMinor })
        assertEquals(listOf<Long?>(30_000), many("cà phê 30 nghìn với bạn").map { it.amountMinor })
        assertEquals(listOf<Long?>(30_000), many("vá xe 30 nghìn").map { it.amountMinor })
        assertEquals(listOf<Long?>(25_000, 80_000), many("ăn sáng 25 nghìn rồi đổ xăng 80 nghìn").map { it.amountMinor })
        assertEquals(5, many("a 1k, b 2k, c 3k, d 4k, e 5k, g 6k").size)
    }

    @Test
    fun `ngay va vi noi chung ap cho moi khoan`() {
        val drafts = many("hôm qua, cà phê 30, gửi xe 5 bằng momo")
        assertEquals(listOf<Long?>(30_000, 5_000), drafts.map { it.amountMinor })
        assertTrue(drafts.all { it.occurredOn == LocalDate(2026, 11, 28) && it.accountId == "momo" })
    }

    @Test
    fun `chuyen tien va chi trong cung mot cau`() {
        val drafts = many("chuyển 500k từ momo sang VCB, cà phê 30k")
        assertEquals(listOf(TransactionType.TRANSFER, TransactionType.EXPENSE), drafts.map { it.type })
        assertEquals("vcb", drafts[0].counterAccountId)
        assertEquals(30_000, drafts[1].amountMinor)
    }

    // ---- Ngoại tệ (VOICE-INPUT-PLAN-v3 L3) ----

    private fun money(text: String) = one(text).let { it.amountMinor to it.currency }

    @Test
    fun `khong neu ngoai te thi luon la tien Viet`() {
        assertEquals(45_000L to "VND", money("ăn phở bốn lăm nghìn"))
        assertEquals(45_000L to "VND", money("mua 2 đồ ăn 45 nghìn"))
        assertEquals(45_000L to "VND", money("ăn phở thủ đô 45k"))
    }

    @Test
    fun `neu ngoai te thi lay dung so da noi`() {
        assertEquals(1_200L to "USD", money("ăn trưa 12 đô"))
        assertEquals(1_250L to "USD", money("ăn trưa 12.5 usd"))
        assertEquals(1_250L to "USD", money("ăn tối mười hai đô rưỡi"))
        assertEquals(500L to "USD", money("cà phê \$5"))
        assertEquals(2_000L to "EUR", money("mua sách 20 euro"))
        assertEquals(500L to "JPY", money("mua kẹo năm trăm yên"))
        assertEquals("Ăn tối", one("ăn tối mười hai đô la rưỡi").note)
    }

    @Test
    fun `ngoai te khong doc chac duoc so thi de trong`() {
        assertEquals(null to "USD", money("ăn tối mười hai đô năm mươi"))
        assertEquals(null to "USD", money("mua máy 2 nghìn đô"))
        assertEquals(null to "JPY", money("mua kẹo 500 yên rưỡi"))
    }

    // ---- Câu mẫu VOICE-INPUT-PLAN mục 5 ----

    @Test
    fun `cau 1 an pho bon lam nghin`() {
        val draft = one("ăn phở bốn lăm nghìn")
        assertEquals(TransactionType.EXPENSE, draft.type)
        assertEquals(45_000, draft.amountMinor)
        assertEquals("food", draft.categoryId)
        assertNull(draft.occurredOn)
        assertEquals("Ăn phở", draft.note)
    }

    @Test
    fun `cau 2 ca phe hom qua`() {
        val draft = one("cà phê 30k hôm qua")
        assertEquals(30_000, draft.amountMinor)
        assertEquals("food", draft.categoryId)
        assertEquals(LocalDate(2026, 11, 28), draft.occurredOn)
        assertEquals("Cà phê", draft.note)
    }

    @Test
    fun `cau 3 va 4 di chuyen va vi momo`() {
        assertEquals("move", one("đổ xăng một trăm hai mươi nghìn").categoryId)
        val grab = one("grab đi làm năm mươi lăm nghìn ví momo")
        assertEquals(55_000, grab.amountMinor)
        assertEquals("move", grab.categoryId)
        assertEquals("momo", grab.accountId)
    }

    @Test
    fun `cau 5 va 9 la khoan thu`() {
        val salary = one("nhận lương mười lăm triệu")
        assertEquals(TransactionType.INCOME, salary.type)
        assertEquals(15_000_000, salary.amountMinor)
        assertEquals("salary", salary.categoryId)
        val gift = one("được mẹ cho năm trăm")
        assertEquals(TransactionType.INCOME, gift.type)
        assertEquals(500_000, gift.amountMinor)
        assertEquals("gift", gift.categoryId)
    }

    @Test
    fun `cau 6 7 va 12 hoa don mua sam tien nha`() {
        assertEquals(1_200_000, one("tiền điện tháng này một triệu hai").amountMinor)
        assertEquals("bill", one("tiền điện tháng này một triệu hai").categoryId)
        assertEquals("shop", one("mua áo hai trăm rưỡi").categoryId)
        assertEquals(250_000, one("mua áo hai trăm rưỡi").amountMinor)
        val rent = one("năm củ tiền nhà")
        assertEquals(5_000_000, rent.amountMinor)
        assertEquals("home", rent.categoryId)
    }

    @Test
    fun `cau 8 thu bay tuan truoc`() {
        val draft = one("thứ bảy tuần trước đi siêu thị bảy trăm nghìn")
        assertEquals(700_000, draft.amountMinor)
        assertEquals(LocalDate(2026, 11, 21), draft.occurredOn)
        assertEquals("shop", draft.categoryId)
    }

    @Test
    fun `cau 10 hai khoan trong mot cau`() {
        val drafts = LocalVoiceParser.parse("cà phê 30 nghìn, gửi xe 5 nghìn", context)
        assertEquals(2, drafts.size)
        assertEquals(30_000, drafts[0].amountMinor)
        assertEquals(5_000, drafts[1].amountMinor)
        assertEquals("move", drafts[1].categoryId)
    }

    @Test
    fun `cau 11 khong co so tien`() {
        val draft = one("ăn trưa")
        assertNull(draft.amountMinor)
        assertEquals("food", draft.categoryId)
    }

    @Test
    fun `cau 13 mot ty`() {
        assertEquals(1_000_000_000, one("một tỷ").amountMinor)
    }

    @Test
    fun `cau rong khong ra gi`() {
        assertTrue(LocalVoiceParser.parse("   ", context).isEmpty())
    }

    @Test
    fun `vi viet tat va ten danh muc nguoi dung dat`() {
        val draft = one("thanh toán 200k bằng VCB")
        assertEquals("vcb", draft.accountId)
        assertEquals(200_000, draft.amountMinor)
    }
}
