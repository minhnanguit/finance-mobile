package com.uit.finance.core.voice

import com.uit.finance.core.common.money.Money
import com.uit.finance.core.ledger.domain.model.Account
import com.uit.finance.core.ledger.domain.model.AccountType
import com.uit.finance.core.ledger.domain.model.Category
import com.uit.finance.core.ledger.domain.model.CategoryKind
import com.uit.finance.core.voice.domain.LocalVoiceParser
import com.uit.finance.core.voice.domain.VoiceContext
import com.uit.finance.core.voice.domain.VoiceDraft
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Bộ câu mẫu dùng chung với `make assistant-eval` của backend (bản copy của
 * `src/test/resources/assistant/voice-sentences.json`). Bộ đọc trên máy phải đúng từ 85% (VOICE-INPUT-PLAN-v3 Phase 3).
 */
class VoiceSentencesTest {

    @Test
    fun `bộ đọc trên máy đúng từ 85 phần trăm bộ câu mẫu`() {
        val suite = Json.parseToJsonElement(javaClass.getResource("/voice-sentences.json")!!.readText()).jsonObject
        fun list(key: String) = suite.getValue(key).jsonArray.map { it.jsonObject }
        fun JsonObject.text(key: String) = getValue(key).jsonPrimitive.content
        val context = VoiceContext(
            today = LocalDate.parse(suite.text("today")),
            timeZone = null,
            categories = list("categories").map {
                Category(it.text("id"), CategoryKind.valueOf(it.text("kind")), it.text("name"), null, null, null, it.text("id"), false)
            },
            accounts = list("accounts").mapIndexed { index, it ->
                Account(it.text("id"), it.text("name"), AccountType.CASH, Money(0, it.text("currency")), index, false)
            },
            defaultAccountId = suite.text("defaultAccountId"),
        )
        val sentences = list("sentences")
        val wrong = sentences.mapNotNull { sentence ->
            val drafts = LocalVoiceParser.parse(sentence.text("text"), context)
            problems(sentence.getValue("expected").jsonArray, drafts).takeIf { it.isNotEmpty() }?.let { sentence.text("text") to it }
        }
        println("Đúng ${sentences.size - wrong.size}/${sentences.size}")
        wrong.forEach { (text, why) -> println("SAI $text  $why") }
        assertTrue((sentences.size - wrong.size) * 100 >= sentences.size * 85, wrong.joinToString("\n"))
    }

    private fun problems(expected: JsonArray, drafts: List<VoiceDraft>): List<String> = buildList {
        // Bộ đọc trên máy luôn trả một bản nháp, kể cả khi không đọc được gì: coi như rỗng.
        val meaningful = drafts.filter { it.amountMinor != null || it.categoryId != null }
        if (expected.size != meaningful.size) add("số khoản ${meaningful.size} thay vì ${expected.size}")
        expected.zip(meaningful).forEach { (want, draft) ->
            want.jsonObject.forEach { (field, value) ->
                val got = when (field) {
                    "type" -> draft.type
                    "amountMinor" -> draft.amountMinor
                    "currency" -> draft.currency.takeIf { draft.amountMinor != null }
                    "categoryId" -> draft.categoryId
                    "accountId" -> draft.accountId
                    "occurredOn" -> draft.occurredOn
                    "feeMinor" -> draft.feeMinor
                    "counterAccountId" -> draft.counterAccountId
                    else -> error(field)
                }?.toString()
                val expectedText = if (value is JsonNull) null else (value as JsonPrimitive).content
                if (got != expectedText) add("$field: cần $expectedText, được $got")
            }
        }
    }
}
