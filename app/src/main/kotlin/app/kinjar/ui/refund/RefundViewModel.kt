package app.kinjar.ui.refund

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.kinjar.data.BudgetRepository
import app.kinjar.data.ProjectRepository
import app.kinjar.data.FinancialSnapshot
import app.kinjar.domain.Currency
import app.kinjar.domain.Money
import app.kinjar.domain.Rates
import app.kinjar.domain.Transaction
import app.kinjar.domain.TransactionSource
import app.kinjar.domain.TransactionType
import app.kinjar.domain.newId
import app.kinjar.domain.outstandingByExpense
import app.kinjar.ui.parseMoneyInput
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

internal data class Claim(val expense: Transaction, val due: Money)
internal data class RefundGroup(val payer: String, val currency: Currency, val claims: List<Claim>) {
    val total = claims.fold(Money.zero(currency)) { sum, item -> sum + item.due }

    fun linkCandidates(
        rows: List<Transaction>, today: LocalDate, activeAccounts: Set<String>, linked: Set<String>,
    ): List<Transaction> {
        val earliest = claims.firstOrNull()?.expense?.date ?: return emptyList()
        return rows.filter {
            it.type == TransactionType.INCOME && it.source == TransactionSource.MANUAL &&
                it.allocations.isEmpty() && it.money.currency == currency && it.id !in linked &&
                it.date in earliest..today && it.accountId in activeAccounts
        }.sortedByDescending { it.date }
    }

    /** Only the automatic default follows changes to the selected expenses or deposit. */
    fun repayment(text: String?, max: Money): Money? {
        if (max.currency != currency || max.amount > total.amount) return null
        return parseMoneyInput(text ?: max.amount.toPlainString(), currency)
            ?.takeIf { !it.isZero && it.amount <= max.amount }
    }

    /** Split oldest first. Only explicitly selected rows participate. */
    fun allocate(amount: Money): Map<String, Money> {
        require(amount.currency == currency && amount.amount.signum() > 0 && amount.amount <= total.amount)
        var left = amount
        return buildMap {
            for ((expense, due) in claims) {
                if (left.isZero) break
                val part = if (left.amount < due.amount) left else due
                put(expense.id, part)
                left -= part
            }
        }
    }
}

internal fun refundGroups(rows: List<Transaction>, day: LocalDate): List<RefundGroup> {
    val posted = rows.filter { it.date <= day }
    val remaining = outstandingByExpense(posted)
    return posted.mapNotNull { t ->
        val due = remaining[t.id] ?: return@mapNotNull null
        if (due.amount.signum() > 0) Claim(t, due) else null
    }.sortedWith(compareBy<Claim> { it.expense.date }.thenBy { it.expense.id })
        .groupBy { requireNotNull(it.expense.reimbursement).payer.lowercase() to it.due.currency }
        .map { (key, claims) -> RefundGroup(requireNotNull(claims.first().expense.reimbursement).payer, key.second, claims) }
}

internal data class PayerRefund(val groups: List<RefundGroup>, val totals: PendingTotals) {
    val payer = groups.first().payer
    val count = groups.sumOf { it.claims.size }
}

internal fun refundsByPayer(groups: List<RefundGroup>, rates: Rates): List<PayerRefund> =
    groups.groupBy { it.payer.lowercase() }.values.map { byCurrency ->
        val ordered = byCurrency.sortedBy { it.currency != Currency.EUR }
        PayerRefund(ordered, pendingTotals(ordered.map { it.total }, rates))
    }

internal data class RefundData(
    val snapshot: FinancialSnapshot,
    val names: Map<String, String>,
    val groups: List<RefundGroup>,
    val linkedTransactions: Set<String>,
) {
    val payers = refundsByPayer(groups, snapshot.exchange.rates)
}

internal enum class RefundWrite { READY, SAVING, FAILED, DONE }

@HiltViewModel
internal class RefundViewModel @Inject constructor(private val repo: BudgetRepository, projects: ProjectRepository) : ViewModel() {
    val loadFailed = MutableStateFlow(false)
    val data = combine(repo.financial, repo.categories, projects.book, repo.loans.book) { snapshot, categories, book, loans ->
        RefundData(snapshot, categories.associate { it.id to it.name }, refundGroups(snapshot.transactions, snapshot.day), book.linkedTransactionIds() + loans.receipts.values)
    }.flowOn(Dispatchers.Default).catch { loadFailed.value = true }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(0, 0), null)
    val write = MutableStateFlow(RefundWrite.READY)

    fun save(group: RefundGroup, amount: Money, account: String, date: LocalDate, existing: Transaction?) {
        if (write.value == RefundWrite.SAVING || write.value == RefundWrite.DONE) return
        write.value = RefundWrite.SAVING
        viewModelScope.launch {
            try {
                val parts = group.allocate(amount)
                val payment = if (existing == null) {
                    Transaction(
                        id = newId(), type = TransactionType.INCOME, money = amount, accountId = account,
                        toAccountId = null, categoryId = null, date = date, note = "", merchant = group.payer,
                        paidBy = requireNotNull(repo.currentMember()).id, source = TransactionSource.MANUAL,
                        allocations = parts,
                    )
                } else {
                    require(existing.allocations.isEmpty())
                    existing.copy(allocations = parts)
                }
                repo.recordReimbursement(payment, group.claims.map { it.expense },
                    group.claims.associate { it.expense.id to it.due }, existing)
                write.value = RefundWrite.DONE
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                write.value = RefundWrite.FAILED
            }
        }
    }
}
