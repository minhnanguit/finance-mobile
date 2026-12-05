@file:OptIn(ExperimentalTime::class)

package com.uit.finance.feature.transactions.presentation.editor

import androidx.lifecycle.viewModelScope
import com.uit.finance.core.common.money.Money
import com.uit.finance.core.common.result.AppError
import com.uit.finance.core.common.result.FieldError
import com.uit.finance.core.common.result.fold
import com.uit.finance.core.common.time.Clock
import com.uit.finance.core.ledger.domain.model.Account
import com.uit.finance.core.ledger.domain.model.CategoryKind
import com.uit.finance.core.ledger.domain.model.Transaction
import com.uit.finance.core.ledger.domain.model.TransactionType
import com.uit.finance.core.ledger.domain.validation.LedgerLimits
import com.uit.finance.core.presentation.money.MoneyFormatter
import com.uit.finance.core.presentation.money.MoneyInput
import com.uit.finance.core.presentation.mvi.MviViewModel
import com.uit.finance.core.presentation.text.UiText
import com.uit.finance.core.presentation.text.toLongLabel
import com.uit.finance.core.presentation.text.toRelativeLabel
import com.uit.finance.core.ui.ledger.messageFor
import com.uit.finance.core.ui.ledger.shortLabel
import com.uit.finance.core.ui.ledger.toLedgerUiText
import com.uit.finance.feature.transactions.domain.model.TransactionErrorCode
import com.uit.finance.feature.transactions.domain.model.TransactionFormData
import com.uit.finance.feature.transactions.domain.model.TransactionInput
import com.uit.finance.feature.transactions.domain.usecase.DeleteTransactionUseCase
import com.uit.finance.feature.transactions.domain.usecase.ObserveTransactionFormDataUseCase
import com.uit.finance.feature.transactions.domain.usecase.ObserveTransactionUseCase
import com.uit.finance.feature.transactions.domain.usecase.SaveTransactionUseCase
import com.uit.finance.core.speech.SpeechError
import com.uit.finance.core.speech.SpeechEvent
import com.uit.finance.core.voice.domain.VoiceDraft
import com.uit.finance.core.voice.domain.VoiceOutcome
import com.uit.finance.core.voice.domain.VoiceQuota
import com.uit.finance.core.voice.domain.VoiceSource
import com.uit.finance.feature.transactions.domain.usecase.AnswerVoiceConsentUseCase
import com.uit.finance.feature.transactions.domain.usecase.InterpretVoiceUseCase
import com.uit.finance.feature.transactions.domain.usecase.IsSpeechAvailableUseCase
import com.uit.finance.feature.transactions.domain.usecase.IsVoiceConsentNeededUseCase
import com.uit.finance.feature.transactions.domain.usecase.ListenSpeechUseCase
import com.uit.finance.feature.transactions.domain.usecase.OpenMicSettingsUseCase
import com.uit.finance.feature.transactions.domain.usecase.RequestMicPermissionUseCase
import com.uit.finance.feature.transactions.domain.usecase.StopListeningUseCase
import kotlin.time.Duration.Companion.seconds
import kotlin.time.ExperimentalTime
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.datetime.TimeZone
import kotlinx.datetime.number
import kotlinx.datetime.toLocalDateTime
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlinx.datetime.plus

/**
 * Form thêm/sửa giao dịch. Thêm mới mặc định: Chi, ví đầu tiên, hôm nay; con trỏ ở ô số tiền. Nên luồng nhanh nhất
 * là gõ số tiền → chạm danh mục → Lưu (≤ 3 lần chạm, Phase 5).
 */
internal class TransactionEditorViewModel(
    private val args: TransactionEditorArgs,
    observeFormData: ObserveTransactionFormDataUseCase,
    private val observeTransaction: ObserveTransactionUseCase,
    private val saveTransaction: SaveTransactionUseCase,
    private val deleteTransaction: DeleteTransactionUseCase,
    private val clock: Clock,
    private val voiceDeps: VoiceDeps,
    private val money: MoneyFormatter,
) : MviViewModel<TransactionEditorState, TransactionEditorIntent, TransactionEditorEffect>(
    TransactionEditorState(isNew = args.transactionId == null),
) {
    private var formData = TransactionFormData(emptyList(), emptyList())

    /** Ví/danh mục gốc của giao dịch đang sửa: vẫn hiện dù đã lưu trữ (luật archive chỉ chặn khi gắn mới). */
    private var original: Transaction? = null

    private var listening: Job? = null

    /** Đang hiểu câu. Đóng bảng hoặc gửi câu khác thì huỷ, để kết quả về muộn không điền vào form (F13). */
    private var interpreting: Job? = null

    /** Câu đã nghe và nguồn hiểu nó, để viết dải thông báo cho từng khoản. */
    private var heard: Heard? = null
    private var voiceAutoStarted = false

    private class Heard(val sentence: String, val source: VoiceSource)

    init {
        val today = clock.today()
        setState {
            copy(
                occurredOn = today,
                dateLabel = today.label(today),
                note = if (args.transactionId == null) args.initialNote.orEmpty() else note,
                // Ghi chú mở sẵn (tin ngân hàng) tính là đã chạm, giọng nói không được xoá nó.
                touched = if (args.transactionId == null && !args.initialNote.isNullOrBlank()) setOf(EditorField.Note) else touched,
                dateRange = LedgerLimits.EARLIEST_DATE..today.plus(LedgerLimits.MAX_AHEAD),
            )
        }
        viewModelScope.launch {
            args.transactionId?.let { id ->
                val transaction = observeTransaction(id).first()
                if (transaction == null) {
                    sendEffect(TransactionEditorEffect.Close)
                    return@launch
                }
                original = transaction
                setState { fill(transaction) }
            }
            observeFormData()
                .onEach { data ->
                    formData = data
                    setState { withOptions().copy(isLoading = false) }
                    // Mở từ nhấn giữ nút +: nghe ngay khi form đã có ví, chỉ một lần.
                    if (args.startWithVoice && !voiceAutoStarted && currentState.hasAccounts) {
                        voiceAutoStarted = true
                        onVoiceClicked()
                    }
                }
                .launchIn(viewModelScope)
        }
    }

    override fun onIntent(intent: TransactionEditorIntent) = when (intent) {
        is TransactionEditorIntent.TypeChanged -> edit(EditorField.Type) { copy(type = intent.value, categoryError = null).withOptions() }
        is TransactionEditorIntent.AmountChanged -> edit(EditorField.Amount) {
            copy(amount = MoneyInput.sanitize(intent.value, currency), amountError = null, amountNeedsCheck = false)
        }
        is TransactionEditorIntent.FeeChanged -> edit(EditorField.Fee) { copy(fee = MoneyInput.sanitize(intent.value, currency), feeError = null) }
        is TransactionEditorIntent.CategorySelected -> edit(EditorField.Category) { copy(categoryId = intent.categoryId, categoryError = null) }
        is TransactionEditorIntent.PickerOpened -> setState { copy(picker = intent.picker) }
        TransactionEditorIntent.PickerDismissed -> setState { copy(picker = null) }
        is TransactionEditorIntent.AccountSelected -> edit(EditorField.Account) {
            copy(accountId = intent.accountId, picker = null, accountError = null).withOptions()
        }
        is TransactionEditorIntent.CounterAccountSelected -> edit(EditorField.CounterAccount) {
            copy(counterAccountId = intent.accountId, picker = null, counterAccountError = null)
        }
        is TransactionEditorIntent.DateSelected -> edit(EditorField.Date) {
            copy(occurredOn = intent.date, dateLabel = intent.date.label(clock.today()), picker = null, dateError = null)
        }
        is TransactionEditorIntent.PayeeChanged -> edit(EditorField.Payee) { copy(payee = intent.value, payeeError = null) }
        is TransactionEditorIntent.NoteChanged -> edit(EditorField.Note) { copy(note = intent.value, noteError = null) }
        TransactionEditorIntent.SaveClicked -> save()
        TransactionEditorIntent.DeleteClicked -> setState { copy(confirmDelete = true) }
        TransactionEditorIntent.DeleteConfirmed -> delete()
        TransactionEditorIntent.DeleteDismissed -> setState { copy(confirmDelete = false) }
        TransactionEditorIntent.ErrorDismissed -> setState { copy(error = null) }
        TransactionEditorIntent.CreateAccountClicked -> sendEffect(TransactionEditorEffect.OpenCreateAccount)
        TransactionEditorIntent.ManageCategoriesClicked -> sendEffect(
            TransactionEditorEffect.OpenCategories(if (currentState.type == TransactionType.INCOME) CategoryKind.INCOME else CategoryKind.EXPENSE),
        )
        TransactionEditorIntent.BackClicked ->
            if (currentState.voiceQueue.isEmpty()) sendEffect(TransactionEditorEffect.Close) else setState { copy(confirmLeaveVoice = true) }
        TransactionEditorIntent.VoiceLeaveConfirmed -> sendEffect(TransactionEditorEffect.Close)
        TransactionEditorIntent.VoiceLeaveDismissed -> setState { copy(confirmLeaveVoice = false) }
        TransactionEditorIntent.VoiceDraftSkipped -> if (currentState.isSaving) Unit else finishCurrent()
        TransactionEditorIntent.VoiceClicked -> onVoiceClicked()
        is TransactionEditorIntent.VoiceConsentAnswered -> {
            voiceDeps.answerConsent(intent.accept)
            startListening()
        }
        TransactionEditorIntent.VoiceStopClicked -> voiceDeps.stopListening()
        TransactionEditorIntent.VoiceRetryClicked -> startListening()
        TransactionEditorIntent.VoiceTypeInsteadClicked -> {
            listening?.cancel()
            setState { copy(voice = VoiceSheetUi(VoicePhase.Typing, transcript = voice?.transcript.orEmpty(), quotaLabel = voice?.quotaLabel)) }
        }
        is TransactionEditorIntent.VoiceTextChanged -> setState {
            copy(voice = voice?.copy(transcript = intent.value.take(VOICE_MAX_TEXT)))
        }
        TransactionEditorIntent.VoiceTextSubmitted -> currentState.voice?.transcript?.takeIf { it.isNotBlank() }?.let(::interpret) ?: Unit
        TransactionEditorIntent.VoiceOpenSettingsClicked -> voiceDeps.openMicSettings()
        TransactionEditorIntent.VoiceDismissed -> {
            listening?.cancel()
            interpreting?.cancel()
            setState { copy(voice = null) }
        }
        TransactionEditorIntent.VoiceBannerDismissed -> setState { copy(voiceBanner = null) }
    }

    /** Sửa tay một ô: đánh dấu đã chạm và bỏ viền "điền từ giọng nói" của ô đó. */
    private fun edit(field: EditorField, reduce: TransactionEditorState.() -> TransactionEditorState) {
        setState { reduce().copy(voiceFilled = voiceFilled - field, touched = touched + field) }
    }

    // ---- Nhập bằng giọng nói (VOICE-INPUT-PLAN 1.1, 1.2, F1–F4) ----

    private fun onVoiceClicked() {
        if (!currentState.canUseVoice) return
        if (voiceDeps.isConsentNeeded()) {
            setState { copy(voice = VoiceSheetUi(VoicePhase.Consent)) }
        } else {
            startListening()
        }
    }

    private fun startListening() {
        listening?.cancel()
        interpreting?.cancel()
        setState { copy(voice = VoiceSheetUi(VoicePhase.CheckingQuota)) }
        listening = viewModelScope.launch {
            val quota = voiceDeps.checkQuota()
            if (quota?.remaining == 0) {
                setState { copy(voice = quotaBlocked(quota)) }
                return@launch
            }
            val label = quota?.let { "Còn ${it.remaining}/${it.limit} lượt hôm nay" }
            if (!voiceDeps.isSpeechAvailable()) {
                setState { copy(voice = VoiceSheetUi(VoicePhase.Typing, message = NO_SPEECH_SERVICE, quotaLabel = label)) }
                return@launch
            }
            if (!voiceDeps.requestMicPermission()) {
                setState { copy(voice = VoiceSheetUi(VoicePhase.Error, message = NO_MIC_PERMISSION, canOpenSettings = true, quotaLabel = label)) }
                return@launch
            }
            setState { copy(voice = VoiceSheetUi(VoicePhase.Listening, quotaLabel = label)) }
            voiceDeps.listen().collect { event ->
                when (event) {
                    is SpeechEvent.Partial -> setState { copy(voice = voice?.copy(transcript = event.text)) }
                    is SpeechEvent.Final -> interpret(event.text)
                    is SpeechEvent.Error -> setState { copy(voice = VoiceSheetUi(VoicePhase.Error, message = event.kind.message())) }
                }
            }
        }
    }

    private fun interpret(text: String) {
        interpreting?.cancel()
        setState { copy(voice = VoiceSheetUi(VoicePhase.Thinking, transcript = text)) }
        interpreting = viewModelScope.launch {
            val result = when (val outcome = voiceDeps.interpret(text, formData, currentState.accountId)) {
                is VoiceOutcome.Filled -> outcome
                is VoiceOutcome.QuotaExceeded -> {
                    setState { copy(voice = quotaBlocked(outcome.quota)) }
                    return@launch
                }
                is VoiceOutcome.RateLimited -> {
                    countDown(outcome.retryAfterSeconds)
                    return@launch
                }
            }
            val draft = result.first
            if (draft == null) {
                setState { copy(voice = VoiceSheetUi(VoicePhase.Typing, transcript = text, message = NOT_UNDERSTOOD)) }
                return@launch
            }
            heard = Heard(text, result.source)
            if (result.drafts.size == 1 && draft.isUnreadable()) {
                setState { keepAsNote(text) }
                return@launch
            }
            val queue = result.drafts.takeIf { it.size > 1 }.orEmpty()
            setState { copy(voice = null, voiceQueue = queue, voiceIndex = 0).fillFrom(draft) }
        }
    }

    private fun TransactionEditorState.fillFrom(draft: VoiceDraft): TransactionEditorState {
        val next = applyVoice(draft)
        return next.copy(voiceBanner = banner(next, currencyNotice(draft, next)))
    }

    /** Lưu hoặc bỏ qua xong một khoản: còn khoản kế thì điền form mới, hết thì đóng màn (F9). */
    private fun finishCurrent() {
        val draft = currentState.voiceQueue.getOrNull(currentState.voiceIndex + 1)
        if (draft == null) {
            sendEffect(TransactionEditorEffect.Close)
            return
        }
        setState { blankForm().copy(voiceIndex = voiceIndex + 1).fillFrom(draft) }
    }

    /** Form về mặc định như lúc mới mở, giữ hàng đợi. */
    private fun TransactionEditorState.blankForm(): TransactionEditorState {
        val today = clock.today()
        return TransactionEditorState(
            isLoading = false,
            occurredOn = today,
            dateLabel = today.label(today),
            dateRange = dateRange,
            voiceQueue = voiceQueue,
            voiceIndex = voiceIndex,
        ).withOptions()
    }

    private fun VoiceDraft.isUnreadable() =
        amountMinor == null && categoryId == null && accountId == null && counterAccountId == null && occurredOn == null && payee == null

    /** Không đọc ra được gì: form giữ nguyên, câu nói vào ghi chú nếu ô này chưa chạm (1.6). */
    private fun TransactionEditorState.keepAsNote(sentence: String): TransactionEditorState {
        val free = EditorField.Note !in touched
        return copy(
            voice = null,
            note = if (free) sentence.take(LedgerLimits.MAX_NOTE_LENGTH) else note,
            voiceFilled = if (free) setOf(EditorField.Note) else emptySet(),
            voiceBanner = UiText.Dynamic(
                "Chưa hiểu câu \u201C$sentence\u201D." + if (free) " Đã ghi vào ghi chú, bạn nhập nốt phần còn lại." else "",
            ),
        )
    }

    private fun quotaBlocked(quota: VoiceQuota?): VoiceSheetUi {
        val message = if (quota == null) {
            "Bạn đã dùng hết lượt giọng nói hôm nay. Thử lại vào ngày mai."
        } else {
            val reset = quota.resetAt.toLocalDateTime(TimeZone.currentSystemDefault())
            fun two(value: Int) = value.toString().padStart(2, '0')
            "Bạn đã dùng hết ${quota.limit} lượt giọng nói hôm nay. Dùng lại được từ " +
                "${two(reset.hour)}:${two(reset.minute)} ngày ${two(reset.day)}/${two(reset.month.number)}. Nhập tay vẫn bình thường."
        }
        return VoiceSheetUi(VoicePhase.QuotaBlocked, message = UiText.Dynamic(message))
    }

    private suspend fun countDown(seconds: Long) {
        for (left in seconds downTo 0) {
            setState { copy(voice = VoiceSheetUi(VoicePhase.RateLimited, retryInSeconds = left)) }
            if (left > 0) delay(1.seconds)
        }
    }

    /**
     * Điền bản nháp vào form, chỉ những ô người dùng chưa chạm (N2). Thứ tự bắt buộc (F4): loại → ví → [withOptions] →
     * danh mục → số tiền → còn lại, vì [withOptions] lọc danh mục theo loại và tính lại tiền tệ theo ví.
     */
    private fun TransactionEditorState.applyVoice(draft: VoiceDraft): TransactionEditorState {
        val filled = mutableSetOf<EditorField>()
        var next = this
        fun free(field: EditorField) = field !in touched

        // Danh mục đã chọn tay thuộc về loại đang chọn: đổi loại sẽ làm mất lựa chọn đó.
        if (free(EditorField.Type) && free(EditorField.Category)) {
            if (type != draft.type) filled += EditorField.Type
            next = next.copy(type = draft.type)
        }
        val account = formData.accounts.firstOrNull { it.id == draft.accountId && !it.archived }
        // Đã gõ số tiền thì không đổi sang ví khác tiền tệ: con số đó sẽ thành một số tiền khác.
        if (account != null && free(EditorField.Account) && (free(EditorField.Amount) || account.currency == currency)) {
            next = next.copy(accountId = account.id, accountError = null)
            filled += EditorField.Account
        }
        next = next.withOptions()
        if (draft.categoryId != null && free(EditorField.Category) && !next.isTransfer && next.categories.any { it.id == draft.categoryId }) {
            next = next.copy(categoryId = draft.categoryId, categoryError = null)
            filled += EditorField.Category
        }
        if (next.isTransfer) {
            // Ví nhận chỉ áp khi còn trong danh sách sau withOptions(): khác ví đi, cùng tiền tệ (F6).
            if (free(EditorField.CounterAccount) && next.counterAccounts.any { it.id == draft.counterAccountId }) {
                next = next.copy(counterAccountId = draft.counterAccountId, counterAccountError = null)
                filled += EditorField.CounterAccount
            }
            val fee = draft.feeMinor
            if (fee != null && free(EditorField.Fee) && draft.currency == next.currency) {
                next = next.copy(fee = MoneyInput.fromMinor(fee, next.currency), feeError = null)
                filled += EditorField.Fee
            }
        }
        if (free(EditorField.Amount)) {
            val minor = draft.amountMinor
            if (minor != null && draft.currency == next.currency) {
                next = next.copy(amount = MoneyInput.fromMinor(minor, next.currency), amountError = null)
                filled += EditorField.Amount
            } else if (minor != null) {
                // Số của câu nói trước không được ở lại như thể là của câu này.
                next = next.copy(amount = "")
            }
        }
        val date = draft.occurredOn
        if (date != null && date in dateRange && free(EditorField.Date)) {
            next = next.copy(occurredOn = date, dateLabel = date.label(clock.today()), dateError = null)
            filled += EditorField.Date
        }
        val spokenNote = draft.note
        if (!spokenNote.isNullOrBlank() && free(EditorField.Note)) {
            next = next.copy(note = spokenNote.take(LedgerLimits.MAX_NOTE_LENGTH), noteError = null)
            filled += EditorField.Note
        }
        val spokenPayee = draft.payee
        if (!spokenPayee.isNullOrBlank() && free(EditorField.Payee)) {
            next = next.copy(payee = spokenPayee.take(LedgerLimits.MAX_PAYEE_LENGTH), payeeError = null)
            filled += EditorField.Payee
        }
        return next.copy(voiceFilled = filled, amountNeedsCheck = draft.amountNeedsCheck && EditorField.Amount in filled)
    }

    /** Khác tiền tệ với ví thì số tiền để trống và báo, không tự quy đổi hay đổi ví (N7). */
    private fun currencyNotice(draft: VoiceDraft, applied: TransactionEditorState): String? {
        val minor = draft.amountMinor ?: return null
        if (draft.currency == applied.currency || EditorField.Amount in applied.touched) return null
        return "Câu nói là ${MoneyInput.fromMinor(minor, draft.currency)} ${draft.currency} nhưng ví đang chọn dùng " +
            "${applied.currency}: nhập số tiền hoặc đổi ví."
    }

    private fun banner(state: TransactionEditorState, notice: String?): UiText {
        val heard = heard
        val parts = buildList {
            if (state.voiceQueue.isEmpty()) {
                add("Đã điền từ: \u201C${heard?.sentence}\u201D. Kiểm tra lại trước khi lưu.")
            } else {
                val rest = state.voiceQueue.drop(state.voiceIndex + 1)
                val position = "Khoản ${state.voiceIndex + 1}/${state.voiceQueue.size}"
                add(if (rest.isEmpty()) "$position · Khoản cuối." else "$position · Còn: ${rest.joinToString(", ") { summary(it) }}.")
                add("Kiểm tra lại trước khi lưu.")
            }
            notice?.let(::add)
            when (heard?.source) {
                VoiceSource.AI, null -> Unit
                VoiceSource.OFFLINE -> add("Đã điền bằng chế độ ngoại tuyến.")
                VoiceSource.FALLBACK -> add("AI đang bận, đã điền bằng chế độ ngoại tuyến.")
            }
        }
        return UiText.Dynamic(parts.joinToString(" "))
    }

    /** "Gửi xe 5.000 VND": tên lấy từ ghi chú, không có thì danh mục, rồi tới loại giao dịch. */
    private fun summary(draft: VoiceDraft): String {
        val name = draft.note?.takeIf { it.isNotBlank() }
            ?: formData.categories.firstOrNull { it.id == draft.categoryId }?.name
            ?: draft.type.shortLabel()
        val amount = draft.amountMinor?.let { money.format(Money(it, draft.currency)) }
        return if (amount == null) name else "$name ${amount.amount} ${amount.currency}"
    }

    private fun SpeechError.message(): UiText = when (this) {
        SpeechError.NO_MATCH -> UiText.Key("voice.no_match", "Chưa nghe rõ, thử nói lại hoặc gõ thay.")
        SpeechError.NO_PERMISSION -> NO_MIC_PERMISSION
        SpeechError.NOT_AVAILABLE -> NO_SPEECH_SERVICE
        SpeechError.NETWORK -> UiText.Key("voice.network", "Nhận giọng nói cần mạng. Thử lại khi có mạng hoặc gõ thay.")
        SpeechError.OTHER -> UiText.Key("voice.other", "Không nhận được giọng nói. Thử lại hoặc gõ thay.")
    }

    private fun TransactionEditorState.fill(transaction: Transaction) = copy(
        type = transaction.type,
        amount = MoneyInput.fromMinor(transaction.amount.amountMinor, transaction.amount.currency),
        currency = transaction.amount.currency,
        accountId = transaction.accountId,
        counterAccountId = transaction.counterAccountId,
        categoryId = transaction.categoryId,
        occurredOn = transaction.occurredOn,
        dateLabel = transaction.occurredOn.label(clock.today()),
        payee = transaction.payee.orEmpty(),
        note = transaction.note.orEmpty(),
    )

    /**
     * Tính lại lựa chọn theo dữ liệu mới nhất + lựa chọn hiện tại: ví mặc định (ví đầu tiên), tiền tệ theo ví (đổi ví
     * khác tiền tệ thì cắt lại phần lẻ), ví nhận hợp lệ, danh mục đúng loại. Lựa chọn không còn hợp lệ thì bỏ.
     */
    private fun TransactionEditorState.withOptions(): TransactionEditorState {
        val keep = original
        val usable = formData.accounts.filter { !it.archived || it.id == keep?.accountId || it.id == keep?.counterAccountId }
        val account = usable.firstOrNull { it.id == accountId } ?: usable.firstOrNull { !it.archived }
        val newCurrency = account?.currency ?: currency
        val counters = usable.filter { it.id != account?.id && it.currency == newCurrency && (!it.archived || it.id == keep?.counterAccountId) }
        val kind = if (type == TransactionType.INCOME) CategoryKind.INCOME else CategoryKind.EXPENSE
        val categories = formData.categories.filter { it.kind == kind && (!it.archived || it.id == keep?.categoryId) }
        return copy(
            accounts = usable.filter { !it.archived || it.id == keep?.accountId }.map { it.toOption() },
            counterAccounts = counters.map { it.toOption() },
            categories = categories.map { CategoryOptionUi(it.id, it.name, it.kind, it.icon, it.color) },
            accountId = account?.id,
            currency = newCurrency,
            amount = if (newCurrency != currency) MoneyInput.convert(amount, newCurrency) else amount,
            fee = if (newCurrency != currency) MoneyInput.convert(fee, newCurrency) else fee,
            counterAccountId = counterAccountId?.takeIf { id -> counters.any { it.id == id } },
            categoryId = if (type == TransactionType.TRANSFER) null else categoryId?.takeIf { id -> categories.any { it.id == id } },
        )
    }

    private fun save() {
        val state = currentState
        if (!state.canSave) return
        setState { copy(isSaving = true, error = null) }
        val input = TransactionInput(
            id = args.transactionId,
            type = state.type,
            accountId = requireNotNull(state.accountId),
            counterAccountId = state.counterAccountId,
            categoryId = state.categoryId,
            amountMinor = MoneyInput.toMinor(state.amount, state.currency) ?: 0L,
            feeMinor = if (state.isNew && state.isTransfer) MoneyInput.toMinor(state.fee, state.currency) ?: 0L else 0L,
            occurredOn = state.occurredOn,
            payee = state.payee,
            note = state.note,
        )
        viewModelScope.launch {
            saveTransaction(input).fold(
                onSuccess = { finishCurrent() },
                onFailure = { error -> setState { copy(isSaving = false).withError(error) } },
            )
        }
    }

    private fun delete() {
        val id = args.transactionId ?: return
        setState { copy(confirmDelete = false, isSaving = true) }
        viewModelScope.launch {
            deleteTransaction(id).fold(
                onSuccess = { sendEffect(TransactionEditorEffect.Close) },
                onFailure = { error -> setState { copy(isSaving = false, error = error.toLedgerUiText()) } },
            )
        }
    }

    /** Lỗi theo trường hiện dưới đúng ô; còn lại hiện ở banner trên cùng. */
    private fun TransactionEditorState.withError(error: AppError): TransactionEditorState {
        val fields = (error as? AppError.Validation)?.fieldErrors.orEmpty()
        val updated = copy(
            amountError = fields.messageFor("amountMinor"),
            feeError = fields.feeMessage(),
            categoryError = fields.messageFor("categoryId"),
            accountError = fields.messageFor("accountId"),
            counterAccountError = fields.messageFor("counterAccountId"),
            dateError = fields.messageFor("occurredOn"),
            payeeError = fields.messageFor("payee"),
            noteError = fields.messageFor("note"),
        )
        val handled = listOf(
            updated.amountError, updated.feeError, updated.categoryError, updated.accountError,
            updated.counterAccountError, updated.dateError, updated.payeeError, updated.noteError,
        ).any { it != null }
        return updated.copy(error = if (handled) null else error.toLedgerUiText())
    }

    private fun List<FieldError>.feeMessage(): UiText? {
        val fee = firstOrNull { it.field == "feeMinor" } ?: return null
        return if (fee.message == TransactionErrorCode.FEE_CATEGORY_MISSING) {
            UiText.Key(
                "transactions.fee_category_missing",
                "Chưa có danh mục \"Phí giao dịch\". Hãy đồng bộ lần đầu (cần mạng) rồi thử lại, hoặc bỏ trống phí.",
            )
        } else {
            UiText.Key("transactions.fee_invalid", "Phí phải lớn hơn 0 và không quá 1 triệu tỷ.")
        }
    }

    private fun Account.toOption() = AccountOptionUi(id, name, type, currency)

    private companion object {
        const val VOICE_MAX_TEXT = 500
        val NO_MIC_PERMISSION = UiText.Key("voice.no_permission", "Cần quyền micro để nghe. Mở cài đặt để cấp quyền, hoặc gõ thay.")
        val NO_SPEECH_SERVICE = UiText.Key("voice.unavailable", "Máy không có dịch vụ nhận giọng nói tiếng Việt. Bạn có thể gõ câu thay cho nói.")
        val NOT_UNDERSTOOD = UiText.Key("voice.not_understood", "Chưa hiểu câu này. Sửa lại câu rồi bấm Điền.")
    }

    /** "Hôm nay · Thứ Bảy, 10 tháng 10"; ngày khác năm thì thêm năm. */
    private fun LocalDate.label(today: LocalDate): String = when (this) {
        today, today.minus(1, DateTimeUnit.DAY) -> "${toRelativeLabel(today)} · ${toLongLabel()}"
        else -> if (year == today.year) toLongLabel() else "${toLongLabel()}, $year"
    }
}
