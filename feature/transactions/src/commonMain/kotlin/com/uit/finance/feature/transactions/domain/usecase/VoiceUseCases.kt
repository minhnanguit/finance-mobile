package com.uit.finance.feature.transactions.domain.usecase

import com.uit.finance.core.common.time.Clock
import com.uit.finance.core.speech.SpeechEvent
import com.uit.finance.core.speech.SpeechInput
import com.uit.finance.core.speech.SpeechPermission
import com.uit.finance.core.voice.domain.VoiceContext
import com.uit.finance.core.voice.domain.VoiceInterpreter
import com.uit.finance.core.voice.domain.VoiceOutcome
import com.uit.finance.core.voice.domain.VoiceQuota
import com.uit.finance.core.voice.domain.VoiceQuotaRepository
import com.uit.finance.core.voice.domain.VoiceSettingsRepository
import com.uit.finance.feature.transactions.domain.model.TransactionFormData
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone

/** Hiểu câu nói thành giao dịch nháp (VOICE-INPUT-PLAN 2.2–2.3). Không bao giờ lỗi: AI lỗi thì đọc trên máy. */
class InterpretVoiceUseCase(
    private val interpreter: VoiceInterpreter,
    private val clock: Clock,
) {
    suspend operator fun invoke(text: String, formData: TransactionFormData, selectedAccountId: String?): VoiceOutcome {
        val zone = TimeZone.currentSystemDefault()
        return interpreter.interpret(
            text,
            VoiceContext(
                today = clock.today(zone),
                timeZone = zone.id,
                categories = formData.categories.filter { !it.archived },
                accounts = formData.accounts.filter { !it.archived },
                defaultAccountId = selectedAccountId,
            ),
        )
    }
}

/** Lần đầu dùng phải hỏi người dùng có đồng ý gửi câu nói cho AI không (VOICE-INPUT-PLAN 1.3). */
class IsVoiceConsentNeededUseCase(private val settings: VoiceSettingsRepository) {
    operator fun invoke(): Boolean = !settings.consentAnswered()
}

/** Ghi câu trả lời ở màn đồng ý: đồng ý thì bật AI, không thì chỉ dùng bộ đọc trên máy. */
class AnswerVoiceConsentUseCase(private val settings: VoiceSettingsRepository) {
    operator fun invoke(accept: Boolean) = settings.answerConsent(accept)
}

/** Hỏi hạn mức AI trước khi nghe; `null` = không biết hoặc không dùng AI, cứ cho thử. */
class CheckVoiceQuotaUseCase(private val quotas: VoiceQuotaRepository) {
    suspend operator fun invoke(): VoiceQuota? = quotas.check()
}

/** Nghe một câu bằng công cụ của hệ điều hành, tối đa [MAX] (S6): hết giờ thì dừng thu, vẫn lấy phần đã nghe được. */
class ListenSpeechUseCase(private val speech: SpeechInput) {
    operator fun invoke(): Flow<SpeechEvent> = channelFlow {
        val limit = launch {
            delay(MAX)
            speech.stop()
        }
        speech.listen().collect { send(it) }
        limit.cancel()
    }

    private companion object {
        val MAX = 15.seconds
    }
}

class StopListeningUseCase(private val speech: SpeechInput) {
    operator fun invoke() = speech.stop()
}

/** Máy có dịch vụ nhận giọng nói không; không có thì chỉ còn "Gõ thay". */
class IsSpeechAvailableUseCase(private val speech: SpeechInput) {
    operator fun invoke(): Boolean = speech.isAvailable()
}

class RequestMicPermissionUseCase(private val permission: SpeechPermission) {
    suspend operator fun invoke(): Boolean = permission.isGranted() || permission.request()
}

class OpenMicSettingsUseCase(private val permission: SpeechPermission) {
    operator fun invoke() = permission.openSystemSettings()
}
