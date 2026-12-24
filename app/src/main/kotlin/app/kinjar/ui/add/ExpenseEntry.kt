package app.kinjar.ui.add

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Backspace
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Replay
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.edit
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.kinjar.R
import app.kinjar.domain.Category
import app.kinjar.domain.Money
import app.kinjar.ui.categoryDisplayName
import app.kinjar.ui.categoryIcon
import app.kinjar.ui.formatAmount
import app.kinjar.ui.formatDate
import app.kinjar.ui.theme.*
import java.text.DecimalFormatSymbols
import java.time.LocalDate

@Composable
internal fun ExpensePad(input: AmountInput, onAmount: (String) -> Unit) {
    val c = LocalColors.current
    val separator = DecimalFormatSymbols(LocalLocale.current.platformLocale).decimalSeparator
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (row in listOf("123", "456", "789", ".0<")) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (key in row) {
                    Box(Modifier.weight(1f).height(48.dp).clip(RoundedCornerShape(14.dp)).background(c.surface2)
                        .clickable(role = Role.Button) { onAmount(input.press(key).text) }, contentAlignment = Alignment.Center) {
                        if (key == '<') Icon(Icons.AutoMirrored.Outlined.Backspace, stringResource(R.string.entry_erase), tint = c.text)
                        else Text(if (key == '.') separator.toString() else key.toString(), style = mono(22, FontWeight.Medium), color = c.text)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ExpenseCategories(s: AddState, onCategory: (String?) -> Unit) {
    val c = LocalColors.current
    var open by rememberSaveable { mutableStateOf(false) }
    val ranked = remember(s.categories, s.suggestions) { s.suggestions.ranked(s.pickableCategories) }
    val quick = ranked.take(4)
    val selected = ranked.find { it.id == s.categoryId }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (selected != null && selected !in quick) {
            Icon(categoryIcon(selected.icon, selected.id, selected.kind), null, tint = colorOf(selected.color), modifier = Modifier.size(18.dp))
            Text(categoryDisplayName(selected.id, selected.name), style = sans(13, FontWeight.Medium), color = c.primary,
                modifier = Modifier.weight(1f).padding(start = 6.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
        } else {
            Text(stringResource(R.string.scan_category), style = sans(12), color = c.muted, modifier = Modifier.weight(1f))
        }
        TextButton(onClick = { open = true }, modifier = Modifier.height(36.dp), contentPadding = PaddingValues(horizontal = 4.dp)) {
            Text(stringResource(R.string.entry_all), color = c.primary)
        }
    }
    CategoryGrid(quick, s.categoryId, onCategory)
    if (open) ModalBottomSheet(onDismissRequest = { open = false }, containerColor = c.bg,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(horizontal = 20.dp)) {
            Text(stringResource(R.string.entry_categories), style = sans(20, FontWeight.SemiBold), color = c.text)
            TextButton(onClick = { onCategory(null); open = false }) {
                Text(stringResource(R.string.loan_uncategorized), color = c.primary)
            }
            LazyVerticalGrid(GridCells.Adaptive(94.dp), Modifier.fillMaxWidth().heightIn(max = 480.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(bottom = 20.dp)) {
                items(ranked, key = { it.id }) { category ->
                    CategoryTile(category, category.id == s.categoryId, Modifier) { onCategory(category.id); open = false }
                }
            }
        }
    }
}

@Composable
private fun CategoryTile(category: Category, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val c = LocalColors.current
    OutlinedBox(modifier, radius = 14, padding = PaddingValues(8.dp), selected = selected, onClick = onClick) {
        Column(Modifier.fillMaxWidth().heightIn(min = 56.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center) {
            Icon(categoryIcon(category.icon, category.id, category.kind), null, tint = colorOf(category.color))
            Text(categoryDisplayName(category.id, category.name), style = sans(12, FontWeight.Medium), color = c.text, textAlign = TextAlign.Center)
        }
    }
}

@Composable
internal fun ExpenseOptions(s: AddState, onDate: (LocalDate) -> Unit, onRefund: (String?, String?) -> Unit) {
    val c = LocalColors.current
    var date by rememberSaveable { mutableStateOf(false) }
    var refund by rememberSaveable { mutableStateOf(false) }
    val locale = LocalLocale.current.platformLocale
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedBox(Modifier.weight(1f), radius = 14, padding = PaddingValues(10.dp),
            onClick = if (s.bill == null) ({ date = true }) else null) {
            Row(Modifier.heightIn(min = 28.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Outlined.CalendarMonth, null, tint = c.muted, modifier = Modifier.size(20.dp))
                Text(if (s.date == s.today) stringResource(R.string.home_today) else formatDate(s.date, locale), style = sans(13), color = c.text)
            }
        }
        OutlinedBox(Modifier.weight(1f), radius = 14, padding = PaddingValues(10.dp), selected = s.refundPayer != null,
            onClick = if (s.hasRepayments) null else ({ refund = true })) {
            Row(Modifier.heightIn(min = 28.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Outlined.Replay, null, tint = c.primary, modifier = Modifier.size(20.dp))
                Column {
                    Text(s.refundPayer ?: stringResource(R.string.entry_refund), style = sans(13, FontWeight.Medium), color = c.primary,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    s.reimbursement?.expected?.let { Text("${formatAmount(it, locale = locale)} ${it.currency}", style = mono(12), color = c.text) }
                }
            }
        }
    }
    if (s.refundPayer != null && s.amount.value != null && s.reimbursement == null) Text(stringResource(R.string.entry_invalid), color = c.orange, style = sans(13))
    if (date) KinjarDatePickerDialog(s.date, onDismiss = { date = false }, onPick = { onDate(it); date = false })
    if (refund) ReimbursementPicker(s, onRefund) { refund = false }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReimbursementPicker(s: AddState, onRefund: (String?, String?) -> Unit, dismiss: () -> Unit) {
    val c = LocalColors.current
    val locale = LocalLocale.current.platformLocale
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("refund_suggestions", android.content.Context.MODE_PRIVATE) }
    var hidden by remember(prefs) { mutableStateOf(prefs.getStringSet("hidden", emptySet()).orEmpty()) }
    fun updateHidden(names: Set<String>) {
        hidden = names
        prefs.edit { putStringSet("hidden", names) }
    }
    val people = (listOfNotNull(s.refundPayer) + s.suggestions.payers)
        .distinctBy { it.lowercase() }.filterNot { it.lowercase() in hidden }
    var manage by rememberSaveable { mutableStateOf(false) }
    var payer by rememberSaveable { mutableStateOf(s.refundPayer.orEmpty()) }
    var newName by rememberSaveable { mutableStateOf(people.isEmpty()) }
    var partial by rememberSaveable { mutableStateOf(s.refundPart) }
    var keypad by rememberSaveable { mutableStateOf(false) }
    val paid = s.amount.value?.let { Money.of(it, s.currency) }
    val expected = if (partial == null) paid else AmountInput(partial.orEmpty()).value?.let { Money.of(it, s.currency) }
    val valid = partial == null || (expected != null && paid != null && expected.amount <= paid.amount)
    ModalBottomSheet(onDismissRequest = dismiss, containerColor = c.bg,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.entry_who), Modifier.weight(1f), style = sans(20, FontWeight.SemiBold), color = c.text)
                if (people.isNotEmpty() || manage) TextButton(onClick = { manage = !manage }) {
                    Text(stringResource(if (manage) R.string.entry_done else R.string.entry_manage))
                }
            }
            if (manage) {
                Text(stringResource(R.string.entry_hide_hint), color = c.muted, style = sans(13))
                people.forEach { name ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(name, Modifier.weight(1f), color = c.text)
                        TextButton(onClick = {
                            updateHidden(hidden + name.lowercase())
                            if (payer.equals(name, ignoreCase = true)) { payer = ""; newName = true }
                            if (people.size == 1) { manage = false; newName = true }
                        }) { Text(stringResource(R.string.entry_hide), color = c.red) }
                    }
                }
                return@Column
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                people.forEach { name ->
                    SelectPill(name, payer == name && !newName, { payer = name; newName = false })
                }
                if (!newName) TextButton(onClick = { newName = true; payer = ""; keypad = false }) {
                    Icon(Icons.Outlined.Add, null, tint = c.primary)
                    Text(stringResource(R.string.entry_new), color = c.primary)
                }
            }
            if (newName) FieldBox(stringResource(R.string.entry_name), payer, { if (it.length <= 100) payer = it })
            if (paid != null) {
                Text(stringResource(R.string.entry_paid, formatAmount(paid, locale = locale), s.currency.name), color = c.muted, style = sans(14))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.entry_how_much), style = sans(14), color = c.text, modifier = Modifier.weight(1f))
                    TextButton(onClick = { partial = null; keypad = false }) { Text(stringResource(R.string.entry_full), color = c.primary) }
                }
                val focus = androidx.compose.ui.platform.LocalFocusManager.current
                OutlinedBox(Modifier.fillMaxWidth(), selected = keypad, onClick = { focus.clearFocus(); keypad = true }) {
                    val display = partial?.replace('.', DecimalFormatSymbols(locale).decimalSeparator) ?: formatAmount(paid, locale = locale)
                    Text("${display.ifEmpty { "0" }} ${s.currency}", style = mono(20), color = c.text, modifier = Modifier.align(Alignment.End))
                }
                if (valid && expected != null) Text(stringResource(R.string.entry_mine, formatAmount(paid - expected, locale = locale), s.currency.name), color = c.muted)
                else Text(stringResource(R.string.entry_invalid), color = c.orange)
                if (keypad) ExpensePad(AmountInput(partial.orEmpty())) { partial = it }
            }
            PrimaryButton(stringResource(R.string.entry_confirm), enabled = payer.isNotBlank() && valid) {
                if (newName) updateHidden(hidden - payer.trim().lowercase())
                onRefund(payer.trim(), partial); dismiss()
            }
            if (s.refundPayer != null) TextButton(onClick = { onRefund(null, null); dismiss() }) {
                Text(stringResource(R.string.entry_remove), color = c.orange)
            }
        }
    }
}
