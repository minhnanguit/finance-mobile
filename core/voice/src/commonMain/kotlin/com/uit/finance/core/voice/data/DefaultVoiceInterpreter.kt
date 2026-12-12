package com.uit.finance.core.voice.data

import co.touchlab.kermit.Logger
import com.uit.finance.core.common.result.AppError
import com.uit.finance.core.common.result.AppResult
import com.uit.finance.core.common.result.onSuccess
import com.uit.finance.core.ledger.domain.model.CategoryKind
import com.uit.finance.core.ledger.domain.model.TransactionType
import com.uit.finance.core.network.api.ApiErrorCodes
import com.uit.finance.core.network.api.AssistantApi
import com.uit.finance.core.network.api.apiCall
import com.uit.finance.core.network.api.model.AssistantAccountDto
import com.uit.finance.core.network.api.model.AssistantCategoryDto
import com.uit.finance.core.network.api.model.ParseTransactionRequestDto
import com.uit.finance.core.network.api.model.ParseTransactionResultDto
import com.uit.finance.core.network.api.model.ParsedTransactionDto
import com.uit.finance.core.network.api.model.ParsedTransactionTypeDto
import com.uit.finance.core.voice.domain.LocalVoiceParser
import com.uit.finance.core.voice.domain.VND
import com.uit.finance.core.voice.domain.VoiceAmountParser
import com.uit.finance.core.voice.domain.VoiceContext
import com.uit.finance.core.voice.domain.VoiceDraft
import com.uit.finance.core.voice.domain.VoiceInterpreter
import com.uit.finance.core.voice.domain.VoiceOutcome
import com.uit.finance.core.voice.domain.VoiceSettingsRepository
import com.uit.finance.core.voice.domain.VoiceSource
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Hiểu câu nói (VOICE-INPUT-PLAN 2.2–2.3): người dùng đã đồng ý + bật AI thì hỏi trợ lý ở backend
 * (Gemini); không thì, hoặc khi hệ thống lỗi, dùng bộ đọc trên máy. Người dùng hết lượt thì báo, không tự đổi cách. Không bao
 * giờ ném lỗi. Log chỉ có nguồn và số giao dịch, không có câu nói (G9).
 */
internal class DefaultVoiceInterpreter(
    private val api: AssistantApi,
    private val settings: VoiceSettingsRepository,
    private val quotas: VoiceQuotaRepositoryImpl,
    private val scope: CoroutineScope,
    private val logger: Logger,
) : VoiceInterpreter {

    override suspend fun interpret(text: String, context: VoiceContext): VoiceOutcome {
        val spoken = text.trim().take(MAX_TEXT)
        val local = LocalVoiceParser.parse(spoken, context)
        if (spoken.isEmpty() || !settings.aiEnabled()) return VoiceOutcome.Filled(local, VoiceSource.OFFLINE)
        quotas.exhausted()?.let { return VoiceOutcome.QuotaExceeded(it) }

        return when (val remote = askAssistant(request(spoken, context))) {
            null -> fallback(local, "Timeout")
            is AppResult.Success -> {
                val drafts = remote.value.transactions.map { it.toDraft() }
                if (drafts.isEmpty()) {
                    logger.i { "voice source=OFFLINE reason=empty" }
                    VoiceOutcome.Filled(local, VoiceSource.OFFLINE)
                } else {
                    logger.i { "voice source=AI drafts=${drafts.size}" }
                    VoiceOutcome.Filled(crossCheck(drafts, local), VoiceSource.AI)
                }
            }
            is AppResult.Failure -> onFailure(remote.error, local)
        }
    }

    /** Bảng 2.5: người dùng hết lượt hoặc gọi quá nhanh thì báo; mọi lỗi khác là của hệ thống, dùng bộ đọc trên máy. */
    private suspend fun onFailure(error: AppError, local: List<VoiceDraft>): VoiceOutcome {
        if (error !is AppError.Api || error.status != TOO_MANY_REQUESTS) return fallback(local, error::class.simpleName)
        if (error.code == ApiErrorCodes.ASSISTANT_QUOTA_EXCEEDED) {
            logger.i { "voice quota exceeded" }
            // Vừa qua giờ mở lại thì số liệu mới không còn là "hết": không hiện giờ sai.
            return VoiceOutcome.QuotaExceeded(quotas.fetch()?.takeIf { it.remaining == 0 })
        }
        logger.i { "voice rate limited" }
        return VoiceOutcome.RateLimited(error.retryAfterSeconds ?: DEFAULT_RETRY_SECONDS)
    }

    private fun fallback(local: List<VoiceDraft>, reason: String?): VoiceOutcome {
        logger.i { "voice source=FALLBACK reason=$reason" }
        return VoiceOutcome.Filled(local, VoiceSource.FALLBACK)
    }

    /**
     * Chờ tối đa [WAIT] (M4), rồi **thôi chờ chứ không huỷ** request: huỷ đúng lúc client đang đổi refresh token thì
     * token mới bị mất và người dùng bị đăng xuất. Request bỏ lại tự kết thúc theo timeout chung của client, và hạn mức
     * nó mang về vẫn được lưu.
     */
    private suspend fun askAssistant(request: ParseTransactionRequestDto): AppResult<ParseTransactionResultDto>? {
        val userId = quotas.currentUser()
        val call = scope.async {
            apiCall { api.parseTransaction(request) }.onSuccess { quotas.save(userId, it.quota) }
        }
        return withTimeoutOrNull(WAIT) { call.await() }
    }

    /** L8: AI và bộ đọc trên máy cùng đọc được số tiền mà khác nhau thì đánh dấu để người dùng xem lại. */
    private fun crossCheck(ai: List<VoiceDraft>, local: List<VoiceDraft>): List<VoiceDraft> =
        ai.mapIndexed { index, draft ->
            val spoken = local.getOrNull(index)
            val localAmount = spoken?.amountMinor
            val differs = draft.amountMinor != null && localAmount != null &&
                (localAmount != draft.amountMinor || spoken.currency != draft.currency)
            // AI không đọc được số mà máy đọc được: dùng số của máy, vẫn đánh dấu.
            if (draft.amountMinor == null && localAmount != null) {
                draft.copy(amountMinor = localAmount, currency = spoken.currency, amountNeedsCheck = true)
            } else {
                draft.copy(amountNeedsCheck = differs)
            }
        }

    private fun request(text: String, context: VoiceContext) = ParseTransactionRequestDto(
        text = text,
        today = context.today,
        timeZone = context.timeZone,
        categories = context.categories.filter { !it.archived }.take(MAX_CATEGORIES).map {
            AssistantCategoryDto(id = it.id, name = it.name.take(MAX_NAME), income = it.kind == CategoryKind.INCOME)
        },
        accounts = context.accounts.filter { !it.archived }.take(MAX_ACCOUNTS).map {
            AssistantAccountDto(id = it.id, name = it.name.take(MAX_NAME), currency = it.currency)
        },
        locale = LOCALE,
        defaultAccountId = context.defaultAccountId,
    )

    private fun ParsedTransactionDto.toDraft() = VoiceDraft(
        type = when (type) {
            ParsedTransactionTypeDto.INCOME -> TransactionType.INCOME
            ParsedTransactionTypeDto.EXPENSE -> TransactionType.EXPENSE
            ParsedTransactionTypeDto.TRANSFER -> TransactionType.TRANSFER
        },
        // Số tiền không kèm tiền tệ thì không biết là bao nhiêu; ngoài khoảng của sổ thì không tin (M5).
        amountMinor = amountMinor.takeIf { currency != null && it != null && it in VALID_AMOUNT },
        feeMinor = feeMinor.takeIf { currency != null && it != null && it in VALID_AMOUNT },
        counterAccountId = counterAccountId,
        currency = currency ?: VND,
        categoryId = categoryId,
        accountId = accountId,
        occurredOn = occurredOn,
        note = note,
        payee = payee,
    )

    private companion object {
        // Khớp giới hạn contract 2.5.0.
        const val MAX_TEXT = 500
        const val MAX_CATEGORIES = 300
        const val MAX_ACCOUNTS = 50
        const val MAX_NAME = 100
        const val LOCALE = "vi-VN"
        const val TOO_MANY_REQUESTS = 429
        const val DEFAULT_RETRY_SECONDS = 60L
        val VALID_AMOUNT = 1L..VoiceAmountParser.MAX_AMOUNT

        /** Dài hơn hạn 5 giây của backend, để nhận được 503 thay vì tự bỏ cuộc. */
        val WAIT = 6.seconds
    }
}
