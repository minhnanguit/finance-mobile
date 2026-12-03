package com.uit.finance.core.voice.data

import com.russhwolf.settings.Settings
import com.uit.finance.core.session.LocalDataState
import com.uit.finance.core.session.UserDataCleaner
import com.uit.finance.core.session.UserSession
import com.uit.finance.core.voice.domain.VoiceConsent
import com.uit.finance.core.voice.domain.VoiceSettingsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

/** Lưu theo user: người đăng nhập sau không thừa hưởng sự đồng ý của người trước. Chưa mở sổ thì AI tắt. */
internal class VoiceSettingsRepositoryImpl(
    private val settings: Settings,
    private val session: UserSession,
) : VoiceSettingsRepository {

    private val changes = MutableStateFlow(0L)

    override fun consentAnswered(): Boolean = userId()?.let(::answered) ?: false

    override fun aiEnabled(): Boolean = userId()?.let(::enabled) ?: false

    override fun observeAiEnabled(): Flow<Boolean> = combine(session.state, changes) { state, _ ->
        (state as? LocalDataState.Ready)?.let { enabled(it.userId) } ?: false
    }.distinctUntilChanged()

    override fun answerConsent(accept: Boolean) {
        val userId = userId() ?: return
        settings.putInt(versionKey(userId), VoiceConsent.VERSION)
        settings.putBoolean(enabledKey(userId), accept)
        changes.value++
    }

    private fun userId(): String? = (session.state.value as? LocalDataState.Ready)?.userId

    private fun answered(userId: String) = settings.getInt(versionKey(userId), 0) == VoiceConsent.VERSION

    private fun enabled(userId: String) = answered(userId) && settings.getBoolean(enabledKey(userId), false)

    internal companion object {
        fun versionKey(userId: String) = "voice.$userId.consent_version"
        fun enabledKey(userId: String) = "voice.$userId.ai_enabled"
    }
}

/** Chỉ cần `Settings`: lấy `UserSession` ở đây sẽ thành vòng tròn trong Koin (xem `CaptureDeviceKeys`). */
internal class VoiceUserDataCleaner(private val settings: Settings) : UserDataCleaner {
    override suspend fun clear(userId: String) {
        settings.remove(VoiceSettingsRepositoryImpl.versionKey(userId))
        settings.remove(VoiceSettingsRepositoryImpl.enabledKey(userId))
        settings.remove(VoiceQuotaRepositoryImpl.quotaKey(userId))
    }
}
