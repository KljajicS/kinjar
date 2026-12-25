package app.kinjar.ui.refund

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.kinjar.R
import app.kinjar.domain.Money
import app.kinjar.domain.Transaction
import app.kinjar.ui.add.AccountBox
import app.kinjar.ui.add.AmountInput
import app.kinjar.ui.add.DateBox
import app.kinjar.ui.add.ExpensePad
import app.kinjar.ui.categoryDisplayName
import app.kinjar.ui.formatAmount
import app.kinjar.ui.formatDate
import app.kinjar.ui.theme.*
import java.time.LocalDate

@Composable
private fun Money.label() = formatAmount(this, locale = LocalLocale.current.platformLocale) + " " + currency.name

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RefundSheet(onDismiss: () -> Unit, expenseId: String? = null, vm: RefundViewModel = hiltViewModel()) {
    val data by vm.data.collectAsStateWithLifecycle()
    val write by vm.write.collectAsStateWithLifecycle()
    val failed by vm.loadFailed.collectAsStateWithLifecycle()
    val busy by rememberUpdatedState(write == RefundWrite.SAVING)
    val c = LocalColors.current
    var selected by rememberSaveable { mutableStateOf(expenseId) }
    LaunchedEffect(write) {
        if (write == RefundWrite.DONE) {
            vm.write.value = RefundWrite.READY
            onDismiss()
        }
    }
    ModalBottomSheet(
        onDismissRequest = { if (!busy) { vm.write.value = RefundWrite.READY; onDismiss() } },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true, confirmValueChange = { it != SheetValue.Hidden || !busy }),
        containerColor = c.bg,
    ) {
        val d = data
        val group = d?.groups?.find { g -> g.claims.any { it.expense.id == selected } }
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            when {
                failed -> Text(stringResource(R.string.audit_finance_load_failed), color = c.red)
                d == null -> CircularProgressIndicator(color = c.primary)
                group == null && selected == null && d.groups.isNotEmpty() -> {
                    Text(stringResource(R.string.refund_open), style = SectionStyle, color = c.text)
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(d.payers, key = { it.payer.lowercase() }) { payer ->
                            PayerCard(payer) { selected = it.claims.first().expense.id }
                        }
                    }
                }
                group == null -> Text(stringResource(R.string.refund_empty), color = c.muted)
                else -> key(selected) {
                    RefundForm(d, group, expenseId, write,
                        onBack = { selected = null; vm.write.value = RefundWrite.READY }, save = vm::save)
                }
            }
        }
    }
}

@Composable
private fun PayerCard(refund: PayerRefund, onSelect: (RefundGroup) -> Unit) {
    val c = LocalColors.current
    var expanded by rememberSaveable { mutableStateOf(false) }
    OutlinedBox(Modifier.fillMaxWidth(), onClick = {
        val single = refund.groups.singleOrNull()
        if (single != null) onSelect(single) else expanded = !expanded
    }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(refund.payer, style = BodyStyle, color = c.text)
                Text(stringResource(R.string.refund_count, refund.count), style = CaptionStyle, color = c.muted)
            }
            Column(horizontalAlignment = Alignment.End) {
                val eur = refund.totals.estimateEur
                if (eur != null) {
                    Text(eur.label(), style = mono(15), color = c.primary)
                    Text("≈ " + refund.totals.amounts.single().label(), style = mono(14), color = c.muted)
                } else {
                    refund.totals.amounts.forEach { Text(it.label(), style = mono(15), color = c.primary) }
                }
            }
            Text(if (expanded) "⌄" else "›", Modifier.padding(start = 12.dp), color = c.primary)
        }
        if (expanded && refund.groups.size > 1) {
            HorizontalDivider(Modifier.padding(vertical = 8.dp), color = c.border)
            Text(stringResource(R.string.refund_currency), style = CaptionStyle, color = c.muted)
            refund.groups.forEach { group ->
                TextButton(onClick = { onSelect(group) }, modifier = Modifier.fillMaxWidth()) {
                    Text(group.total.label(), style = mono(15), color = c.primary)
                }
            }
        }
    }
}

@Composable
private fun RefundForm(
    data: RefundData, group: RefundGroup, expenseId: String?, write: RefundWrite, onBack: () -> Unit,
    save: (RefundGroup, Money, String, LocalDate, Transaction?) -> Unit,
) {
    val c = LocalColors.current
    val locale = LocalLocale.current.platformLocale
    val snapshot = data.snapshot
    val accounts = snapshot.activeAccounts.filter { it.currency == group.currency }
    var selected by rememberSaveable { mutableStateOf(ArrayList(group.claims.map { it.expense.id }.filter { expenseId == null || it == expenseId }.take(200))) }
    val subset = group.copy(claims = group.claims.filter { it.expense.id in selected })
    val original = subset.claims.lastOrNull()?.expense?.accountId
    var account by rememberSaveable { mutableStateOf(accounts.find { it.id == original }?.id ?: accounts.firstOrNull()?.id) }
    var day by rememberSaveable { mutableStateOf(snapshot.day.toEpochDay()) }
    var text by rememberSaveable { mutableStateOf<String?>(null) }
    var typing by rememberSaveable { mutableStateOf(false) }
    var picking by rememberSaveable { mutableStateOf(false) }
    var linkedId by rememberSaveable { mutableStateOf<String?>(null) }
    val scroll = rememberScrollState()
    // Keep the draft, including the linked deposit, alive while replacing all interactive controls.
    if (write == RefundWrite.SAVING || write == RefundWrite.DONE) {
        CircularProgressIndicator(color = c.primary)
        return
    }
    val incomes = remember(snapshot, data.linkedTransactions, subset) {
        subset.linkCandidates(snapshot.transactions, snapshot.day, accounts.mapTo(hashSetOf()) { it.id }, data.linkedTransactions)
    }
    val linked = incomes.find { it.id == linkedId }
    val max = linked?.money?.takeIf { it.amount < subset.total.amount } ?: subset.total
    val raw = text ?: max.amount.stripTrailingZeros().toPlainString()
    val amount = subset.repayment(text, max)
    val parts = amount?.let { subset.allocate(it) }.orEmpty()
    val date = linked?.date ?: LocalDate.ofEpochDay(day)
    val validDate = date <= snapshot.day && subset.claims.none { it.expense.id in parts && it.expense.date > date }
    val destination = linked?.accountId ?: account
    val canSave = amount != null && validDate && (linkedId == null || linked != null) && accounts.any { it.id == destination }
    if (picking) {
        TextButton(onClick = { picking = false }) { Text("‹  " + group.payer) }
        Text(stringResource(R.string.refund_link), color = c.text, style = SectionStyle)
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(incomes, key = { it.id }) { t ->
                OutlinedBox(Modifier.fillMaxWidth(), onClick = { linkedId = t.id; picking = false }) {
                    Text(t.merchant.ifBlank { t.note }.ifBlank { stringResource(R.string.add_income) }, color = c.text)
                    Text(listOf(t.money.label(), accounts.first { it.id == t.accountId }.name, formatDate(t.date, locale)).joinToString(" · "),
                        style = LabelStyle, color = c.muted)
                }
            }
        }
        return
    }
    Column(Modifier.verticalScroll(scroll), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (expenseId == null) TextButton(onClick = onBack) { Text("‹  " + stringResource(R.string.refund_all)) }
            Text(group.payer, Modifier.weight(1f), style = SectionStyle, color = c.text)
            Text(subset.total.label(), style = mono(16), color = c.primary)
        }
        OutlinedBox(Modifier.fillMaxWidth(), radius = 14, padding = PaddingValues(14.dp), onClick = {
            if (!typing) { typing = true; text = "" }
        }) {
            Text(stringResource(R.string.refund_received), style = CaptionStyle, color = c.muted)
            Text(if (typing) raw.replace('.', java.text.DecimalFormatSymbols(locale).decimalSeparator) + " " + group.currency.name
                else amount?.label() ?: "—", style = mono(23), color = c.text)
        }
        if (typing) {
            ExpensePad(AmountInput(raw)) { text = it }
            if (amount == null && raw.isNotEmpty()) Text(stringResource(R.string.refund_max, max.label()), color = c.orange)
            Row {
                TextButton(onClick = { text = null; typing = false }) { Text(stringResource(R.string.refund_reset)) }
                Spacer(Modifier.weight(1f))
                TextButton(enabled = amount != null, onClick = { typing = false }) { Text(stringResource(R.string.refund_apply)) }
            }
        } else {
            if (linkedId == null) {
                AccountBox(stringResource(R.string.refund_to), accounts, account, { account = it }, Modifier.fillMaxWidth(), snapshot.home.balances)
                DateBox(LocalDate.ofEpochDay(day), { day = it.toEpochDay() }, Modifier.fillMaxWidth())
                if (incomes.isNotEmpty()) TextButton(onClick = { picking = true }) { Text(stringResource(R.string.refund_link)) }
            } else {
                Text(linked?.let { listOf(it.merchant, it.money.label(), formatDate(it.date, locale)).filter(String::isNotBlank).joinToString(" · ") }
                    ?: stringResource(R.string.audit_edit_stale), color = c.text)
                TextButton(onClick = { linkedId = null }) { Text(stringResource(R.string.refund_new)) }
            }
            if (amount == null && text != null) Text(stringResource(R.string.refund_max, max.label()), color = c.orange)
            if (!validDate) Text(stringResource(R.string.refund_date), style = LabelStyle, color = c.orange)
            if (write == RefundWrite.FAILED) Text(stringResource(R.string.refund_failed), color = c.red)
            PrimaryButton(stringResource(if (linkedId != null) R.string.refund_confirm_link else R.string.refund_confirm), enabled = canSave) {
                save(subset, requireNotNull(amount), requireNotNull(destination), date, linked)
            }
            if (group.claims.size > 1 && expenseId == null) Text(stringResource(R.string.refund_order), style = LabelStyle, color = c.muted)
            group.claims.filter { expenseId == null || it.expense.id == expenseId }.forEach { (t, due) ->
                val checked = t.id in selected
                val toggle: (() -> Unit)? = if (expenseId != null) null else ({
                    selected = ArrayList(if (checked) selected - t.id else (selected + t.id).take(200))
                })
                OutlinedBox(Modifier.fillMaxWidth(), radius = 14, padding = PaddingValues(10.dp), onClick = toggle) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (toggle != null) Checkbox(checked, { toggle() })
                        Column(Modifier.weight(1f)) {
                            val name = t.categoryId?.let { categoryDisplayName(it, data.names[it]) } ?: stringResource(R.string.add_expense)
                            Text(t.merchant.ifBlank { name }, color = c.text, style = BodyStyle)
                            Text(formatDate(t.date, locale), style = CaptionStyle, color = c.muted)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(due.label(), style = mono(14), color = c.text)
                            if (checked && parts[t.id] != due) Text(stringResource(R.string.refund_applied,
                                (parts[t.id] ?: Money.zero(group.currency)).label()), style = CaptionStyle, color = c.primary)
                        }
                    }
                }
            }
        }
    }
}
