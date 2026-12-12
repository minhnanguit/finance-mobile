package com.uit.finance.core.voice.domain

import com.uit.finance.core.ledger.domain.model.Account
import com.uit.finance.core.ledger.domain.model.Category
import com.uit.finance.core.ledger.domain.model.TransactionType
import kotlin.time.ExperimentalTime
import kotlin.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.datetime.LocalDate

/**
 * Một giao dịch đọc được từ câu nói, để điền sẵn form. Mọi trường trừ [type] có thể null: không
 * chắc thì để trống cho người dùng chọn (VOICE-INPUT-PLAN F2).
 *
 * @param currency tiền tệ của câu nói, không phải của ví: không nêu ngoại tệ là VND (N6). Chỉ điền số tiền khi trùng
 *   tiền tệ của ví (N7)
 * @param amountNeedsCheck AI và bộ đọc trên máy ra hai số tiền khác nhau (L8): UI đánh dấu ô số tiền
 */
data class VoiceDraft(
    val type: TransactionType,
    val amountMinor: Long?,
    val categoryId: String?,
    val accountId: String?,
    val occurredOn: LocalDate?,
    val note: String?,
    val payee: String? = null,
    val amountNeedsCheck: Boolean = false,
    val currency: String = VND,
    /** Phí chuyển, cùng [currency]. Phí và ví nhận chỉ có ở chuyển tiền. */
    val feeMinor: Long? = null,
    val counterAccountId: String? = null,
) {
    /** Không in số tiền, ghi chú (B8). */
    override fun toString(): String = "VoiceDraft(type=$type)"
}

internal const val VND = "VND"

enum class VoiceSource {
    /** Gemini qua backend. */
    AI,

    /** Bộ đọc trên máy vì người dùng chọn vậy, hoặc AI trả lời mà không đọc ra gì. */
    OFFLINE,

    /** Bộ đọc trên máy vì hệ thống trục trặc: mất mạng, quá giờ, AI quá tải. Không phải do người dùng. */
    FALLBACK,
}

/** Kết quả một câu nói (bảng 2.5). UI chỉ đọc kiểu này, không tự diễn giải mã HTTP. */
sealed interface VoiceOutcome {
    data class Filled(val drafts: List<VoiceDraft>, val source: VoiceSource) : VoiceOutcome {
        val first: VoiceDraft? get() = drafts.firstOrNull()
    }

    /** Hết lượt trong ngày. [quota] `null` khi không hỏi được số liệu. Không được tự dùng bộ đọc trên máy (Q2). */
    data class QuotaExceeded(val quota: VoiceQuota?) : VoiceOutcome

    /** Gọi quá nhanh. */
    data class RateLimited(val retryAfterSeconds: Long) : VoiceOutcome
}

/** Hạn mức AI trong ngày, do máy chủ quyết định. */
@OptIn(ExperimentalTime::class)
data class VoiceQuota(val limit: Int, val used: Int, val resetAt: Instant) {
    val remaining: Int get() = (limit - used).coerceAtLeast(0)
}

interface VoiceQuotaRepository {
    /**
     * Hỏi trước khi nghe. `null` = không biết (AI tắt, mất mạng, máy chủ lỗi): cứ cho thử. Đã biết là hết và chưa tới giờ
     * mở lại thì trả ngay, không gọi mạng (M7).
     */
    suspend fun check(): VoiceQuota?

    /** Số liệu gần nhất của người đang đăng nhập, `null` khi chưa biết hoặc đã qua giờ mở lại. */
    fun observe(): Flow<VoiceQuota?>
}

/** Những gì cần để hiểu câu: hôm nay của máy, ví và danh mục còn dùng được. */
data class VoiceContext(
    val today: LocalDate,
    val timeZone: String?,
    val categories: List<Category>,
    val accounts: List<Account>,
    /** Ví đang chọn trên form: ví đi của câu chuyển tiền không nêu ví đi (N4). */
    val defaultAccountId: String? = null,
)

/** Hiểu câu nói thành giao dịch nháp. Không bao giờ ném lỗi: hệ thống trục trặc thì dùng bộ đọc trên máy. */
interface VoiceInterpreter {
    suspend fun interpret(text: String, context: VoiceContext): VoiceOutcome
}

/**
 * Cài đặt dùng AI của **người đang đăng nhập** (VOICE-INPUT-PLAN-v3 M6). Câu trả lời gắn với [VoiceConsent.VERSION]:
 * nội dung đồng ý đổi thì phải hỏi lại, và trong lúc chưa hỏi thì AI tắt (P1, P3).
 */
interface VoiceSettingsRepository {
    /** Đã trả lời màn đồng ý bản hiện hành (đồng ý hoặc chọn "Chỉ dùng trên máy"). */
    fun consentAnswered(): Boolean

    /** Đã đồng ý bản hiện hành và chưa tắt. */
    fun aiEnabled(): Boolean
    fun observeAiEnabled(): Flow<Boolean>

    /** Lưu câu trả lời; tắt AI trong cài đặt cũng là `accept = false`. */
    fun answerConsent(accept: Boolean)
}

/** Nội dung xin đồng ý, dùng chung cho màn nhập giọng nói và cài đặt. Đổi nội dung thì tăng [VERSION] (P2, P3). */
object VoiceConsent {
    const val VERSION = 1
    const val TEXT =
        "Để hiểu câu nói tốt hơn, app gửi câu nói (dạng chữ), tên danh mục và tên ví của bạn tới máy chủ của nhóm, " +
            "rồi tới Google Gemini.\n\n" +
            "Ứng dụng dùng gói Gemini miễn phí: Google có thể dùng nội dung này để cải thiện sản phẩm của họ, và người " +
            "của Google có thể đọc. Đừng nói thông tin nhạy cảm như số thẻ, mật khẩu, tên đầy đủ của người khác.\n\n" +
            "App không gửi số dư, lịch sử giao dịch hay file ghi âm. Việc chuyển giọng nói thành chữ do Google " +
            "(Android) hoặc Apple (iOS) thực hiện."
}
