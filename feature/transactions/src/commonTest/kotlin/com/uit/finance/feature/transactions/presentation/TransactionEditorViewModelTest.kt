@file:OptIn(ExperimentalCoroutinesApi::class, kotlin.time.ExperimentalTime::class)

package com.uit.finance.feature.transactions.presentation

import app.cash.turbine.test
import com.uit.finance.core.common.money.Money
import com.uit.finance.core.ledger.domain.model.CategoryKind
import com.uit.finance.core.ledger.domain.model.TransactionType
import com.uit.finance.core.ledger.testing.FakeAccountRepository
import com.uit.finance.core.ledger.testing.FakeCategoryRepository
import com.uit.finance.core.ledger.testing.FakeTransactionRepository
import com.uit.finance.core.ledger.testing.NOON_2023_11_14
import com.uit.finance.core.ledger.testing.account
import com.uit.finance.core.ledger.testing.category
import com.uit.finance.core.ledger.testing.transaction
import com.uit.finance.core.presentation.money.MoneyFormatter
import com.uit.finance.core.presentation.money.MoneyInput
import com.uit.finance.core.testing.TestClock
import com.uit.finance.feature.transactions.domain.usecase.DeleteTransactionUseCase
import com.uit.finance.feature.transactions.domain.usecase.ObserveTransactionFormDataUseCase
import com.uit.finance.feature.transactions.domain.usecase.ObserveTransactionUseCase
import com.uit.finance.feature.transactions.domain.usecase.SaveTransactionUseCase
import com.uit.finance.feature.transactions.presentation.editor.TransactionEditorArgs
import com.uit.finance.feature.transactions.presentation.editor.TransactionEditorEffect
import com.uit.finance.feature.transactions.presentation.editor.TransactionEditorIntent
import com.uit.finance.feature.transactions.presentation.editor.TransactionEditorViewModel
import com.uit.finance.feature.transactions.presentation.editor.EditorField
import com.uit.finance.feature.transactions.presentation.editor.VoicePhase
import com.uit.finance.core.speech.SpeechError
import com.uit.finance.core.speech.SpeechEvent
import com.uit.finance.core.voice.domain.VoiceDraft
import com.uit.finance.core.voice.domain.VoiceOutcome
import com.uit.finance.core.voice.domain.VoiceQuota
import com.uit.finance.core.voice.domain.VoiceSource
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.datetime.LocalDate

/* Tên test không dùng dấu phẩy / hai chấm / ngoặc: Kotlin/Native không cho phép trong identifier. */
class TransactionEditorViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private val accounts = FakeAccountRepository()
    private val categories = FakeCategoryRepository()
    private val transactions = FakeTransactionRepository(accounts)
    private val today = LocalDate(2023, 11, 14)
    private val interpreter = FakeVoiceInterpreter()
    private val voiceSettings = FakeVoiceSettings()
    private val speech = FakeSpeech()
    private val quota = FakeVoiceQuota()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        accounts.accounts.value = listOf(
            account("old", "Ví cũ", archived = true, sortOrder = 0),
            account("cash", "Tiền mặt", sortOrder = 1),
            account("bank", "Bank", sortOrder = 2),
            account("usd", "USD", currency = "USD", sortOrder = 3),
        )
        categories.categories.value = listOf(
            category("food", "Ăn uống"),
            category("salary", "Lương", kind = CategoryKind.INCOME),
            category("gone", "Cũ", archived = true),
        )
    }

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun viewModel(transactionId: String? = null, initialNote: String? = null, voice: Boolean = false) = TransactionEditorViewModel(
        args = TransactionEditorArgs(transactionId, initialNote, voice),
        observeFormData = ObserveTransactionFormDataUseCase(accounts, categories),
        observeTransaction = ObserveTransactionUseCase(transactions),
        saveTransaction = SaveTransactionUseCase(transactions, categories, TestClock(NOON_2023_11_14)),
        deleteTransaction = DeleteTransactionUseCase(transactions),
        clock = TestClock(NOON_2023_11_14),
        voiceDeps = voiceDeps(interpreter, voiceSettings, speech, TestClock(NOON_2023_11_14), quota),
        money = MoneyFormatter(),
    )

    @Test
    fun `thêm mới mặc định là chi từ ví đang dùng đầu tiên vào hôm nay`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()

        val state = vm.state.value
        assertEquals(TransactionType.EXPENSE, state.type)
        assertEquals("cash", state.accountId)
        assertEquals(listOf("cash", "bank", "usd"), state.accounts.map { it.id })
        assertEquals(listOf("food"), state.categories.map { it.id })
        assertEquals(today, state.occurredOn)
        assertFalse(state.canSave)
    }

    @Test
    fun `gõ số tiền - chọn danh mục - lưu là xong ba chạm`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()

        vm.onIntent(TransactionEditorIntent.AmountChanged("55.000"))
        vm.onIntent(TransactionEditorIntent.CategorySelected("food"))
        assertTrue(vm.state.value.canSave)

        vm.effects.test {
            vm.onIntent(TransactionEditorIntent.SaveClicked)
            advanceUntilIdle()
            assertEquals(TransactionEditorEffect.Close, awaitItem())
        }
        val saved = transactions.transactions.value.single()
        assertEquals(Money(55_000, "VND"), saved.amount)
        assertEquals("food", saved.categoryId)
        assertEquals(today, saved.occurredOn)
    }

    @Test
    fun `chuyển tiền chỉ cho ví nhận khác ví đi và cùng tiền tệ`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()

        vm.onIntent(TransactionEditorIntent.TypeChanged(TransactionType.TRANSFER))
        assertEquals(listOf("bank"), vm.state.value.counterAccounts.map { it.id })
        assertEquals(null, vm.state.value.categoryId)

        vm.onIntent(TransactionEditorIntent.CounterAccountSelected("bank"))
        vm.onIntent(TransactionEditorIntent.AmountChanged("12,5"))
        vm.onIntent(TransactionEditorIntent.AccountSelected("usd")) // đổi sang ví USD
        val state = vm.state.value
        assertEquals("USD", state.currency)
        assertEquals(null, state.counterAccountId) // bank là VND: bỏ chọn
        assertEquals(emptyList(), state.counterAccounts)
    }

    @Test
    fun `chuyển tiền có phí mà chưa có danh mục phí thì báo dưới ô phí`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        vm.onIntent(TransactionEditorIntent.TypeChanged(TransactionType.TRANSFER))
        vm.onIntent(TransactionEditorIntent.CounterAccountSelected("bank"))
        vm.onIntent(TransactionEditorIntent.AmountChanged("1000000"))
        vm.onIntent(TransactionEditorIntent.FeeChanged("3300"))

        vm.onIntent(TransactionEditorIntent.SaveClicked)
        advanceUntilIdle()

        assertNotNull(vm.state.value.feeError)
        assertEquals(null, vm.state.value.error)
        assertFalse(vm.state.value.isSaving)
        assertEquals(emptyList(), transactions.transactions.value)
    }

    @Test
    fun `sửa giao dịch điền sẵn và vẫn giữ ví đã lưu trữ của nó`() = runTest(dispatcher) {
        transactions.transactions.value = listOf(
            transaction("t1", TransactionType.EXPENSE, "old", 25_000, LocalDate(2023, 11, 1), categoryId = "gone", payee = "Phở"),
        )
        val vm = viewModel("t1")
        advanceUntilIdle()

        val state = vm.state.value
        assertFalse(state.isNew)
        assertEquals("25000", state.amount)
        assertEquals("old", state.accountId)
        assertEquals("gone", state.categoryId)
        assertEquals("Phở", state.payee)
        assertEquals(listOf("old", "cash", "bank", "usd"), state.accounts.map { it.id })
    }

    // ---- Nhập bằng giọng nói (VOICE-INPUT-PLAN F1–F4, L8) ----

    private fun draft(
        amount: Long? = 45_000,
        category: String? = "food",
        account: String? = null,
        date: LocalDate? = null,
        note: String? = "ăn phở",
        type: TransactionType = TransactionType.EXPENSE,
        needsCheck: Boolean = false,
        currency: String = "VND",
        counter: String? = null,
        fee: Long? = null,
    ) = VoiceDraft(
        type, amount, category, account, date, note,
        amountNeedsCheck = needsCheck, currency = currency, feeMinor = fee, counterAccountId = counter,
    )

    private fun sayMany(vm: TransactionEditorViewModel) {
        interpreter.result = VoiceOutcome.Filled(
            listOf(
                draft(amount = 30_000, note = "Cà phê", account = "bank", date = LocalDate(2023, 11, 13)),
                draft(amount = 5_000, note = "Gửi xe"),
                draft(amount = 1_000_000, note = null, type = TransactionType.INCOME, category = "salary"),
            ),
            VoiceSource.AI,
        )
        speech.events = listOf(SpeechEvent.Final("cà phê 30, gửi xe 5, lương 1 triệu"))
        vm.onIntent(TransactionEditorIntent.VoiceClicked)
    }

    @Test
    fun `câu nhiều khoản lưu lần lượt rồi mới đóng`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        vm.effects.test {
            sayMany(vm)
            advanceUntilIdle()
            assertTrue(vm.state.value.voiceBanner!!.resolve().contains("Khoản 1/3 · Còn: Gửi xe 5.000 VND, Lương 1.000.000 VND"), vm.state.value.voiceBanner!!.resolve())
            assertFalse(vm.state.value.canUseVoice)
            vm.onIntent(TransactionEditorIntent.NoteChanged("Cà phê sữa"))

            vm.onIntent(TransactionEditorIntent.SaveClicked)
            advanceUntilIdle()
            expectNoEvents()
            val second = vm.state.value
            assertEquals("5000", second.amount)
            assertEquals("Gửi xe", second.note)
            assertEquals("cash", second.accountId)
            assertEquals(today, second.occurredOn)
            assertFalse(second.isSaving)

            vm.onIntent(TransactionEditorIntent.SaveClicked)
            advanceUntilIdle()
            assertEquals(TransactionType.INCOME, vm.state.value.type)
            vm.onIntent(TransactionEditorIntent.SaveClicked)
            advanceUntilIdle()
            assertEquals(TransactionEditorEffect.Close, awaitItem())
        }
        assertEquals(listOf(30_000L, 5_000L, 1_000_000L), transactions.transactions.value.map { it.amount.amountMinor }.sortedBy { listOf(30_000L, 5_000L, 1_000_000L).indexOf(it) })
        assertEquals(3, transactions.transactions.value.map { it.id }.distinct().size)
    }

    @Test
    fun `bỏ qua một khoản thì không lưu và bỏ qua khoản cuối thì đóng`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        vm.effects.test {
            sayMany(vm)
            advanceUntilIdle()
            repeat(2) { vm.onIntent(TransactionEditorIntent.VoiceDraftSkipped) }
            assertEquals("1000000", vm.state.value.amount)
            expectNoEvents()
            vm.onIntent(TransactionEditorIntent.VoiceDraftSkipped)
            assertEquals(TransactionEditorEffect.Close, awaitItem())
        }
        assertTrue(transactions.transactions.value.isEmpty())
    }

    @Test
    fun `thoát giữa chừng thì hỏi trước`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        vm.effects.test {
            sayMany(vm)
            advanceUntilIdle()
            vm.onIntent(TransactionEditorIntent.VoiceDraftSkipped)
            vm.onIntent(TransactionEditorIntent.BackClicked)
            assertTrue(vm.state.value.confirmLeaveVoice)
            assertEquals(2, vm.state.value.unsavedVoiceDrafts)
            vm.onIntent(TransactionEditorIntent.VoiceLeaveDismissed)
            assertFalse(vm.state.value.confirmLeaveVoice)
            expectNoEvents()

            vm.onIntent(TransactionEditorIntent.BackClicked)
            vm.onIntent(TransactionEditorIntent.VoiceLeaveConfirmed)
            assertEquals(TransactionEditorEffect.Close, awaitItem())
        }
    }

    @Test
    fun `không đọc ra gì thì câu nói vào ghi chú và form giữ nguyên`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        say(vm, draft(amount = null, category = null, note = "X"))
        advanceUntilIdle()

        assertEquals("x", vm.state.value.note)
        assertEquals("", vm.state.value.amount)
        assertEquals(null, vm.state.value.voice)
        assertTrue(vm.state.value.voiceBanner!!.resolve().startsWith("Chưa hiểu"))
    }

    @Test
    fun `mở từ nhấn giữ nút cộng thì nghe ngay một lần`() = runTest(dispatcher) {
        speech.endless = true
        val vm = viewModel(voice = true)
        runCurrent()

        assertEquals(VoicePhase.Listening, vm.state.value.voice?.phase)
        vm.onIntent(TransactionEditorIntent.VoiceDismissed)
        accounts.accounts.value = accounts.accounts.value.reversed()
        runCurrent()
        assertEquals(null, vm.state.value.voice)
    }

    @Test
    fun `câu chuyển tiền điền đủ hai ví và phí`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        say(vm, draft(amount = 2_000_000, type = TransactionType.TRANSFER, category = null, account = "bank", counter = "cash", fee = 1_000, note = null))
        advanceUntilIdle()

        val state = vm.state.value
        assertEquals(TransactionType.TRANSFER, state.type)
        assertEquals("bank", state.accountId)
        assertEquals("cash", state.counterAccountId)
        assertEquals("2000000", state.amount)
        assertEquals("1000", state.fee)
        assertTrue(state.canSave)
        assertEquals("cash", interpreter.selectedAccountId)
    }

    @Test
    fun `ví nhận khác tiền tệ thì để trống`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        say(vm, draft(type = TransactionType.TRANSFER, category = null, account = "bank", counter = "usd"))
        advanceUntilIdle()

        assertEquals(null, vm.state.value.counterAccountId)
        assertFalse(vm.state.value.canSave)
    }

    @Test
    fun `hết lượt thì chỉ báo và không nghe`() = runTest(dispatcher) {
        quota.quota = VoiceQuota(limit = 20, used = 20, resetAt = NOON_2023_11_14)
        speech.available = false
        val vm = viewModel()
        advanceUntilIdle()

        vm.onIntent(TransactionEditorIntent.VoiceClicked)
        advanceUntilIdle()

        assertEquals(VoicePhase.QuotaBlocked, vm.state.value.voice?.phase)
        assertTrue(vm.state.value.voice!!.message!!.resolve().contains("20 lượt"))
        assertTrue(interpreter.texts.isEmpty())
    }

    @Test
    fun `còn lượt thì bảng nghe ghi số lượt`() = runTest(dispatcher) {
        quota.quota = VoiceQuota(limit = 20, used = 7, resetAt = NOON_2023_11_14)
        speech.endless = true
        val vm = viewModel()
        advanceUntilIdle()

        vm.onIntent(TransactionEditorIntent.VoiceClicked)
        runCurrent()

        assertEquals(VoicePhase.Listening, vm.state.value.voice?.phase)
        assertEquals("Còn 13/20 lượt hôm nay", vm.state.value.voice?.quotaLabel)
    }

    @Test
    fun `máy chủ báo hết lượt sau khi nói thì form giữ nguyên`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        interpreter.result = VoiceOutcome.QuotaExceeded(null)
        speech.events = listOf(SpeechEvent.Final("phở 45k"))
        vm.onIntent(TransactionEditorIntent.VoiceClicked)
        advanceUntilIdle()

        assertEquals(VoicePhase.QuotaBlocked, vm.state.value.voice?.phase)
        assertEquals("", vm.state.value.amount)
    }

    @Test
    fun `gọi quá nhanh thì đếm ngược rồi cho thử lại`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        interpreter.result = VoiceOutcome.RateLimited(5)
        speech.events = listOf(SpeechEvent.Final("phở 45k"))
        vm.onIntent(TransactionEditorIntent.VoiceClicked)
        advanceTimeBy(2_500)

        assertEquals(VoicePhase.RateLimited, vm.state.value.voice?.phase)
        assertEquals(3, vm.state.value.voice?.retryInSeconds)
        advanceTimeBy(3_000)
        assertEquals(0, vm.state.value.voice?.retryInSeconds)
    }

    private fun say(vm: TransactionEditorViewModel, draft: VoiceDraft) {
        interpreter.result = VoiceOutcome.Filled(listOf(draft), VoiceSource.AI)
        speech.events = listOf(SpeechEvent.Final("x"))
        vm.onIntent(TransactionEditorIntent.VoiceClicked)
    }

    @Test
    fun `ví đô mà câu nói là tiền Việt thì để trống số tiền và báo`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        say(vm, draft(account = "usd"))
        advanceUntilIdle()

        assertEquals("usd", vm.state.value.accountId)
        assertEquals("", vm.state.value.amount)
        assertFalse(EditorField.Amount in vm.state.value.voiceFilled)
        assertTrue(vm.state.value.voiceBanner!!.resolve().contains("USD"))

        say(vm, draft(amount = 1_250, account = "usd", currency = "USD"))
        advanceUntilIdle()
        assertEquals(1_250L, MoneyInput.toMinor(vm.state.value.amount, "USD"))
    }

    @Test
    fun `sửa số tiền xong thì ví và ngày vẫn được điền`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        vm.onIntent(TransactionEditorIntent.AmountChanged("30000"))
        say(vm, draft(account = "bank", date = LocalDate(2023, 11, 13)))
        advanceUntilIdle()

        assertEquals("30000", vm.state.value.amount)
        assertEquals("bank", vm.state.value.accountId)
        assertEquals(LocalDate(2023, 11, 13), vm.state.value.occurredOn)
    }

    @Test
    fun `đã gõ số tiền thì không bị đổi sang ví khác tiền tệ`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        vm.onIntent(TransactionEditorIntent.AmountChanged("30000"))
        say(vm, draft(account = "usd"))
        advanceUntilIdle()

        assertEquals("cash", vm.state.value.accountId)
        assertEquals("30000", vm.state.value.amount)
    }

    @Test
    fun `loại và danh mục đã chọn tay không bị giọng nói đổi`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        vm.onIntent(TransactionEditorIntent.TypeChanged(TransactionType.INCOME))
        say(vm, draft())
        advanceUntilIdle()
        assertEquals(TransactionType.INCOME, vm.state.value.type)
        assertEquals(null, vm.state.value.categoryId)

        val other = viewModel()
        advanceUntilIdle()
        other.onIntent(TransactionEditorIntent.CategorySelected("food"))
        say(other, draft(type = TransactionType.INCOME, category = "salary"))
        advanceUntilIdle()
        assertEquals(TransactionType.EXPENSE, other.state.value.type)
        assertEquals("food", other.state.value.categoryId)
    }

    @Test
    fun `ghi chú mở sẵn không bị giọng nói ghi đè`() = runTest(dispatcher) {
        val vm = viewModel(initialNote = "Tin ngân hàng")
        advanceUntilIdle()
        say(vm, draft())
        advanceUntilIdle()

        assertEquals("Tin ngân hàng", vm.state.value.note)
        assertEquals("45000", vm.state.value.amount)
    }

    @Test
    fun `đóng bảng lúc đang hiểu thì kết quả về muộn không điền vào form`() = runTest(dispatcher) {
        interpreter.millis = 3_000
        val vm = viewModel()
        advanceUntilIdle()
        say(vm, draft())
        runCurrent()
        assertEquals(VoicePhase.Thinking, vm.state.value.voice?.phase)

        vm.onIntent(TransactionEditorIntent.VoiceDismissed)
        advanceUntilIdle()

        assertEquals("", vm.state.value.amount)
        assertEquals(null, vm.state.value.voiceBanner)
    }

    @Test
    fun `nói quá 15 giây thì tự dừng thu và vẫn lấy câu đã nghe`() = runTest(dispatcher) {
        speech.endless = true
        val vm = viewModel()
        advanceUntilIdle()
        say(vm, draft())
        advanceTimeBy(14_000)
        assertEquals(0, speech.stopped)
        advanceTimeBy(2_000)

        assertEquals(1, speech.stopped)
        assertEquals("45000", vm.state.value.amount)
    }

    @Test
    fun `nói một câu là điền sẵn form và không tự lưu`() = runTest(dispatcher) {
        interpreter.result = VoiceOutcome.Filled(listOf(draft(account = "bank", date = LocalDate(2023, 11, 13))), VoiceSource.AI)
        speech.events = listOf(SpeechEvent.Partial("ăn phở"), SpeechEvent.Final("ăn phở 45k hôm qua bằng bank"))
        val vm = viewModel()
        advanceUntilIdle()

        vm.onIntent(TransactionEditorIntent.VoiceClicked)
        advanceUntilIdle()

        val state = vm.state.value
        assertEquals("45000", state.amount)
        assertEquals("food", state.categoryId)
        assertEquals("bank", state.accountId)
        assertEquals(LocalDate(2023, 11, 13), state.occurredOn)
        assertEquals("ăn phở", state.note)
        assertEquals(null, state.voice)
        assertNotNull(state.voiceBanner)
        assertTrue(EditorField.Amount in state.voiceFilled)
        assertTrue(transactions.transactions.value.isEmpty())
        assertEquals(listOf("ăn phở 45k hôm qua bằng bank"), interpreter.texts)
    }

    @Test
    fun `đã sửa tay thì giọng nói chỉ điền ô còn trống`() = runTest(dispatcher) {
        interpreter.result = VoiceOutcome.Filled(listOf(draft(note = "phở")), VoiceSource.AI)
        speech.events = listOf(SpeechEvent.Final("phở 45k"))
        val vm = viewModel()
        advanceUntilIdle()
        vm.onIntent(TransactionEditorIntent.AmountChanged("30000"))

        vm.onIntent(TransactionEditorIntent.VoiceClicked)
        advanceUntilIdle()

        assertEquals("30000", vm.state.value.amount)
        assertEquals("food", vm.state.value.categoryId)
        assertEquals("phở", vm.state.value.note)
    }

    @Test
    fun `danh mục hay ví không có trong sổ thì bỏ qua`() = runTest(dispatcher) {
        interpreter.result = VoiceOutcome.Filled(listOf(draft(category = "gone", account = "old")), VoiceSource.AI)
        speech.events = listOf(SpeechEvent.Final("x"))
        val vm = viewModel()
        advanceUntilIdle()

        vm.onIntent(TransactionEditorIntent.VoiceClicked)
        advanceUntilIdle()

        assertEquals(null, vm.state.value.categoryId)
        assertEquals("cash", vm.state.value.accountId)
    }

    @Test
    fun `câu thu nhập đổi loại sang thu và chọn danh mục thu`() = runTest(dispatcher) {
        interpreter.result = VoiceOutcome.Filled(listOf(draft(type = TransactionType.INCOME, category = "salary", note = null)), VoiceSource.OFFLINE)
        speech.events = listOf(SpeechEvent.Final("nhận lương"))
        val vm = viewModel()
        advanceUntilIdle()

        vm.onIntent(TransactionEditorIntent.VoiceClicked)
        advanceUntilIdle()

        assertEquals(TransactionType.INCOME, vm.state.value.type)
        assertEquals("salary", vm.state.value.categoryId)
        assertTrue(vm.state.value.voiceBanner!!.resolve().contains("ngoại tuyến"))
    }

    @Test
    fun `số tiền AI và máy hiểu khác nhau thì nhắc kiểm tra`() = runTest(dispatcher) {
        interpreter.result = VoiceOutcome.Filled(listOf(draft(needsCheck = true)), VoiceSource.AI)
        speech.events = listOf(SpeechEvent.Final("x"))
        val vm = viewModel()
        advanceUntilIdle()

        vm.onIntent(TransactionEditorIntent.VoiceClicked)
        advanceUntilIdle()
        assertTrue(vm.state.value.amountNeedsCheck)

        vm.onIntent(TransactionEditorIntent.AmountChanged("46000"))
        assertFalse(vm.state.value.amountNeedsCheck)
        assertFalse(EditorField.Amount in vm.state.value.voiceFilled)
    }

    @Test
    fun `lần đầu phải hỏi đồng ý và từ chối thì tắt AI`() = runTest(dispatcher) {
        voiceSettings.consented = false
        speech.events = listOf(SpeechEvent.Error(SpeechError.NO_MATCH))
        val vm = viewModel()
        advanceUntilIdle()

        vm.onIntent(TransactionEditorIntent.VoiceClicked)
        assertEquals(VoicePhase.Consent, vm.state.value.voice?.phase)

        vm.onIntent(TransactionEditorIntent.VoiceConsentAnswered(accept = false))
        advanceUntilIdle()
        assertTrue(voiceSettings.consented)
        assertFalse(voiceSettings.enabled)
        assertEquals(VoicePhase.Error, vm.state.value.voice?.phase)
    }

    @Test
    fun `không có quyền micro thì cho mở cài đặt`() = runTest(dispatcher) {
        speech.granted = false
        val vm = viewModel()
        advanceUntilIdle()

        vm.onIntent(TransactionEditorIntent.VoiceClicked)
        advanceUntilIdle()
        assertEquals(VoicePhase.Error, vm.state.value.voice?.phase)
        assertTrue(vm.state.value.voice!!.canOpenSettings)

        vm.onIntent(TransactionEditorIntent.VoiceOpenSettingsClicked)
        assertEquals(1, speech.settingsOpened)
    }

    @Test
    fun `máy không nhận giọng nói thì gõ câu thay`() = runTest(dispatcher) {
        speech.available = false
        interpreter.result = VoiceOutcome.Filled(listOf(draft()), VoiceSource.OFFLINE)
        val vm = viewModel()
        advanceUntilIdle()

        vm.onIntent(TransactionEditorIntent.VoiceClicked)
        advanceUntilIdle()
        assertEquals(VoicePhase.Typing, vm.state.value.voice?.phase)
        vm.onIntent(TransactionEditorIntent.VoiceTextChanged("phở 45k"))
        vm.onIntent(TransactionEditorIntent.VoiceTextSubmitted)
        advanceUntilIdle()

        assertEquals("45000", vm.state.value.amount)
        assertEquals(listOf("phở 45k"), interpreter.texts)
    }

    @Test
    fun `sửa giao dịch cũ thì không có giọng nói`() = runTest(dispatcher) {
        transactions.transactions.value = listOf(
            transaction("t1", TransactionType.EXPENSE, "cash", 25_000, LocalDate(2023, 11, 1), categoryId = "food"),
        )
        val vm = viewModel("t1")
        advanceUntilIdle()

        assertFalse(vm.state.value.canUseVoice)
        vm.onIntent(TransactionEditorIntent.VoiceClicked)
        assertEquals(null, vm.state.value.voice)
    }
}
