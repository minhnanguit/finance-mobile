package com.uit.finance.core.network.api

import com.uit.finance.core.network.api.model.AssistantQuotaDto
import com.uit.finance.core.network.api.model.ParseTransactionRequestDto
import com.uit.finance.core.network.api.model.ParseTransactionResultDto

/**
 * Trợ lý tách câu nói thành giao dịch nháp (contract 2.5.0, ADR-010 backend). Server không lưu gì.
 * `503 assistant.unavailable` khi dịch vụ AI lỗi: gọi phía trên dùng bộ đọc trên máy.
 */
interface AssistantApi {
    suspend fun parseTransaction(request: ParseTransactionRequestDto): ParseTransactionResultDto

    /** Hạn mức AI còn lại trong ngày, không trừ lượt. */
    suspend fun quota(): AssistantQuotaDto
}
