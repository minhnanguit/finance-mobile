@file:OptIn(ExperimentalTime::class)

package com.uit.finance.core.voice.data

import com.russhwolf.settings.Settings
import com.uit.finance.core.common.result.AppResult
import com.uit.finance.core.common.time.Clock
import com.uit.finance.core.network.api.AssistantApi
import com.uit.finance.core.network.api.apiCall
import com.uit.finance.core.network.api.model.AssistantQuotaDto
import com.uit.finance.core.session.LocalDataState
import com.uit.finance.core.session.UserSession
import com.uit.finance.core.voice.domain.VoiceQuota
import com.uit.finance.core.voice.domain.VoiceQuotaRepository
import com.uit.finance.core.voice.domain.VoiceSettingsRepository
import kotlin.time.Duration.Companion.seconds
import kotlin.time.ExperimentalTime
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Hạn mức gần nhất máy chủ trả về, lưu theo user (M6). App không ghi cứng con số nào. Request không bị huỷ khi thôi chờ
 * (xem [DefaultVoiceInterpreter]), nên kết quả có thể về sau khi đã đổi tài khoản: chỉ lưu khi vẫn là user lúc gửi.
 */
internal class VoiceQuotaRepositoryImpl(
    private val api: AssistantApi,
    private val settings: Settings,
    private val session: UserSession,
    private val voiceSettings: VoiceSettingsRepository,
    private val clock: Clock,
    private val scope: CoroutineScope,
) : VoiceQuotaRepository {

    private val changes = MutableStateFlow(0L)

    override suspend fun check(): VoiceQuota? {
        if (!voiceSettings.aiEnabled()) return null
        return exhausted() ?: fetch()
    }

    override fun observe(): Flow<VoiceQuota?> =
        combine(session.state, changes) { _, _ -> currentUser()?.let(::read) }.distinctUntilChanged()

    /** Đã biết là hết lượt và chưa tới giờ mở lại. */
    fun exhausted(): VoiceQuota? = currentUser()?.let(::read)?.takeIf { it.remaining == 0 }

    suspend fun fetch(): VoiceQuota? {
        val userId = currentUser()
        val call = scope.async {
            when (val result = apiCall { api.quota() }) {
                is AppResult.Success -> save(userId, result.value)
                is AppResult.Failure -> null
            }
        }
        return withTimeoutOrNull(WAIT) { call.await() }
    }

    fun save(userId: String?, dto: AssistantQuotaDto): VoiceQuota {
        val quota = VoiceQuota(limit = dto.limit, used = dto.used, resetAt = dto.resetAt)
        if (userId != null && userId == currentUser()) {
            settings.putString(quotaKey(userId), "${quota.limit},${quota.used},${quota.resetAt.toEpochMilliseconds()}")
            changes.value++
        }
        return quota
    }

    fun currentUser(): String? = (session.state.value as? LocalDataState.Ready)?.userId

    private fun read(userId: String): VoiceQuota? {
        val parts = settings.getStringOrNull(quotaKey(userId))?.split(',') ?: return null
        if (parts.size != 3) return null
        val quota = VoiceQuota(
            limit = parts[0].toIntOrNull() ?: return null,
            used = parts[1].toIntOrNull() ?: return null,
            resetAt = Instant.fromEpochMilliseconds(parts[2].toLongOrNull() ?: return null),
        )
        return quota.takeIf { clock.now() < it.resetAt }
    }

    internal companion object {
        val WAIT = 2.seconds
        fun quotaKey(userId: String) = "voice.$userId.quota"
    }
}
