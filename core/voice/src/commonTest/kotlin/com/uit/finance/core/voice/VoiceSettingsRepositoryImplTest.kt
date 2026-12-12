package com.uit.finance.core.voice

import com.russhwolf.settings.Settings
import com.uit.finance.core.session.LocalDataState
import com.uit.finance.core.session.SessionNotice
import com.uit.finance.core.session.UserSession
import com.uit.finance.core.voice.data.VoiceSettingsRepositoryImpl
import com.uit.finance.core.voice.data.VoiceUserDataCleaner
import com.uit.finance.core.voice.domain.VoiceConsent
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest

class VoiceSettingsRepositoryImplTest {

    private val store = MemorySettings()
    private val session = FakeUserSession()
    private val repository = VoiceSettingsRepositoryImpl(store, session)

    @Test
    fun `nguoi dang nhap sau khong thua huong su dong y cua nguoi truoc`() = runTest {
        session.state.value = LocalDataState.Ready("a")
        repository.answerConsent(accept = true)
        assertTrue(repository.aiEnabled())
        assertTrue(repository.observeAiEnabled().first())

        session.state.value = LocalDataState.Ready("b")

        assertFalse(repository.consentAnswered())
        assertFalse(repository.aiEnabled())
        assertFalse(repository.observeAiEnabled().first())
    }

    @Test
    fun `chon chi dung tren may la da tra loi nhung AI tat`() {
        session.state.value = LocalDataState.Ready("a")
        repository.answerConsent(accept = false)

        assertTrue(repository.consentAnswered())
        assertFalse(repository.aiEnabled())
    }

    @Test
    fun `noi dung dong y doi phien ban thi AI tat va phai hoi lai`() {
        session.state.value = LocalDataState.Ready("a")
        repository.answerConsent(accept = true)
        store.putInt(VoiceSettingsRepositoryImpl.versionKey("a"), VoiceConsent.VERSION - 1)

        assertFalse(repository.consentAnswered())
        assertFalse(repository.aiEnabled())
    }

    @Test
    fun `dang xuat thi xoa cau tra loi`() = runTest {
        session.state.value = LocalDataState.Ready("a")
        repository.answerConsent(accept = true)

        VoiceUserDataCleaner(store).clear("a")

        assertFalse(repository.consentAnswered())
    }
}

internal class FakeUserSession : UserSession {
    override val state = MutableStateFlow<LocalDataState>(LocalDataState.SignedOut)
    override val notice = MutableStateFlow<SessionNotice?>(null)
    override fun start() = Unit
    override fun refresh() = Unit
    override fun acknowledgeNotice() = Unit
    override suspend fun wipeCurrentUser() = Unit
    override suspend fun discardDeletedAccount() = Unit
    override suspend fun otherUsersOnDevice(currentUserId: String): Set<String> = emptySet()
    override suspend fun usersOnDevice(): Set<String> = emptySet()
    override suspend fun wipe(userIds: Set<String>) = Unit
}

internal class MemorySettings : Settings {
    private val values = mutableMapOf<String, Any>()
    override val keys: Set<String> get() = values.keys
    override val size: Int get() = values.size
    override fun clear() = values.clear()
    override fun remove(key: String) { values.remove(key) }
    override fun hasKey(key: String) = key in values
    override fun putInt(key: String, value: Int) { values[key] = value }
    override fun getInt(key: String, defaultValue: Int) = values[key] as? Int ?: defaultValue
    override fun getIntOrNull(key: String) = values[key] as? Int
    override fun putLong(key: String, value: Long) { values[key] = value }
    override fun getLong(key: String, defaultValue: Long) = values[key] as? Long ?: defaultValue
    override fun getLongOrNull(key: String) = values[key] as? Long
    override fun putString(key: String, value: String) { values[key] = value }
    override fun getString(key: String, defaultValue: String) = values[key] as? String ?: defaultValue
    override fun getStringOrNull(key: String) = values[key] as? String
    override fun putFloat(key: String, value: Float) { values[key] = value }
    override fun getFloat(key: String, defaultValue: Float) = values[key] as? Float ?: defaultValue
    override fun getFloatOrNull(key: String) = values[key] as? Float
    override fun putDouble(key: String, value: Double) { values[key] = value }
    override fun getDouble(key: String, defaultValue: Double) = values[key] as? Double ?: defaultValue
    override fun getDoubleOrNull(key: String) = values[key] as? Double
    override fun putBoolean(key: String, value: Boolean) { values[key] = value }
    override fun getBoolean(key: String, defaultValue: Boolean) = values[key] as? Boolean ?: defaultValue
    override fun getBooleanOrNull(key: String) = values[key] as? Boolean
}
