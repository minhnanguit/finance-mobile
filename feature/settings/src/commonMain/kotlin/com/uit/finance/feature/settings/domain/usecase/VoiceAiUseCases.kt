package com.uit.finance.feature.settings.domain.usecase

import com.uit.finance.core.voice.domain.VoiceQuota
import com.uit.finance.core.voice.domain.VoiceQuotaRepository
import com.uit.finance.core.voice.domain.VoiceSettingsRepository
import kotlinx.coroutines.flow.Flow

class ObserveVoiceAiUseCase(private val settings: VoiceSettingsRepository) {
    operator fun invoke(): Flow<Boolean> = settings.observeAiEnabled()
}

/** Hạn mức AI gần nhất của người đang đăng nhập; `null` khi chưa biết. */
class ObserveVoiceQuotaUseCase(private val quotas: VoiceQuotaRepository) {
    operator fun invoke(): Flow<VoiceQuota?> = quotas.observe()
}

/** Hỏi lại máy chủ; AI tắt thì không gọi mạng. Kết quả đi qua [ObserveVoiceQuotaUseCase]. */
class RefreshVoiceQuotaUseCase(private val quotas: VoiceQuotaRepository) {
    suspend operator fun invoke() {
        quotas.check()
    }
}

/** Bật chỉ được gọi sau khi người dùng xác nhận nội dung đồng ý (VOICE-INPUT-PLAN-v3 P1). */
class SetVoiceAiUseCase(private val settings: VoiceSettingsRepository) {
    operator fun invoke(enabled: Boolean) = settings.answerConsent(enabled)
}
