package com.uit.finance.feature.transactions.presentation.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.uit.finance.core.designsystem.component.FinanceTextField
import com.uit.finance.core.designsystem.component.PrimaryButton
import com.uit.finance.core.designsystem.component.SecondaryButton
import com.uit.finance.core.designsystem.icon.FinanceIcons
import com.uit.finance.core.designsystem.theme.FinanceTheme
import com.uit.finance.core.voice.domain.VoiceConsent

/** Bảng nhập bằng giọng nói (VOICE-INPUT-PLAN 1.1): đồng ý → nghe → đang hiểu; lỗi hay muốn gõ thì sang ô chữ. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun VoiceSheet(sheet: VoiceSheetUi, onIntent: (TransactionEditorIntent) -> Unit) {
    val spacing = FinanceTheme.spacing
    ModalBottomSheet(
        onDismissRequest = { onIntent(TransactionEditorIntent.VoiceDismissed) },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = spacing.lg, vertical = spacing.sm),
            verticalArrangement = Arrangement.spacedBy(spacing.md),
        ) {
            when (sheet.phase) {
                VoicePhase.Consent -> Consent(onIntent)
                VoicePhase.Listening -> Listening(sheet, onIntent)
                VoicePhase.CheckingQuota -> Working("Đang chuẩn bị…")
                VoicePhase.Thinking -> Thinking(sheet)
                VoicePhase.QuotaBlocked -> QuotaBlocked(sheet, onIntent)
                VoicePhase.RateLimited -> RateLimited(sheet, onIntent)
                VoicePhase.Typing -> Typing(sheet, onIntent)
                VoicePhase.Error -> Failure(sheet, onIntent)
            }
        }
    }
}

@Composable
private fun Title(text: String) {
    Text(text, style = MaterialTheme.typography.titleLarge)
}

@Composable
private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Consent(onIntent: (TransactionEditorIntent) -> Unit) {
    Title("Nhập bằng giọng nói")
    Hint("Nói một câu như \"ăn phở 45 nghìn\", app điền sẵn form để bạn kiểm tra rồi lưu.")
    Hint(VoiceConsent.TEXT)
    Hint("Chọn \"Chỉ dùng trên máy\" thì app vẫn hiểu câu đơn giản mà không gửi gì lên mạng. Đổi lại được trong Cá nhân.")
    PrimaryButton(text = "Đồng ý dùng AI", onClick = { onIntent(TransactionEditorIntent.VoiceConsentAnswered(accept = true)) })
    SecondaryButton(text = "Chỉ dùng trên máy", onClick = { onIntent(TransactionEditorIntent.VoiceConsentAnswered(accept = false)) })
}

@Composable
private fun Listening(sheet: VoiceSheetUi, onIntent: (TransactionEditorIntent) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(FinanceTheme.spacing.sm)) {
        Icon(FinanceIcons.Mic, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Title("Đang nghe…")
    }
    sheet.quotaLabel?.let { Hint(it) }
    Text(
        text = sheet.transcript.ifBlank { "Nói khoản chi hoặc thu, ví dụ \"đổ xăng 50k hôm qua\"" },
        style = MaterialTheme.typography.bodyLarge,
        color = if (sheet.transcript.isBlank()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
    )
    PrimaryButton(text = "Xong", onClick = { onIntent(TransactionEditorIntent.VoiceStopClicked) })
    SecondaryButton(text = "Gõ thay", icon = FinanceIcons.Edit, onClick = { onIntent(TransactionEditorIntent.VoiceTypeInsteadClicked) })
}

@Composable
private fun QuotaBlocked(sheet: VoiceSheetUi, onIntent: (TransactionEditorIntent) -> Unit) {
    Title("Hết lượt giọng nói hôm nay")
    sheet.message?.let { Hint(it.resolve()) }
    PrimaryButton(text = "Đóng", onClick = { onIntent(TransactionEditorIntent.VoiceDismissed) })
}

@Composable
private fun RateLimited(sheet: VoiceSheetUi, onIntent: (TransactionEditorIntent) -> Unit) {
    Title("Bạn thao tác hơi nhanh")
    Hint(if (sheet.retryInSeconds > 0) "Thử lại sau ${sheet.retryInSeconds} giây." else "Bạn có thể thử lại.")
    PrimaryButton(
        text = "Thử lại",
        enabled = sheet.retryInSeconds == 0L,
        onClick = { onIntent(TransactionEditorIntent.VoiceRetryClicked) },
    )
    SecondaryButton(text = "Đóng", onClick = { onIntent(TransactionEditorIntent.VoiceDismissed) })
}

@Composable
private fun Thinking(sheet: VoiceSheetUi) {
    Working("Đang hiểu câu…")
    Text("\u201C${sheet.transcript}\u201D", style = MaterialTheme.typography.bodyLarge)
}

@Composable
private fun Working(title: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(FinanceTheme.spacing.sm)) {
        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
        Title(title)
    }
}

@Composable
private fun Typing(sheet: VoiceSheetUi, onIntent: (TransactionEditorIntent) -> Unit) {
    Title("Gõ câu thay cho nói")
    sheet.quotaLabel?.let { Hint(it) }
    sheet.message?.let { Hint(it.resolve()) }
    FinanceTextField(
        value = sheet.transcript,
        onValueChange = { onIntent(TransactionEditorIntent.VoiceTextChanged(it)) },
        label = "Ví dụ: cà phê 35k, lương 15 triệu",
        singleLine = false,
        imeAction = ImeAction.Done,
    )
    PrimaryButton(
        text = "Điền",
        enabled = sheet.transcript.isNotBlank(),
        onClick = { onIntent(TransactionEditorIntent.VoiceTextSubmitted) },
    )
    SecondaryButton(text = "Nói lại", icon = FinanceIcons.Mic, onClick = { onIntent(TransactionEditorIntent.VoiceRetryClicked) })
}

@Composable
private fun Failure(sheet: VoiceSheetUi, onIntent: (TransactionEditorIntent) -> Unit) {
    Title("Chưa nghe được")
    sheet.message?.let { Hint(it.resolve()) }
    if (sheet.canOpenSettings) {
        PrimaryButton(text = "Mở cài đặt", onClick = { onIntent(TransactionEditorIntent.VoiceOpenSettingsClicked) })
    } else {
        PrimaryButton(text = "Thử lại", onClick = { onIntent(TransactionEditorIntent.VoiceRetryClicked) })
    }
    SecondaryButton(text = "Gõ thay", icon = FinanceIcons.Edit, onClick = { onIntent(TransactionEditorIntent.VoiceTypeInsteadClicked) })
}
