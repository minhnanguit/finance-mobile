@file:OptIn(ExperimentalCoroutinesApi::class, ExperimentalTime::class)

package com.uit.finance.feature.settings.presentation

import app.cash.turbine.test
import com.uit.finance.core.common.result.AppError
import com.uit.finance.core.common.result.AppResult
import com.uit.finance.feature.settings.domain.model.AccountProfile
import com.uit.finance.feature.settings.domain.model.PasswordChange
import com.uit.finance.feature.settings.domain.model.SettingsAppInfo
import com.uit.finance.feature.settings.domain.usecase.ChangePasswordUseCase
import com.uit.finance.feature.settings.domain.usecase.CountUnsentChangesUseCase
import com.uit.finance.feature.settings.domain.usecase.LogoutUseCase
import com.uit.finance.feature.settings.domain.usecase.ObserveAccountProfileUseCase
import com.uit.finance.feature.settings.domain.usecase.ObserveReminderSettingsUseCase
import com.uit.finance.feature.settings.domain.usecase.SetReminderEnabledUseCase
import com.uit.finance.feature.settings.domain.usecase.SetReminderTimeUseCase
import com.uit.finance.feature.settings.domain.usecase.ObserveVoiceAiUseCase
import com.uit.finance.feature.settings.domain.usecase.ObserveVoiceQuotaUseCase
import com.uit.finance.feature.settings.domain.usecase.RefreshVoiceQuotaUseCase
import com.uit.finance.feature.settings.domain.usecase.SetVoiceAiUseCase
import com.uit.finance.core.voice.domain.VoiceQuota
import com.uit.finance.core.voice.domain.VoiceQuotaRepository
import com.uit.finance.core.voice.domain.VoiceSettingsRepository
import com.uit.finance.feature.settings.domain.usecase.GetNotificationPermissionUseCase
import com.uit.finance.feature.settings.domain.usecase.OpenNotificationSettingsUseCase
import com.uit.finance.core.notification.NotificationPermission
import com.uit.finance.core.notification.NotificationPermissionStatus
import com.uit.finance.core.reminder.domain.model.ReminderSettings
import com.uit.finance.core.reminder.domain.repository.ReminderSettingsRepository
import com.uit.finance.feature.settings.presentation.settings.SettingsEffect
import com.uit.finance.feature.settings.presentation.settings.SettingsIntent
import com.uit.finance.feature.settings.presentation.settings.SettingsViewModel
import com.uit.finance.feature.settings.testing.FakeAccountRepository
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.ExperimentalTime
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.datetime.LocalTime
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

class SettingsViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private val accounts = FakeAccountRepository()
    private val reminders = FakeReminderSettingsRepository()
    private val notificationPermission = FakeNotificationPermission()
    private val voice = FakeVoiceSettings()
    private val quotas = FakeVoiceQuotas()
    private val appInfo = SettingsAppInfo("1.4.0", "https://finance.test/privacy")

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun viewModel() = SettingsViewModel(
        observeProfile = ObserveAccountProfileUseCase(accounts),
        appInfo = appInfo,
        changePassword = ChangePasswordUseCase(accounts),
        countUnsentChanges = CountUnsentChangesUseCase(accounts),
        logout = LogoutUseCase(accounts),
        observeReminderSettings = ObserveReminderSettingsUseCase(reminders),
        setReminderEnabled = SetReminderEnabledUseCase(reminders, notificationPermission),
        setReminderTime = SetReminderTimeUseCase(reminders),
        getNotificationPermission = GetNotificationPermissionUseCase(notificationPermission),
        openNotificationSettings = OpenNotificationSettingsUseCase(notificationPermission),
        observeVoiceAi = ObserveVoiceAiUseCase(voice),
        setVoiceAi = SetVoiceAiUseCase(voice),
        observeVoiceQuota = ObserveVoiceQuotaUseCase(quotas),
        refreshVoiceQuota = RefreshVoiceQuotaUseCase(quotas),
    )

    @Test
    fun `hiện hồ sơ và phiên bản`() = runTest(dispatcher) {
        accounts.profile.value = AccountProfile("Ann", "ann@example.com", Instant.parse("2026-10-15T08:00:00Z"))
        val vm = viewModel()
        advanceUntilIdle()

        val state = vm.state.value
        assertEquals("Ann", state.profile?.displayName)
        assertEquals("Thành viên từ 10/2026", state.profile?.memberSince)
        assertEquals("1.4.0", state.versionName)
    }

    @Test
    fun `đổi mật khẩu xong thì báo - huỷ thì im lặng`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()

        vm.onIntent(SettingsIntent.ChangePasswordClicked)
        advanceUntilIdle()
        assertEquals("Đã đổi mật khẩu", vm.state.value.message?.resolve())
        assertFalse(vm.state.value.isChangingPassword)

        vm.onIntent(SettingsIntent.MessageShown)
        accounts.passwordChangeResult = AppResult.Success(PasswordChange.Cancelled)
        vm.onIntent(SettingsIntent.ChangePasswordClicked)
        advanceUntilIdle()
        assertNull(vm.state.value.message)
        assertEquals(2, accounts.passwordChangeCalls)
    }

    @Test
    fun `đổi nhầm tài khoản khác hoặc lỗi mạng thì báo`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()

        accounts.passwordChangeResult = AppResult.Success(PasswordChange.DifferentAccount)
        vm.onIntent(SettingsIntent.ChangePasswordClicked)
        advanceUntilIdle()
        assertTrue(vm.state.value.message?.resolve().orEmpty().contains("tài khoản khác"))

        vm.onIntent(SettingsIntent.MessageShown)
        accounts.passwordChangeResult = AppResult.Failure(AppError.Network("offline"))
        vm.onIntent(SettingsIntent.ChangePasswordClicked)
        advanceUntilIdle()
        assertNotNull(vm.state.value.message)
        assertFalse(vm.state.value.isChangingPassword)
    }

    @Test
    fun `đang mở form đổi mật khẩu thì bấm thêm không mở lần hai`() = runTest(dispatcher) {
        val browsing = CompletableDeferred<Unit>()
        accounts.passwordChangeGate = browsing
        val vm = viewModel()
        advanceUntilIdle()

        vm.onIntent(SettingsIntent.ChangePasswordClicked)
        advanceUntilIdle()
        assertTrue(vm.state.value.isChangingPassword)
        vm.onIntent(SettingsIntent.ChangePasswordClicked)
        browsing.complete(Unit)
        advanceUntilIdle()

        assertEquals(1, accounts.passwordChangeCalls)
        assertFalse(vm.state.value.isChangingPassword)
    }

    @Test
    fun `còn thay đổi chưa gửi thì hỏi trước khi đăng xuất`() = runTest(dispatcher) {
        accounts.unsent = 2
        val vm = viewModel()
        advanceUntilIdle()

        vm.effects.test {
            vm.onIntent(SettingsIntent.LogoutClicked)
            advanceUntilIdle()
            assertEquals(2L, vm.state.value.unsentChangesWarning)
            assertEquals(0, accounts.logoutCalls)

            vm.onIntent(SettingsIntent.LogoutConfirmed)
            assertEquals(SettingsEffect.LoggedOut, awaitItem())
        }
        assertEquals(1, accounts.logoutCalls)
    }

    @Test
    fun `mở chính sách quyền riêng tư trong trình duyệt và mở màn xoá tài khoản`() = runTest(dispatcher) {
        val vm = viewModel()

        vm.effects.test {
            vm.onIntent(SettingsIntent.PrivacyPolicyClicked)
            assertEquals(SettingsEffect.OpenUrl("https://finance.test/privacy"), awaitItem())
            vm.onIntent(SettingsIntent.DeleteAccountClicked)
            assertEquals(SettingsEffect.OpenDeleteAccount, awaitItem())
        }
    }

    @Test
    fun `không còn thay đổi chưa gửi thì đăng xuất luôn - không hỏi`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()

        vm.effects.test {
            vm.onIntent(SettingsIntent.LogoutClicked)
            assertEquals(SettingsEffect.LoggedOut, awaitItem())
        }
        assertNull(vm.state.value.unsentChangesWarning)
        assertEquals(1, accounts.logoutCalls)
    }

    @Test
    fun `đóng cảnh báo thay đổi chưa gửi thì ở lại - không đăng xuất`() = runTest(dispatcher) {
        accounts.unsent = 3
        val vm = viewModel()
        advanceUntilIdle()

        vm.onIntent(SettingsIntent.LogoutClicked)
        advanceUntilIdle()
        vm.onIntent(SettingsIntent.LogoutWarningDismissed)
        advanceUntilIdle()

        assertNull(vm.state.value.unsentChangesWarning)
        assertEquals(0, accounts.logoutCalls)
    }

    @Test
    fun `đăng xuất lỗi thì báo và cho bấm lại`() = runTest(dispatcher) {
        accounts.logoutResult = AppResult.Failure(AppError.Storage("disk"))
        val vm = viewModel()
        advanceUntilIdle()

        vm.onIntent(SettingsIntent.LogoutClicked)
        advanceUntilIdle()

        assertNotNull(vm.state.value.message)
        assertFalse(vm.state.value.isLoggingOut)
        vm.onIntent(SettingsIntent.LogoutClicked)
        advanceUntilIdle()
        assertEquals(2, accounts.logoutCalls)
    }

    @Test
    fun `bật nhắc sau khi được cấp quyền`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        vm.onIntent(SettingsIntent.ReminderToggled(true))
        advanceUntilIdle()
        assertTrue(vm.state.value.reminder.enabled)
    }

    @Test
    fun `từ chối quyền thì công tắc vẫn tắt`() = runTest(dispatcher) {
        notificationPermission.status = NotificationPermissionStatus.Denied
        val vm = viewModel()
        advanceUntilIdle()
        vm.onIntent(SettingsIntent.ReminderToggled(true))
        advanceUntilIdle()
        assertFalse(vm.state.value.reminder.enabled)
        assertNotNull(vm.state.value.message)
    }

    @Test
    fun `đổi giờ nhắc cập nhật state`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        vm.onIntent(SettingsIntent.ReminderTimePicked(19, 45))
        advanceUntilIdle()
        assertEquals("19:45", vm.state.value.reminder.timeLabel)
    }

    @Test
    fun `tắt nhắc thì công tắc tắt`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        vm.onIntent(SettingsIntent.ReminderToggled(true))
        advanceUntilIdle()
        vm.onIntent(SettingsIntent.ReminderToggled(false))
        advanceUntilIdle()
        assertFalse(vm.state.value.reminder.enabled)
    }

    @Test
    fun `quay lại màn hình khi mất quyền thì báo bị chặn`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        vm.onIntent(SettingsIntent.ReminderToggled(true))
        advanceUntilIdle()
        notificationPermission.status = NotificationPermissionStatus.Denied
        vm.onIntent(SettingsIntent.ScreenResumed)
        advanceUntilIdle()
        assertTrue(vm.state.value.reminder.enabled)
        assertTrue(vm.state.value.reminder.notificationsBlocked)
    }

    @Test
    fun `mở lại màn thì cập nhật số lượt còn lại`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        assertNull(vm.state.value.voiceQuotaLabel)

        vm.onIntent(SettingsIntent.ScreenResumed)
        advanceUntilIdle()

        assertEquals("Còn 13/20 lượt hôm nay", vm.state.value.voiceQuotaLabel)
    }

    @Test
    fun `bật AI phải xác nhận nội dung đồng ý còn tắt thì tắt ngay`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()

        vm.onIntent(SettingsIntent.VoiceAiToggled(true))
        assertTrue(vm.state.value.isVoiceConsentOpen)
        assertFalse(voice.enabled.value)
        vm.onIntent(SettingsIntent.VoiceConsentDismissed)
        assertFalse(voice.enabled.value)

        vm.onIntent(SettingsIntent.VoiceAiToggled(true))
        vm.onIntent(SettingsIntent.VoiceConsentAccepted)
        advanceUntilIdle()
        assertTrue(vm.state.value.voiceAiEnabled)
        assertFalse(vm.state.value.isVoiceConsentOpen)

        vm.onIntent(SettingsIntent.VoiceAiToggled(false))
        advanceUntilIdle()
        assertFalse(vm.state.value.voiceAiEnabled)
    }
}

private class FakeVoiceQuotas : VoiceQuotaRepository {
    private val known = MutableStateFlow<VoiceQuota?>(null)
    override suspend fun check(): VoiceQuota? {
        known.value = VoiceQuota(limit = 20, used = 7, resetAt = Instant.fromEpochSeconds(2_000_000_000))
        return known.value
    }
    override fun observe(): Flow<VoiceQuota?> = known
}

private class FakeVoiceSettings : VoiceSettingsRepository {
    val enabled = MutableStateFlow(false)
    override fun consentAnswered() = true
    override fun aiEnabled() = enabled.value
    override fun observeAiEnabled(): Flow<Boolean> = enabled
    override fun answerConsent(accept: Boolean) { enabled.value = accept }
}

private class FakeReminderSettingsRepository : ReminderSettingsRepository {
    private val state = MutableStateFlow(ReminderSettings.DEFAULT)
    override fun observe(): Flow<ReminderSettings> = state
    override suspend fun setEnabled(enabled: Boolean) { state.value = state.value.copy(enabled = enabled) }
    override suspend fun setTime(time: LocalTime) { state.value = state.value.copy(time = time) }
}

private class FakeNotificationPermission : NotificationPermission {
    var status = NotificationPermissionStatus.Granted
    var openedSettings = false
    override suspend fun status() = status
    override suspend fun request() = status
    override fun openSystemSettings() { openedSettings = true }
}
