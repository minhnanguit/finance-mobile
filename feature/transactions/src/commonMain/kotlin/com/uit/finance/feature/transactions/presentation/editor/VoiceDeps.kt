package com.uit.finance.feature.transactions.presentation.editor

import com.uit.finance.feature.transactions.domain.usecase.AnswerVoiceConsentUseCase
import com.uit.finance.feature.transactions.domain.usecase.CheckVoiceQuotaUseCase
import com.uit.finance.feature.transactions.domain.usecase.InterpretVoiceUseCase
import com.uit.finance.feature.transactions.domain.usecase.IsSpeechAvailableUseCase
import com.uit.finance.feature.transactions.domain.usecase.IsVoiceConsentNeededUseCase
import com.uit.finance.feature.transactions.domain.usecase.ListenSpeechUseCase
import com.uit.finance.feature.transactions.domain.usecase.OpenMicSettingsUseCase
import com.uit.finance.feature.transactions.domain.usecase.RequestMicPermissionUseCase
import com.uit.finance.feature.transactions.domain.usecase.StopListeningUseCase

/** Gom các use case nhập bằng giọng nói cho editor, để constructor ViewModel không phình ra (VOICE-INPUT-PLAN 1.1). */
internal class VoiceDeps(
    val interpret: InterpretVoiceUseCase,
    val isConsentNeeded: IsVoiceConsentNeededUseCase,
    val answerConsent: AnswerVoiceConsentUseCase,
    val listen: ListenSpeechUseCase,
    val stopListening: StopListeningUseCase,
    val isSpeechAvailable: IsSpeechAvailableUseCase,
    val requestMicPermission: RequestMicPermissionUseCase,
    val openMicSettings: OpenMicSettingsUseCase,
    val checkQuota: CheckVoiceQuotaUseCase,
)
