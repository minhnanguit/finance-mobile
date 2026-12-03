@file:OptIn(ExperimentalTime::class)

package com.uit.finance.core.voice

import com.uit.finance.core.network.api.model.AssistantQuotaDto
import com.uit.finance.core.network.api.model.ParseTransactionResultDto
import com.uit.finance.core.network.api.model.ParsedTransactionTypeDto
import com.uit.finance.core.session.LocalDataState
import com.uit.finance.core.testing.TestClock
import com.uit.finance.core.voice.data.VoiceQuotaRepositoryImpl
import com.uit.finance.core.voice.domain.VoiceOutcome
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.time.ExperimentalTime
import kotlin.time.Instant
import kotlinx.coroutines.flow.first
import co.touchlab.kermit.Logger
import com.uit.finance.core.common.money.Money
import com.uit.finance.core.ledger.domain.model.Account
import com.uit.finance.core.ledger.domain.model.AccountType
import com.uit.finance.core.ledger.domain.model.Category
import com.uit.finance.core.ledger.domain.model.CategoryKind
import com.uit.finance.core.network.api.ApiException
import com.uit.finance.core.network.api.AssistantApi
import com.uit.finance.core.network.api.model.ParseTransactionRequestDto
import com.uit.finance.core.network.api.model.ParsedTransactionDto
import com.uit.finance.core.voice.data.DefaultVoiceInterpreter
import com.uit.finance.core.voice.domain.VoiceContext
import com.uit.finance.core.voice.domain.VoiceSettingsRepository
import com.uit.finance.core.voice.domain.VoiceSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate

/* Tên test không dùng dấu phẩy / hai chấm / ngoặc / dấu chấm. */
class VoiceInterpreterTest {

    private val context = VoiceContext(
        today = LocalDate(2026, 11, 29),
        timeZone = null,
        categories = listOf(Category("food", CategoryKind.EXPENSE, "Ăn uống", null, null, null, "food", false)),
        accounts = listOf(Account("cash", "Tiền mặt", AccountType.CASH, Money(0, "VND"), 0, false)),
    )

    private class FakeSettings(var enabled: Boolean = true) : VoiceSettingsRepository {
        override fun consentAnswered() = true
        override fun aiEnabled() = enabled
        override fun observeAiEnabled() = flowOf(enabled)
        override fun answerConsent(accept: Boolean) { enabled = accept }
    }

    private class FakeApi : AssistantApi {
        val requests = mutableListOf<ParseTransactionRequestDto>()
        var result: List<ParsedTransactionDto> = emptyList()
        var error: ApiException? = null
        var quota: AssistantQuotaDto? = null
        var quotaCalls = 0

        override suspend fun quota(): AssistantQuotaDto {
            quotaCalls++
            return quota ?: throw ApiException(status = 503, code = null, title = null, detail = null)
        }
        var responseMillis = 0L
        var finished = 0
        override suspend fun parseTransaction(request: ParseTransactionRequestDto): ParseTransactionResultDto {
            requests += request
            delay(responseMillis)
            finished++
            error?.let { throw it }
            return ParseTransactionResultDto(result, AssistantQuotaDto(20, 8, 12, RESET))
        }
    }

    private val api = FakeApi()
    private val settings = FakeSettings()
    private val clock = TestClock(Instant.parse("2026-12-02T03:00:00Z"))
    private val store = MemorySettings()
    private val session = FakeUserSession().apply { state.value = LocalDataState.Ready("a") }
    private val TestScope.quotas get() = VoiceQuotaRepositoryImpl(api, store, session, settings, clock, backgroundScope)

    private suspend fun TestScope.ask(text: String, context: VoiceContext) =
        assertIs<VoiceOutcome.Filled>(interpreter.interpret(text, context))

    private fun tooMany(code: String, retryAfter: Long? = null) =
        ApiException(status = 429, code = code, title = null, detail = null, retryAfterSeconds = retryAfter)

    private val TestScope.interpreter get() = DefaultVoiceInterpreter(api, settings, quotas, backgroundScope, Logger.withTag("test"))

    private fun aiDraft(amount: Long?, currency: String? = amount?.let { "VND" }) = ParsedTransactionDto(
        type = ParsedTransactionTypeDto.EXPENSE,
        amountMinor = amount,
        currency = currency,
        categoryId = "food",
        accountId = "cash",
        occurredOn = null,
        note = "Ăn phở",
        payee = null,
    )

    @Test
    fun `dung ket qua AI khi da dong y va bat`() = runTest {
        api.result = listOf(aiDraft(45_000))

        val result = ask("ăn phở bốn lăm nghìn", context)

        assertEquals(VoiceSource.AI, result.source)
        assertEquals(45_000, result.first?.amountMinor)
        assertFalse(result.first!!.amountNeedsCheck)
        assertEquals(listOf("food"), api.requests.single().categories.map { it.id })
    }

    @Test
    fun `AI va may doc khac so tien thi danh dau kiem tra`() = runTest {
        api.result = listOf(aiDraft(54_000))

        val result = ask("ăn phở bốn lăm nghìn", context)

        assertTrue(result.first!!.amountNeedsCheck)
    }

    @Test
    fun `AI loi thi dung bo doc tren may`() = runTest {
        api.error = ApiException(status = 503, code = "assistant.unavailable", title = null, detail = null)

        val result = ask("ăn phở bốn lăm nghìn", context)

        assertEquals(VoiceSource.FALLBACK, result.source)
        assertEquals(45_000, result.first?.amountMinor)
    }

    @Test
    fun `chua dong y hoac tat AI thi khong goi mang`() = runTest {
        settings.enabled = false
        assertEquals(VoiceSource.OFFLINE, ask("cà phê 30k", context).source)
        assertTrue(api.requests.isEmpty())
    }

    @Test
    fun `qua 6 giay thi dung bo doc tren may va khong huy request`() = runTest {
        api.result = listOf(aiDraft(45_000))
        api.responseMillis = 10_000

        val result = ask("ăn phở bốn lăm nghìn", context)

        assertEquals(VoiceSource.FALLBACK, result.source)
        assertEquals(6_000, currentTime)
        assertEquals(0, api.finished)
        advanceTimeBy(5_000)
        assertEquals(1, api.finished)
    }

    @Test
    fun `AI va may doc cung so nhung khac tien te thi danh dau kiem tra`() = runTest {
        api.result = listOf(aiDraft(45_000, "USD"))

        val draft = ask("ăn phở bốn lăm nghìn", context).first!!

        assertEquals("USD", draft.currency)
        assertTrue(draft.amountNeedsCheck)
    }

    @Test
    fun `AI khong hieu gi thi dung bo doc tren may`() = runTest {
        api.result = emptyList()

        val result = ask("cà phê 30k", context)

        assertEquals(VoiceSource.OFFLINE, result.source)
        assertEquals(30_000, result.first?.amountMinor)
    }

    @Test
    fun `het luot thi bao va lan sau khong goi mang cho toi gio mo lai`() = runTest {
        api.error = tooMany("assistant.quota_exceeded")
        api.quota = AssistantQuotaDto(20, 20, 0, RESET)

        val first = assertIs<VoiceOutcome.QuotaExceeded>(interpreter.interpret("cà phê 30k", context))
        assertEquals(0, first.quota?.remaining)
        assertEquals(RESET, first.quota?.resetAt)

        assertIs<VoiceOutcome.QuotaExceeded>(interpreter.interpret("cà phê 30k", context))
        assertEquals(0, quotas.check()?.remaining)
        assertEquals(1, api.requests.size)
        assertEquals(1, api.quotaCalls)

        clock.set(RESET)
        api.error = null
        api.result = listOf(aiDraft(30_000))
        assertEquals(VoiceSource.AI, ask("cà phê 30k", context).source)
    }

    @Test
    fun `het luot ma khong hoi duoc so lieu thi van bao nhung khong luu khoa`() = runTest {
        api.error = tooMany("assistant.quota_exceeded")

        val outcome = assertIs<VoiceOutcome.QuotaExceeded>(interpreter.interpret("cà phê 30k", context))

        assertNull(outcome.quota)
        assertNull(quotas.exhausted())
    }

    @Test
    fun `goi qua nhanh thi bao thoi gian cho`() = runTest {
        api.error = tooMany("request.rate_limited", retryAfter = 12)

        assertEquals(VoiceOutcome.RateLimited(12), interpreter.interpret("cà phê 30k", context))
    }

    @Test
    fun `loi 400 413 500 dung bo doc tren may`() = runTest {
        listOf(400, 413, 500).forEach { status ->
            api.error = ApiException(status = status, code = null, title = null, detail = null)
            assertEquals(VoiceSource.FALLBACK, ask("cà phê 30k", context).source)
        }
    }

    @Test
    fun `luu han muc sau moi lan goi va khong luu cho nguoi dang nhap sau`() = runTest {
        api.result = listOf(aiDraft(30_000))
        ask("cà phê 30k", context)
        assertEquals(12, quotas.observe().first()?.remaining)

        session.state.value = LocalDataState.Ready("b")
        assertNull(quotas.observe().first())

        api.responseMillis = 10_000
        ask("cà phê 30k", context)
        session.state.value = LocalDataState.Ready("c")
        advanceTimeBy(10_000)
        assertNull(quotas.observe().first())
    }

    @Test
    fun `tat AI thi khong hoi han muc`() = runTest {
        settings.enabled = false
        assertNull(quotas.check())
        assertEquals(0, api.quotaCalls)
    }

    private companion object {
        val RESET = Instant.parse("2026-12-02T17:00:00Z")
    }
}
