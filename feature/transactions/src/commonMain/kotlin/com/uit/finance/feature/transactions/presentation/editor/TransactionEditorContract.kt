package com.uit.finance.feature.transactions.presentation.editor

import com.uit.finance.core.ledger.domain.model.AccountType
import com.uit.finance.core.ledger.domain.model.CategoryKind
import com.uit.finance.core.ledger.domain.model.TransactionType
import com.uit.finance.core.presentation.text.UiText
import com.uit.finance.core.voice.domain.VoiceDraft
import kotlinx.datetime.LocalDate

/** Tham số mở màn (qua Koin `parametersOf`). `transactionId == null` là thêm mới. */
/** [initialNote]: ghi chú điền sẵn khi tạo mới (vd. tin ngân hàng không đọc được, đã che số tài khoản). */
/** [startWithVoice]: mở bảng nghe ngay khi form sẵn sàng (nhấn giữ nút +). */
data class TransactionEditorArgs(val transactionId: String?, val initialNote: String? = null, val startWithVoice: Boolean = false)

data class TransactionEditorState(
    val isLoading: Boolean = true,
    val isNew: Boolean = true,
    val type: TransactionType = TransactionType.EXPENSE,
    /** Chuỗi đã làm sạch bằng `MoneyInput.sanitize` theo [currency]. */
    val amount: String = "",
    /** Phí chuyển (chỉ chuyển tiền mới). */
    val fee: String = "",
    val currency: String = "VND",
    val accountId: String? = null,
    val counterAccountId: String? = null,
    val categoryId: String? = null,
    val occurredOn: LocalDate = LocalDate(2000, 1, 1),
    val dateLabel: String = "",
    val dateRange: ClosedRange<LocalDate> = LocalDate(2000, 1, 1)..LocalDate(2000, 1, 1),
    val payee: String = "",
    val note: String = "",
    /** Ví chọn được làm ví đi (đang dùng, cộng ví hiện tại của giao dịch đang sửa). */
    val accounts: List<AccountOptionUi> = emptyList(),
    /** Ví nhận chọn được: khác ví đi, cùng tiền tệ. */
    val counterAccounts: List<AccountOptionUi> = emptyList(),
    /** Danh mục đang dùng đúng loại thu/chi của [type]. */
    val categories: List<CategoryOptionUi> = emptyList(),
    val picker: EditorPicker? = null,
    val isSaving: Boolean = false,
    val confirmDelete: Boolean = false,
    val amountError: UiText? = null,
    val feeError: UiText? = null,
    val categoryError: UiText? = null,
    val accountError: UiText? = null,
    val counterAccountError: UiText? = null,
    val dateError: UiText? = null,
    val payeeError: UiText? = null,
    val noteError: UiText? = null,
    val error: UiText? = null,
    /** Bảng nhập bằng giọng nói đang mở (VOICE-INPUT-PLAN 1.1); `null` là đóng. */
    val voice: VoiceSheetUi? = null,
    /** Dải thông báo sau khi điền từ giọng nói: câu đã nghe + nhắc kiểm tra. */
    val voiceBanner: UiText? = null,
    /** Ô người dùng đã tự nhập hoặc chọn trong lần mở form này: giọng nói không được ghi đè (N2, F2). */
    val touched: Set<EditorField> = emptySet(),
    /** Các khoản của một câu nói, xác nhận lần lượt (F8). Rỗng khi câu chỉ có một khoản. */
    val voiceQueue: List<VoiceDraft> = emptyList(),
    val voiceIndex: Int = 0,
    /** Đang hỏi "Còn N khoản chưa lưu. Thoát?". */
    val confirmLeaveVoice: Boolean = false,
    /** Ô vừa được điền từ giọng nói, để tô viền; sửa ô nào thì bỏ ô đó. */
    val voiceFilled: Set<EditorField> = emptySet(),
    /** AI và bộ đọc trên máy ra số tiền khác nhau (L8). */
    val amountNeedsCheck: Boolean = false,
) {
    /** Số khoản của câu nói chưa lưu, tính cả khoản đang hiện. */
    val unsavedVoiceDrafts: Int get() = voiceQueue.size - voiceIndex

    /** Mic chỉ có ở màn thêm mới, và không khi còn khoản chờ: câu mới sẽ làm mất chúng. */
    val canUseVoice: Boolean get() = isNew && !isLoading && voiceQueue.isEmpty()
    val isTransfer: Boolean get() = type == TransactionType.TRANSFER
    val hasAccounts: Boolean get() = accounts.isNotEmpty()
    val selectedAccount: AccountOptionUi? get() = accounts.firstOrNull { it.id == accountId }
    val selectedCounterAccount: AccountOptionUi? get() = counterAccounts.firstOrNull { it.id == counterAccountId }

    val canSave: Boolean
        get() = !isLoading && !isSaving && amount.isNotEmpty() && accountId != null &&
            if (isTransfer) counterAccountId != null else categoryId != null
}

data class AccountOptionUi(val id: String, val name: String, val type: AccountType, val currency: String)

data class CategoryOptionUi(val id: String, val name: String, val kind: CategoryKind, val iconKey: String?, val colorHex: String?)

enum class EditorPicker { Account, CounterAccount, Date }

enum class EditorField { Type, Amount, Fee, Category, Account, CounterAccount, Date, Note, Payee }

enum class VoicePhase {
    /** Lần đầu: giải thích việc gửi câu nói cho AI, hỏi đồng ý. */
    Consent,

    /** Đang hỏi hạn mức AI trước khi nghe. */
    CheckingQuota,
    Listening,

    /** Đang hiểu câu (gọi AI hoặc bộ đọc trên máy). */
    Thinking,

    /** Gõ câu thay cho nói (không có micro, từ chối quyền, nghe không rõ). */
    Typing,
    Error,

    /** Hết lượt AI trong ngày: chỉ báo và đóng, không có "Gõ thay", không tự đổi cách (Q2). */
    QuotaBlocked,

    /** Gọi quá nhanh: đếm ngược rồi mới cho thử lại. */
    RateLimited,
}

/**
 * @param transcript chữ nghe được (hoặc đang gõ)
 * @param canOpenSettings lỗi do từ chối quyền micro: hiện nút mở cài đặt máy
 */
data class VoiceSheetUi(
    val phase: VoicePhase,
    val transcript: String = "",
    val message: UiText? = null,
    val canOpenSettings: Boolean = false,
    /** "Còn 13/20 lượt hôm nay"; `null` khi không biết hoặc không dùng AI. */
    val quotaLabel: String? = null,
    val retryInSeconds: Long = 0,
)

sealed interface TransactionEditorIntent {
    data class TypeChanged(val value: TransactionType) : TransactionEditorIntent
    data class AmountChanged(val value: String) : TransactionEditorIntent
    data class FeeChanged(val value: String) : TransactionEditorIntent
    data class CategorySelected(val categoryId: String) : TransactionEditorIntent
    data class PickerOpened(val picker: EditorPicker) : TransactionEditorIntent
    data object PickerDismissed : TransactionEditorIntent
    data class AccountSelected(val accountId: String) : TransactionEditorIntent
    data class CounterAccountSelected(val accountId: String) : TransactionEditorIntent
    data class DateSelected(val date: LocalDate) : TransactionEditorIntent
    data class PayeeChanged(val value: String) : TransactionEditorIntent
    data class NoteChanged(val value: String) : TransactionEditorIntent
    data object SaveClicked : TransactionEditorIntent
    data object DeleteClicked : TransactionEditorIntent
    data object DeleteConfirmed : TransactionEditorIntent
    data object DeleteDismissed : TransactionEditorIntent
    data object ErrorDismissed : TransactionEditorIntent
    data object CreateAccountClicked : TransactionEditorIntent
    data object ManageCategoriesClicked : TransactionEditorIntent
    data object BackClicked : TransactionEditorIntent

    // ---- Nhập bằng giọng nói ----
    data object VoiceClicked : TransactionEditorIntent
    data class VoiceConsentAnswered(val accept: Boolean) : TransactionEditorIntent
    data object VoiceStopClicked : TransactionEditorIntent
    data object VoiceRetryClicked : TransactionEditorIntent
    data object VoiceTypeInsteadClicked : TransactionEditorIntent
    data class VoiceTextChanged(val value: String) : TransactionEditorIntent
    data object VoiceTextSubmitted : TransactionEditorIntent
    data object VoiceOpenSettingsClicked : TransactionEditorIntent
    data object VoiceDismissed : TransactionEditorIntent
    data object VoiceBannerDismissed : TransactionEditorIntent

    /** Bỏ khoản đang hiện, sang khoản kế mà không lưu. */
    data object VoiceDraftSkipped : TransactionEditorIntent
    data object VoiceLeaveConfirmed : TransactionEditorIntent
    data object VoiceLeaveDismissed : TransactionEditorIntent
}

sealed interface TransactionEditorEffect {
    data object Close : TransactionEditorEffect
    data object OpenCreateAccount : TransactionEditorEffect
    data class OpenCategories(val kind: CategoryKind) : TransactionEditorEffect
}
