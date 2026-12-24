package app.kinjar.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import app.kinjar.R
import app.kinjar.domain.Currency
import app.kinjar.domain.Money
import app.kinjar.domain.Rates
import app.kinjar.ui.formatAmount
import app.kinjar.ui.theme.CaptionStyle
import app.kinjar.ui.theme.LabelStyle
import app.kinjar.ui.theme.LocalColors
import app.kinjar.ui.theme.mono
import app.kinjar.ui.theme.sans
import java.util.Locale

internal data class PendingTotals(val amounts: List<Money>, val estimateEur: Money? = null)

/** Keep the native breakdown if a missing exchange rate would make the total misleading. */
internal fun pendingTotals(outstanding: Collection<Money>, rates: Rates): PendingTotals {
    val native = outstanding.filter { it.amount.signum() > 0 }.groupBy { it.currency }
        .map { (_, amounts) -> amounts.reduce(Money::plus) }
    if (native.isEmpty()) return PendingTotals(emptyList())
    fun total(target: Currency): Money? = native.fold(Money.zero(target)) { sum, amount ->
        sum + (rates.convert(amount, target) ?: return null)
    }
    val rsd = total(Currency.RSD) ?: return PendingTotals(native)
    return PendingTotals(listOf(rsd), total(Currency.EUR))
}

private fun Money.label(locale: Locale) =
    "${formatAmount(this, locale = locale)} ${if (currency == Currency.EUR) "€" else currency.name}"

@Composable
internal fun OverviewCard(s: HomeState, locale: Locale) {
    val c = LocalColors.current
    val summary = s.summary
    val pending = remember(s.monthlyOutstanding, s.rates) { pendingTotals(s.monthlyOutstanding, s.rates) }
    Column(Modifier.fillMaxWidth().background(c.surface2, RoundedCornerShape(24.dp)).padding(6.dp)) {
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(21.dp))
                .background(Brush.linearGradient(listOf(Color(0xFF2835B5), Color(0xFF4957E1))))
                .drawBehind {
                    val center = Offset(size.width * 1.06f, size.height * 1.45f)
                    val rings = Brush.horizontalGradient(listOf(Color.Transparent, Color.White.copy(alpha = .14f)), size.width * .38f)
                    for (i in 1..16) drawCircle(rings, (18 * i).dp.toPx(), center, style = Stroke(1.dp.toPx()))
                }.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Text(stringResource(R.string.overview_balance), style = sans(14), color = Color.White)
            (summary.savingsEur ?: summary.savingsRsd)?.let { balance ->
                val amount = balance.label(locale)
                Text(amount, style = mono(if (amount.length > 13) 20 else 32, FontWeight.SemiBold, (-.05).em),
                    color = Color.White)
            }
            if (summary.savingsEur != null && summary.savingsRsd != null) {
                Text("≈ ${summary.savingsRsd.label(locale)}", style = mono(20), color = Color.White)
            }
            if (summary.savingsRsd == null || summary.savingsEur == null) {
                Text(stringResource(R.string.home_savings_unavailable), style = CaptionStyle, color = Color.White)
            }
            HorizontalDivider(Modifier.padding(vertical = 5.dp), color = Color.White.copy(alpha = .24f))
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(stringResource(R.string.overview_accounts), style = CaptionStyle, color = Color.White)
                val balances = Currency.entries.map { summary.nativeBalance(it) }
                    .filter { it.currency != Currency.USD || !it.isZero }
                Text(balances.joinToString(" · ") { it.label(locale) }, style = mono(12), color = Color.White)
            }
        }
        Column(Modifier.padding(horizontal = 13.dp, vertical = 14.dp)) {
            MonthlyTable(s, locale, pending)
            if (summary.monthPartial) Text(stringResource(R.string.home_partial), style = CaptionStyle, color = c.orange)
        }
    }
}

@Composable
private fun MonthlyTable(s: HomeState, locale: Locale, pending: PendingTotals) {
    val c = LocalColors.current
    val rows = listOf(
        Triple(stringResource(R.string.home_income), s.summary.income, c.green),
        Triple(stringResource(R.string.overview_expenses), s.summary.spent, c.red),
        Triple(stringResource(R.string.overview_difference), s.summary.difference, c.text),
    )
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val digits = rows.maxOf { formatAmount(it.second, locale = locale).length }
        val stacked = maxWidth < (maxOf(270, 90 + digits * 20) * LocalDensity.current.fontScale).dp
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (!stacked) Row(Modifier.fillMaxWidth()) {
                Text("RSD", Modifier.weight(2f), style = CaptionStyle, color = c.muted, textAlign = TextAlign.End)
                Text("EUR", Modifier.weight(1f), style = CaptionStyle, color = c.muted, textAlign = TextAlign.End)
            }
            rows.forEachIndexed { index, (label, value, color) ->
                if (index == rows.lastIndex) {
                    if (pending.amounts.isNotEmpty()) RefundBreakdown(pending, locale, stacked)
                    HorizontalDivider(color = c.border)
                }
                val rsd = formatAmount(value, locale = locale)
                val eur = s.rates.convert(value, Currency.EUR)?.let { formatAmount(it, locale = locale) } ?: "—"
                val modifier = Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = "$label, $rsd RSD, $eur EUR" }
                if (stacked) {
                    Column(modifier) {
                        Text(label, style = LabelStyle, color = c.text)
                        Text("$rsd RSD · $eur EUR", style = mono(15), color = color)
                    }
                } else Row(modifier, verticalAlignment = Alignment.CenterVertically) {
                    Text(label, Modifier.weight(1f), style = LabelStyle, color = c.text)
                    for (number in listOf(rsd, eur)) {
                        Text(number, Modifier.weight(1f), style = mono(16, tracking = (-.05).em), color = color, textAlign = TextAlign.End)
                    }
                }
            }
        }
    }
}

@Composable
private fun RefundBreakdown(pending: PendingTotals, locale: Locale, stacked: Boolean) {
    val c = LocalColors.current
    val label = stringResource(R.string.overview_refund)
    val rsd = pending.amounts.singleOrNull()?.takeIf { it.currency == Currency.RSD }
    val amounts = listOfNotNull(rsd, pending.estimateEur).map { formatAmount(it, locale = locale) }
    val inline = !stacked && amounts.size == 2 && amounts.all { it.length <= 10 }
    val summary = (pending.amounts + listOfNotNull(pending.estimateEur)).joinToString(" · ") { it.label(locale) }
    val branch = Modifier.drawBehind {
        val x = 5.dp.toPx()
        val y = size.height / 2
        val radius = 4.dp.toPx()
        val path = Path().apply {
            moveTo(x, -5.dp.toPx())
            lineTo(x, y - radius)
            quadraticTo(x, y, x + radius, y)
            lineTo(14.dp.toPx(), y)
        }
        drawPath(path, c.muted.copy(alpha = .55f), style = Stroke(1.dp.toPx()))
    }.padding(start = 19.dp)
    Row(Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = "$label, $summary" },
        verticalAlignment = Alignment.CenterVertically) {
        Text(label, if (inline) Modifier.weight(1f).then(branch) else branch, style = CaptionStyle, color = c.muted)
        if (inline) {
            amounts.forEach { number ->
                Text(number, Modifier.weight(1f), style = mono(13), color = c.muted, textAlign = TextAlign.End)
            }
        } else {
            Text(summary, Modifier.weight(1f).padding(start = 8.dp), style = mono(13), color = c.muted, textAlign = TextAlign.End)
        }
    }
}
