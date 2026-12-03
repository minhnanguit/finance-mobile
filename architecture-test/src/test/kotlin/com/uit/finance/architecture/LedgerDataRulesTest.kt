package com.uit.finance.architecture

import com.lemonappdev.konsist.api.verify.assertFalse
import kotlin.test.Test

/**
 * Luật dữ liệu sổ thu chi (docs/LEDGER-PLAN.md Phase 4). Bảng ledger nằm chung `FinanceDatabase` với
 * outbox để entity và op được ghi trong **một** transaction, nên phải chặn bằng luật thay vì tách module.
 */
class LedgerDataRulesTest {

    /** Chính các luật này chứa những chuỗi bị cấm (IDE có thể chép chúng ra `bin/`). */
    private val ARCHITECTURE_PACKAGE = "$ROOT.architecture"

    private val ledgerQueries = listOf("accountQueries", "categoryQueries", "ledgerTransactionQueries", "ledgerSearchQueries", "ledgerReportQueries")
    private val ledgerRows = listOf(
        "Account", "Category", "Ledger_transaction", "SelectBalances",
        "SelectFilteredTotals", "SelectMissingSearchText", "SelectCategoryTotals", "SelectMonthlyTotals",
    ).map { "$ROOT.core.database.$it" }

    /**
     * `core/database` là nơi sinh code; chạm bảng ledger ở đó chỉ để sửa dữ liệu trong migration (backfill
     * `search_text`, docs/SEARCH-PLAN.md F8), trước khi DB được công bố cho repository.
     */
    private val DATABASE_PACKAGE = "$ROOT.core.database"

    @Test
    fun `only core-ledger touches the ledger tables`() {
        productionScope.files
            .filter { file ->
                listOf("$ROOT.core.ledger", DATABASE_PACKAGE, ARCHITECTURE_PACKAGE).none { file.packageName.startsWith(it) }
            }
            .assertFalse { file ->
                ledgerQueries.any { file.text.contains(it) } || file.hasImport { it.name in ledgerRows }
            }
    }

    // ADR-006 B8: log và Sentry không bao giờ được thấy số tiền, ghi chú, người nhận, từ khoá tìm kiếm.
    // Bộ lọc giao dịch mang từ khoá, nên cũng không được log (docs/SEARCH-PLAN.md F1, F11).
    @Test
    fun `logs never carry amounts, notes, payees or search terms`() {
        val logCall = Regex("""\b(logger|log|Logger|kermit)\.(v|d|i|w|e|a)\s*(\([^)]*\))?\s*\{[^}]*""")
        // rawText / description / accountHint / balanceAfter: nội dung, số tài khoản, số dư của tin ngân hàng (AUTO-CAPTURE-PLAN S1).
        val sensitive = Regex(
            """\b(note|payee|amount\w*|openingBalance\w*|query|keyword|searchText|search_text|filter|rawText|raw_text|description|accountHint|account_hint|balanceAfter\w*|transcript|spoken|sentence)\b""",
        )
        // Trong core/voice và core/speech, `text` là câu người dùng nói (VOICE-INPUT-PLAN-v3 M8).
        val spokenText = Regex("""\b(text|drafts?)\b(?!\.size)""")
        fun isVoice(packageName: String) = packageName.startsWith("$ROOT.core.voice") || packageName.startsWith("$ROOT.core.speech")
        productionScope.files.filter { !it.packageName.startsWith(ARCHITECTURE_PACKAGE) }.assertFalse { file ->
            logCall.findAll(file.text).any {
                val code = it.value.replace(Regex("""\w+=(?=\$)"""), "") // nhãn trong chuỗi log ("drafts=$…") không phải dữ liệu
                sensitive.containsMatchIn(it.value) || (isVoice(file.packageName) && spokenText.containsMatchIn(code))
            } ||
                file.text.lines().any { it.contains("println(") && sensitive.containsMatchIn(it) }
        }
    }
}
