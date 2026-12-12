package com.uit.finance.feature.transactions.presentation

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
import com.uit.finance.core.voice.domain.VoiceSource
import com.uit.finance.feature.transactions.domain.usecase.AnswerVoiceConsentUseCase
import com.uit.finance.feature.transactions.domain.usecase.CheckVoiceQuotaUseCase
import com.uit.finance.feature.transactions.domain.usecase.InterpretVoiceUseCase
import com.uit.finance.feature.transactions.domain.usecase.IsSpeechAvailableUseCase
import com.uit.finance.feature.transactions.domain.usecase.IsVoiceConsentNeededUseCase
import com.uit.finance.feature.transactions.domain.usecase.ListenSpeechUseCase
import com.uit.finance.feature.transactions.domain.usecase.OpenMicSettingsUseCase
import com.uit.finance.feature.transactions.domain.usecase.RequestMicPermissionUseCase
import com.uit.finance.feature.transactions.domain.usecase.StopListeningUseCase
import com.uit.finance.feature.transactions.presentation.editor.VoiceDeps
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf

internal class FakeVoiceInterpreter : VoiceInterpreter {
    var result: VoiceOutcome = VoiceOutcome.Filled(emptyList(), VoiceSource.AI)
    var selectedAccountId: String? = null
    val texts = mutableListOf<String>()

    var millis = 0L

    override suspend fun interpret(text: String, context: VoiceContext): VoiceOutcome {
        texts += text
        selectedAccountId = context.defaultAccountId
        delay(millis)
        return result
    }
}

internal class FakeVoiceSettings(var consented: Boolean = true, var enabled: Boolean = true) : VoiceSettingsRepository {
    override fun consentAnswered() = consented
    override fun aiEnabled() = enabled
    override fun observeAiEnabled() = flowOf(enabled)
    override fun answerConsent(accept: Boolean) {
        consented = true
        enabled = accept
    }
}

internal class FakeVoiceQuota(var quota: VoiceQuota? = null) : VoiceQuotaRepository {
    override suspend fun check() = quota
    override fun observe() = flowOf(quota)
}

internal class FakeSpeech(
    var available: Boolean = true,
    var granted: Boolean = true,
    var events: List<SpeechEvent> = emptyList(),
) : SpeechInput, SpeechPermission {
    var stopped = 0
    var settingsOpened = 0

    override fun isAvailable() = available
    /** Nói mãi không dừng: chỉ kết thúc khi bị gọi [stop]. */
    var endless = false
    private val stopSignal = CompletableDeferred<Unit>()

    override fun listen(languageTag: String): Flow<SpeechEvent> = flow {
        if (endless) stopSignal.await()
        events.forEach { emit(it) }
    }
    override fun stop() {
        stopped++
        stopSignal.complete(Unit)
    }
    override suspend fun isGranted() = granted
    override suspend fun request() = granted
    override fun openSystemSettings() {
        settingsOpened++
    }
}

internal fun voiceDeps(
    interpreter: VoiceInterpreter,
    settings: VoiceSettingsRepository,
    speech: FakeSpeech,
    clock: Clock,
    quota: VoiceQuotaRepository = FakeVoiceQuota(),
) = VoiceDeps(
    interpret = InterpretVoiceUseCase(interpreter, clock),
    isConsentNeeded = IsVoiceConsentNeededUseCase(settings),
    answerConsent = AnswerVoiceConsentUseCase(settings),
    listen = ListenSpeechUseCase(speech),
    stopListening = StopListeningUseCase(speech),
    isSpeechAvailable = IsSpeechAvailableUseCase(speech),
    requestMicPermission = RequestMicPermissionUseCase(speech),
    openMicSettings = OpenMicSettingsUseCase(speech),
    checkQuota = CheckVoiceQuotaUseCase(quota),
)
