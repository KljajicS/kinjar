package app.kinjar.ui.add

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.kinjar.R
import app.kinjar.domain.Account
import app.kinjar.domain.Category
import app.kinjar.domain.Currency
import app.kinjar.domain.TransactionSource
import app.kinjar.domain.TransactionType
import app.kinjar.ui.categoryDisplayName
import app.kinjar.ui.categoryIcon
import app.kinjar.ui.conflict.ConflictCheckFailedScreen
import app.kinjar.ui.conflict.ConflictReview
import app.kinjar.ui.conflict.TransactionConflictViewModel
import app.kinjar.ui.formatAmount
import app.kinjar.ui.formatDate
import app.kinjar.ui.monthLocale
import app.kinjar.ui.theme.KinjarDatePickerDialog
import app.kinjar.ui.theme.CaptionStyle
import app.kinjar.ui.theme.FieldBox
import app.kinjar.ui.theme.LocalColors
import app.kinjar.ui.theme.OutlinedBox
import app.kinjar.ui.theme.PrimaryButton
import app.kinjar.ui.theme.RoundIconButton
import app.kinjar.ui.theme.colorOf
import app.kinjar.ui.theme.mono
import app.kinjar.ui.theme.sans
import java.text.DecimalFormatSymbols
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
fun AddScreen(onClose: () -> Unit, vm: AddViewModel = hiltViewModel(), conflicts: TransactionConflictViewModel = hiltViewModel(), onScan: (() -> Unit)? = null) {
    val s by vm.state.collectAsStateWithLifecycle()
    val review by conflicts.review.collectAsStateWithLifecycle()
    var reviewed by rememberSaveable { mutableStateOf(false) }
    var editing by rememberSaveable { mutableStateOf(false) }
    val pending = review.review
    LaunchedEffect(s.saved) { if (s.saved) onClose() }
    BackHandler(enabled = editing && pending == null && !reviewed) { if (!s.saving) editing = false }
    // The form was filled before the decision; once settled here or on another phone, it may show a replaced value.
    LaunchedEffect(pending != null) { if (pending != null) reviewed = true else if (reviewed) onClose() }
    when {
        review.failed && pending == null -> ConflictCheckFailedScreen(conflicts::retry, onClose)
        !review.loaded -> Box(Modifier.fillMaxSize().background(LocalColors.current.bg))
        pending != null -> ConflictReview(review, pending, conflicts, onClose)
        reviewed -> Unit
        s.editing != null && !s.loading && !s.loadFailed && !editing -> TransactionDetails(s, onClose, onEdit = { editing = true })
        else -> AddContent(s, { if (editing) editing = false else onClose() }, vm::setType, vm::setAmount, vm::setCategory, vm::setAccount,
            vm::setToAccount, vm::setDate, vm::setMerchant, vm::skip, vm::save, vm::delete, vm::retryLoad, vm::reload,
            vm::setReceived, vm::useSuggestedReceived, onScan, vm::setRefund, vm::toggleUnlink)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AddContent(
    s: AddState, onClose: () -> Unit, onType: (TransactionType) -> Unit, onAmount: (String) -> Unit,
    onCategory: (String?) -> Unit, onAccount: (String) -> Unit, onToAccount: (String) -> Unit,
    onDate: (LocalDate) -> Unit, onMerchant: (String) -> Unit, onSkip: () -> Unit, onSave: () -> Unit,
    onDelete: () -> Unit = {}, onRetry: () -> Unit = {}, onReload: () -> Unit = {},
    onReceived: (String) -> Unit = {}, onUseSuggested: () -> Unit = {},
    onScan: (() -> Unit)? = null,
    onRefund: (String?, String?) -> Unit, onUnlink: () -> Unit = {},
) {
    val c = LocalColors.current
    val locale = LocalLocale.current.platformLocale
    val separator = DecimalFormatSymbols(locale).decimalSeparator
    val readOnly = s.missing || s.loanLocked || s.loading || s.loadFailed
    val expense = s.type == TransactionType.EXPENSE
    var showPad by rememberSaveable(expense, s.scanned) { mutableStateOf(s.editing == null && !s.scanned && s.bill == null) }
    val pad = expense && !readOnly && showPad && !WindowInsets.isImeVisible
    val shortScreen = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp < 480
    BackHandler(enabled = pad) { showPad = false }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    var focusedAmount by rememberSaveable { mutableStateOf(false) }
    val keyboard = LocalSoftwareKeyboardController.current

    Column(
        Modifier.fillMaxSize().background(c.bg).imePadding().padding(start = 20.dp, top = if (expense) 12.dp else 20.dp, end = 20.dp, bottom = if (expense) 12.dp else 24.dp),
        verticalArrangement = Arrangement.spacedBy(if (expense) 6.dp else 14.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            RoundIconButton(Icons.Default.Close, stringResource(R.string.add_close), { if (!s.saving) onClose() })
            val title = when {
                s.paymentSlip != null -> R.string.scan_ips_review
                s.receipt != null -> R.string.scan_review
                s.bill != null -> R.string.add_bill_title
                s.editing != null && s.typeLocked || readOnly -> R.string.audit_finance_edit_title
                else -> null
            }
            if (title != null) Text(stringResource(title), style = sans(15, FontWeight.Medium), color = c.text)
            else TypeSwitch(s.type, onType, Modifier.padding(horizontal = 6.dp).weight(1f))
            if (onScan != null && s.editing == null && s.bill == null && !s.scanned && s.type != TransactionType.TRANSFER && !s.saving) {
                RoundIconButton(Icons.Outlined.QrCodeScanner, stringResource(R.string.tab_scan), { keyboard?.hide(); onScan() })
            }
        }

        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(if (expense) 6.dp else 14.dp)) {
            if (s.loadFailed) {
                Text(stringResource(R.string.audit_finance_load_failed), style = sans(13), color = c.orange)
                TextButton(onClick = onRetry) { Text(stringResource(R.string.audit_finance_retry)) }
            }
            when {
                s.loading -> CircularProgressIndicator(color = c.primary)
                s.loadFailed -> Unit
                s.missing -> Text(stringResource(R.string.audit_finance_missing), style = sans(15), color = c.orange)
                s.loanLocked -> Text(stringResource(R.string.audit_finance_loan_locked), style = sans(15), color = c.orange)
                else -> Fields(s, locale, separator, onAmount, onCategory, onAccount, onToAccount, onDate, onMerchant, onSkip, onReceived = onReceived, onUseSuggested = onUseSuggested,
                    onRefund = onRefund, onPad = { showPad = it },
                    autoFocus = !focusedAmount && s.editing == null && !s.scanned, onFocused = { focusedAmount = true }) {
                    confirmDelete = true
                }
            }
            if (!s.editing?.allocations.isNullOrEmpty() && !readOnly) {
                TextButton(onClick = onUnlink) {
                    Text(stringResource(if (s.unlink) R.string.entry_relink else R.string.entry_unlink), color = c.primary)
                }
                if (s.unlink) Text(stringResource(R.string.entry_unlink_notice), color = c.orange, style = sans(13))
            }
            if (pad && shortScreen) ExpensePad(s.amount, onAmount)
            if (s.stale && !s.loading) TextButton(onClick = onReload) { Text(stringResource(R.string.audit_edit_reload), color = c.primary) }
        }

        if (!readOnly) {
            val account = s.accounts.firstOrNull { it.id == s.accountId }
            val saveLabel = when {
                s.editing != null -> stringResource(R.string.audit_finance_save_changes)
                account == null || s.type == TransactionType.TRANSFER -> stringResource(s.type.saveLabel())
                s.type == TransactionType.INCOME -> stringResource(R.string.add_save_income_into, account.name)
                else -> stringResource(R.string.add_save_expense_from, account.name)
            }
            if (pad && !shortScreen) ExpensePad(s.amount, onAmount)
            PrimaryButton(saveLabel, enabled = s.canSave, onClick = onSave)
        }
    }

    val editing = s.editing
    if (confirmDelete && editing != null && !readOnly && !s.stale) {
        DeleteDialog(editing.source, s.saving, onDismiss = { confirmDelete = false }) { confirmDelete = false; onDelete() }
    }
}

@Composable
private fun Fields(
    s: AddState, locale: Locale, separator: Char, onAmount: (String) -> Unit,
    onCategory: (String?) -> Unit, onAccount: (String) -> Unit, onToAccount: (String) -> Unit,
    onDate: (LocalDate) -> Unit, onMerchant: (String) -> Unit, onSkip: () -> Unit,
    onRefund: (String?, String?) -> Unit, onPad: (Boolean) -> Unit,
    onReceived: (String) -> Unit, onUseSuggested: () -> Unit, autoFocus: Boolean, onFocused: () -> Unit, onDelete: () -> Unit,
) {
    val c = LocalColors.current
    val expense = s.type == TransactionType.EXPENSE
    val focus = LocalFocusManager.current
    if (expense) {
        val raw = s.amount.text
        val transformed = AmountVisualTransformation(locale).filter(androidx.compose.ui.text.AnnotatedString(raw))
        val display = if (raw.isEmpty()) "0${separator}00" else transformed.text.text.take(transformed.offsetMapping.originalToTransformed(raw.length))
        val amountLabel = stringResource(R.string.recurring_amount)
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).semantics { contentDescription = amountLabel }
            .clickable { focus.clearFocus(); onPad(true) }, verticalAlignment = Alignment.CenterVertically) {
            Text(display, modifier = Modifier.weight(1f), textAlign = TextAlign.End,
                style = mono(when { display.length > 12 -> 24; display.length > 8 -> 32; else -> 48 }, FontWeight.SemiBold, (-0.03).em),
                color = if (raw.isEmpty()) c.muted else c.text)
            Text(s.currency.name, style = sans(18, FontWeight.Medium), color = c.muted, modifier = Modifier.padding(start = 8.dp))
        }
    } else TransactionAmountField(s.amount.text, s.currency.name, onAmount, autoFocus, onFocused)

    Column(Modifier.fillMaxWidth()) {
        if (s.type == TransactionType.TRANSFER) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AccountBox(stringResource(R.string.add_account), s.accounts, s.accountId, onAccount, Modifier.weight(1f), s.balances)
                AccountBox(stringResource(R.string.add_to_account), s.accounts.filter { it.id != s.accountId }, s.toAccountId, onToAccount, Modifier.weight(1f), s.balances)
            }
            if (s.crossCurrency) ReceivedField(s, locale, separator, onReceived, onUseSuggested)
        } else {
            QuickAccounts(s, onAccount)
        }
    }
    if (expense) {
        Column { ExpenseCategories(s, onCategory) }
        ExpenseOptions(s, onDate, onRefund)
    } else if (s.type.categoryKind != null) {
        androidx.compose.material3.HorizontalDivider(Modifier.padding(top = 4.dp), color = c.border)
        if (s.editing == null) Text(stringResource(R.string.scan_category), style = sans(12), color = c.muted)
        if (s.editing != null) CategoryBox(s.pickableCategories, s.allCategories, s.categoryId, onCategory)
        else CategoryGrid(s.pickableCategories, s.categoryId, onCategory)
    }
    if (!expense) DateBox(s.date, onDate, Modifier.fillMaxWidth(), enabled = s.bill == null)
    if (s.invalidRefundDate) Text(stringResource(if (s.hasRepayments) R.string.refund_purchase_date else R.string.refund_date), style = sans(13), color = c.orange)
    else if (s.billInFuture) Text(stringResource(R.string.audit_finance_bill_future), style = sans(13), color = c.orange)
    else if (s.date > s.today) Text(stringResource(R.string.audit_finance_future_date), style = sans(13), color = c.muted)
    s.error?.let { Text(stringResource(it), style = sans(13), color = c.orange) }
    s.saveError?.let { Text(stringResource(it), style = sans(13), color = c.orange) }
    if (s.rsdOnly && s.accounts.none { it.id == s.accountId && it.currency == Currency.RSD }) {
        Text(stringResource(R.string.scan_rsd_account), style = sans(13), color = c.orange)
    } else if (s.accounts.none { it.id == s.accountId && it.currency == s.currency } ||
        s.type == TransactionType.TRANSFER && s.toAccountId != null && s.accounts.none { it.id == s.toAccountId }) {
        Text(stringResource(R.string.add_account_unavailable), style = sans(13), color = c.orange)
    }
    if (s.type.categoryKind != null && s.categoryId != null && s.pickableCategories.none { it.id == s.categoryId }) {
        Text(stringResource(R.string.scan_category_changed), style = sans(13), color = c.orange)
    }

    var showMerchant by rememberSaveable { mutableStateOf(false) }
    if (expense && s.merchant.isEmpty() && !showMerchant && !s.scanned) {
        TextButton(onClick = { showMerchant = true; onPad(false) }, modifier = Modifier.height(36.dp), contentPadding = PaddingValues(0.dp)) {
            Text("＋  " + stringResource(R.string.add_merchant), style = sans(13), color = c.muted)
        }
    } else {
        val requester = remember { FocusRequester() }
        FieldBox(stringResource(R.string.add_merchant), s.merchant, onMerchant,
            Modifier.focusRequester(requester).onFocusChanged { if (it.hasFocus) onPad(false) })
        LaunchedEffect(showMerchant) { if (showMerchant) requester.requestFocus() }
    }
    if (s.scanned && s.merchant.isBlank()) Text(stringResource(R.string.scan_merchant_missing), style = sans(13), color = c.orange)
    s.paymentSlip?.let { slip ->
        Text(stringResource(R.string.scan_ips_record), style = sans(13), color = c.muted)
        if (slip.note.isNotBlank()) Text(slip.note, style = sans(13), color = c.text)
    }
    (s.receipt ?: s.savedReceipt)?.let { receipt ->
        Text(stringResource(R.string.scan_original, formatAmount(receipt.total, locale = locale), receipt.items.size), style = sans(12), color = c.muted)
    }
    s.savedReceipt?.let { app.kinjar.ui.scan.ReceiptDetails(it) }
    if (s.bill != null) {
        app.kinjar.ui.theme.DangerLink(stringResource(R.string.add_skip_bill), onClick = onSkip)
    }
    if (s.hasRepayments) {
        Text(stringResource(R.string.entry_locked), color = c.muted, style = sans(13))
    } else if (s.editing != null) {
        app.kinjar.ui.theme.DangerLink(stringResource(if (s.editing.source == TransactionSource.RECEIPT) R.string.receipt_delete else R.string.audit_finance_delete),
            enabled = !s.saving && !s.stale, onClick = onDelete)
    }
}

@Composable
internal fun TransactionAmountField(
    amount: String,
    currency: String,
    onAmount: (String) -> Unit,
    autoFocus: Boolean = false,
    onFocused: () -> Unit = {},
) {
    val c = LocalColors.current
    val locale = LocalLocale.current.platformLocale
    val separator = DecimalFormatSymbols(locale).decimalSeparator
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val transformation = remember(locale) { AmountVisualTransformation(locale) }
    val amountLength = transformation.filter(androidx.compose.ui.text.AnnotatedString(amount)).text.length
    LaunchedEffect(autoFocus) {
        if (autoFocus) { focus.requestFocus(); keyboard?.show(); onFocused() }
    }
    Row(
        Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 4.dp),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val amountLabel = stringResource(R.string.recurring_amount)
        BasicTextField(
            value = amount,
            onValueChange = onAmount,
            visualTransformation = transformation,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { keyboard?.hide(); focusManager.clearFocus() }),
            singleLine = true,
            textStyle = mono(when { amountLength > 15 -> 24; amountLength > 9 -> 32; else -> 48 }, FontWeight.SemiBold, (-0.03).em)
                .copy(color = c.text, textAlign = TextAlign.End),
            cursorBrush = SolidColor(c.primary),
            modifier = Modifier.weight(1f).focusRequester(focus).semantics { contentDescription = amountLabel },
            decorationBox = { field ->
                Box(contentAlignment = Alignment.CenterEnd) {
                    if (amount.isEmpty()) Text("0${separator}00", style = mono(48, FontWeight.SemiBold, (-0.03).em), color = c.muted)
                    field()
                }
            },
        )
        if (currency.isNotEmpty()) Text(currency, style = sans(18, FontWeight.Medium), color = c.muted, modifier = Modifier.padding(bottom = 8.dp))
    }
}

/** The suggestion is shown in place until the user types; '.' is stored and the locale separator is shown. */
@Composable
private fun ReceivedField(s: AddState, locale: Locale, separator: Char, onReceived: (String) -> Unit, onUseSuggested: () -> Unit) {
    val c = LocalColors.current
    val target = s.toCurrency ?: return
    val suggestion = s.suggestion
    val text = if (s.receivedManual) s.receivedText else suggestion?.money?.amount?.toPlainString().orEmpty()
    FieldBox(stringResource(R.string.transfer_received, target.name), text.replace('.', separator), { onReceived(it.replace(separator, '.')) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
    val source = when (s.receivedSource) {
        ReceivedSource.NBS -> stringResource(R.string.transfer_received_nbs, formatDate(requireNotNull(suggestion?.nbsDate), locale))
        ReceivedSource.OVERRIDE -> stringResource(R.string.transfer_received_override)
        ReceivedSource.MANUAL -> stringResource(R.string.transfer_received_manual)
        ReceivedSource.SAVED -> stringResource(R.string.transfer_received_saved)
        ReceivedSource.MISSING -> stringResource(R.string.transfer_received_missing)
        null -> null
    }
    val invalid = s.receivedManual && s.receivedText.isNotBlank() && s.received == null
    if (invalid) Text(stringResource(R.string.transfer_received_invalid), style = sans(13), color = c.orange)
    else source?.let { Text(it, style = sans(13), color = if (s.receivedSource == ReceivedSource.MISSING) c.orange else c.muted) }
    if (s.receivedReset) Text(stringResource(R.string.transfer_received_reset), style = sans(13), color = c.orange)
    if (s.receivedManual && suggestion != null) {
        TextButton(onClick = onUseSuggested) {
            Text(stringResource(R.string.transfer_received_use_suggested) + " (${formatAmount(suggestion.money, locale = locale)} ${target.name})", color = c.primary)
        }
    }
}

@Composable
private fun DeleteDialog(source: TransactionSource, busy: Boolean, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    val c = LocalColors.current
    if (source == TransactionSource.RECEIPT) {
        AlertDialog(
            onDismissRequest = { if (!busy) onDismiss() },
            containerColor = c.bg,
            icon = { Icon(Icons.Default.Warning, contentDescription = null, tint = c.orange) },
            title = { Text(stringResource(R.string.receipt_delete_title), style = sans(18, FontWeight.SemiBold), color = c.text) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(stringResource(R.string.receipt_warning), style = sans(16, FontWeight.SemiBold), color = c.orange)
                    Text(stringResource(R.string.audit_finance_delete_receipt), style = sans(14), color = c.text)
                }
            },
            confirmButton = { TextButton(onClick = onConfirm, enabled = !busy) { Text(stringResource(R.string.receipt_delete), color = if (busy) c.muted else c.orange) } },
            dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text(stringResource(R.string.receipt_keep), color = c.text) } },
        )
        return
    }
    val body = listOfNotNull(
        stringResource(R.string.audit_finance_delete_body),
        when (source) {
            TransactionSource.RECURRING -> stringResource(R.string.audit_finance_delete_bill)
            TransactionSource.RECEIPT -> stringResource(R.string.audit_finance_delete_receipt)
            TransactionSource.MANUAL -> null
        },
    ).joinToString("\n\n")
    app.kinjar.ui.theme.ConfirmDialog(stringResource(R.string.audit_finance_delete_title),
        stringResource(R.string.audit_finance_delete), busy, onConfirm, onDismiss) {
        Text(body, style = sans(14), color = c.text)
    }
}

@Composable
internal fun TypeSwitch(selected: TransactionType?, onSelect: (TransactionType) -> Unit, modifier: Modifier) {
    val c = LocalColors.current
    Row(modifier.widthIn(max = 270.dp).background(c.surface2, RoundedCornerShape(14.dp)).padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        listOf(TransactionType.EXPENSE, TransactionType.INCOME, TransactionType.TRANSFER).forEach { t ->
            val active = t == selected
            Box(
                Modifier.weight(1f).heightIn(min = 36.dp)
                    .background(if (active) (if (c.dark) c.track else c.bg) else androidx.compose.ui.graphics.Color.Transparent, RoundedCornerShape(10.dp))
                    .selectable(selected = active, role = Role.Tab) { onSelect(t) }
                    .padding(horizontal = 4.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    stringResource(t.label()), style = sans(14, FontWeight.Medium), color = if (active) c.text else c.muted,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun CategoryBox(categories: List<Category>, known: List<Category>, selectedId: String?, onSelect: (String?) -> Unit) {
    val c = LocalColors.current
    var open by remember { mutableStateOf(false) }
    val selected = categories.firstOrNull { it.id == selectedId }
    val retired = known.firstOrNull { it.id == selectedId }.takeIf { selected == null }
    val label = stringResource(R.string.scan_category)
    val value = selected?.let { categoryDisplayName(it.id, it.name) }
        // A retired or other-kind category keeps its name so the stored choice stays recognizable until replaced.
        ?: retired?.let { categoryDisplayName(it.id, it.name) + " · " + stringResource(R.string.scan_category_changed) }
        ?: stringResource(if (selectedId == null) R.string.loan_uncategorized else R.string.scan_category_changed)
    Box(Modifier.fillMaxWidth()) {
        OutlinedBox(Modifier.fillMaxWidth().semantics(mergeDescendants = true) { contentDescription = "$label, $value" },
            radius = 14, padding = PaddingValues(horizontal = 14.dp, vertical = 8.dp), onClick = { open = true }) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(label, style = CaptionStyle, color = c.muted)
                    Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        selected?.let { Icon(categoryIcon(it.icon, it.id, it.kind), contentDescription = null, tint = colorOf(it.color), modifier = Modifier.size(18.dp)) }
                        Text(value, style = sans(14, FontWeight.Medium), color = c.text)
                    }
                }
                Icon(Icons.Default.KeyboardArrowDown, contentDescription = null, tint = c.muted)
            }
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text(stringResource(R.string.loan_uncategorized), style = sans(14)) }, onClick = { onSelect(null); open = false })
            categories.forEach { category ->
                DropdownMenuItem(text = { Text(categoryDisplayName(category.id, category.name), style = sans(14)) }, onClick = { onSelect(category.id); open = false },
                    leadingIcon = { Icon(categoryIcon(category.icon, category.id, category.kind), contentDescription = null, tint = colorOf(category.color)) })
            }
        }
    }
}

@Composable
internal fun CategoryGrid(categories: List<Category>, selectedId: String?, onSelect: (String?) -> Unit) {
    if (categories.isEmpty()) return
    val c = LocalColors.current
    val rows = (categories.size + 3) / 4
    LazyVerticalGrid(
        columns = GridCells.Fixed(4),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        userScrollEnabled = false,
        modifier = Modifier.height((rows * 62 + (rows - 1) * 8).dp),
    ) {
        items(categories, key = { it.id }) { cat ->
            val label = categoryDisplayName(cat.id, cat.name)
            OutlinedBox(Modifier.height(62.dp), radius = 14, padding = PaddingValues(0.dp), selected = selectedId == cat.id, onClick = { onSelect(cat.id) }) {
                Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Icon(categoryIcon(cat.icon, cat.id, cat.kind), contentDescription = null, tint = colorOf(cat.color), modifier = Modifier.size(20.dp))
                    Spacer(Modifier.size(4.dp))
                    Text(label, style = sans(12, FontWeight.Medium), color = c.text, maxLines = 1)
                }
            }
        }
    }
}

@Composable
fun AccountBox(label: String, accounts: List<Account>, selectedId: String?, onSelect: (String) -> Unit, modifier: Modifier,
    balances: Map<String, app.kinjar.domain.Money> = emptyMap(), selectedAccount: Account? = null,
) {
    val c = LocalColors.current
    var open by remember { mutableStateOf(false) }
    val selected = selectedAccount ?: accounts.firstOrNull { it.id == selectedId }
    val value = selected?.let { "${it.name} · ${it.currency}" } ?: stringResource(R.string.add_choose_account)
    Box(modifier) {
        OutlinedBox(
            Modifier.fillMaxWidth().semantics(mergeDescendants = true) { contentDescription = "$label, $value" },
            radius = 14, padding = PaddingValues(horizontal = 14.dp, vertical = 8.dp), onClick = { open = true },
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                selected?.let { app.kinjar.ui.AccountBadge(it.id); Spacer(Modifier.size(10.dp)) }
                Column(Modifier.weight(1f)) {
                    Text(label, style = CaptionStyle, color = c.muted)
                    Text(value, style = sans(14, FontWeight.Medium), color = c.text, modifier = Modifier.padding(top = 2.dp))
                }
                Icon(Icons.Default.KeyboardArrowDown, contentDescription = null, tint = c.muted)
            }
        }
        if (open) AccountPicker(accounts, selectedId, balances, onSelect) { open = false }
    }
}

@Composable
fun DateBox(date: LocalDate, onPick: (LocalDate) -> Unit, modifier: Modifier, label: String = stringResource(R.string.add_date), enabled: Boolean = true) {
    val c = LocalColors.current
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    val locale = monthLocale(LocalLocale.current.platformLocale)
    val today = LocalDate.now()
    val formatted = date.format(DateTimeFormatter.ofPattern("d MMM", locale))
    val value = when (date) {
        today -> stringResource(R.string.home_today) + ", " + formatted
        today.minusDays(1) -> stringResource(R.string.home_yesterday) + ", " + formatted
        else -> date.format(DateTimeFormatter.ofPattern("d MMM yyyy", locale))
    }
    var open by remember { mutableStateOf(false) }

    OutlinedBox(
        modifier.semantics(mergeDescendants = true) { contentDescription = "$label, $value" },
        radius = 14, padding = PaddingValues(horizontal = 14.dp, vertical = 8.dp), onClick = if (enabled) ({ keyboard?.hide(); focus.clearFocus(); open = true }) else null,
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(Icons.Outlined.CalendarMonth, null, tint = c.muted, modifier = Modifier.size(22.dp))
            Column(Modifier.weight(1f)) {
                Text(label, style = CaptionStyle, color = c.muted)
                Text(value, style = sans(14, FontWeight.Medium), color = c.text, modifier = Modifier.padding(top = 2.dp))
            }
            if (enabled) Icon(Icons.Outlined.ChevronRight, null, tint = c.muted, modifier = Modifier.size(20.dp))
        }
    }

    if (open) KinjarDatePickerDialog(date, onDismiss = { open = false }, onPick = { onPick(it); open = false })
}

private fun TransactionType.label() = when (this) {
    TransactionType.EXPENSE -> R.string.add_expense
    TransactionType.INCOME -> R.string.add_income
    TransactionType.TRANSFER -> R.string.add_transfer
    TransactionType.LOAN_RECEIPT -> R.string.loan_received
}

private fun TransactionType.saveLabel() = when (this) {
    TransactionType.EXPENSE -> R.string.add_save_expense
    TransactionType.INCOME -> R.string.add_save_income
    TransactionType.TRANSFER -> R.string.add_save_transfer
    TransactionType.LOAN_RECEIPT -> R.string.loan_received
}
