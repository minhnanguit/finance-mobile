package com.uit.finance.core.network.api.model

import kotlin.time.ExperimentalTime
import kotlin.time.Instant
import kotlinx.datetime.LocalDate

/** Schema `ParseTransactionRequest` (contract 2.5.0). `toString` không in câu nói (B8). */
data class ParseTransactionRequestDto(
    val text: String,
    val today: LocalDate,
    val timeZone: String?,
    val categories: List<AssistantCategoryDto>,
    val accounts: List<AssistantAccountDto>,
    val locale: String,
    /** Ví đang chọn trên form. */
    val defaultAccountId: String?,
) {
    override fun toString(): String = "ParseTransactionRequestDto(today=$today)"
}

/** [income] = danh mục thu, ngược lại là chi. */
data class AssistantCategoryDto(val id: String, val name: String, val income: Boolean)

data class AssistantAccountDto(val id: String, val name: String, val currency: String)

/** Schema `ParseTransactionResponse`. */
data class ParseTransactionResultDto(val transactions: List<ParsedTransactionDto>, val quota: AssistantQuotaDto)

/** Schema `AssistantQuotaStatus`. */
@OptIn(ExperimentalTime::class)
data class AssistantQuotaDto(val limit: Int, val used: Int, val remaining: Int, val resetAt: Instant)

enum class ParsedTransactionTypeDto { INCOME, EXPENSE, TRANSFER }

/** Schema `ParsedTransaction`. Mọi trường trừ [type] có thể null. `toString` không in số tiền, ghi chú. */
data class ParsedTransactionDto(
    val type: ParsedTransactionTypeDto,
    val amountMinor: Long?,
    /** ISO-4217, cùng có hoặc cùng null với [amountMinor]. Không nhất thiết là tiền tệ của ví. */
    val currency: String?,
    val categoryId: String?,
    val accountId: String?,
    val occurredOn: LocalDate?,
    val note: String?,
    val payee: String?,
    /** Chỉ có ở chuyển tiền, cùng [currency]. */
    val feeMinor: Long? = null,
    val counterAccountId: String? = null,
) {
    override fun toString(): String = "ParsedTransactionDto(type=$type)"
}
