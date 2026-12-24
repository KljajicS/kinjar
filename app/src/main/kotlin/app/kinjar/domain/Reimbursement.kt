package app.kinjar.domain

import kotlinx.serialization.Serializable

@Serializable
data class Reimbursement(val payer: String, val expected: Money) {
    init {
        require(payer.isNotBlank() && payer.length <= 100)
        require(!expected.isNegative && !expected.isZero)
    }
}

/** Share after full reimbursement. Reports add back outstanding amounts via personalTransactions(). */
val Transaction.personalAmount: Money
    get() = reimbursement?.let { money - it.expected } ?: allocations.values.fold(money, Money::minus)

fun outstanding(expense: Transaction, transactions: List<Transaction>): Money =
    transactions.fold(requireNotNull(expense.reimbursement).expected) { remaining, payment ->
        payment.allocations[expense.id]?.let { remaining - it } ?: remaining
    }

/** Pass only posted transactions for an as-of balance. Zero means fully reimbursed. */
fun outstandingByExpense(transactions: List<Transaction>): Map<String, Money> {
    val balances = mutableMapOf<String, Money>()
    transactions.forEach { expense -> expense.reimbursement?.let { balances[expense.id] = it.expected } }
    transactions.forEach { payment ->
        payment.allocations.forEach { (id, paid) ->
            balances[id]?.let { balances[id] = it - paid }
        }
    }
    return balances
}

internal fun Transaction?.tracksReimbursement(): Boolean =
    this != null && (reimbursement != null || allocations.isNotEmpty())

internal fun validateReimbursements(transactions: Map<String, Transaction>) {
    val remaining = mutableMapOf<String, Money>()
    transactions.values.forEach { payment ->
        var payer: String? = null
        payment.allocations.forEach { (id, paid) ->
            val expense = requireNotNull(transactions[id]) { "Missing expense for reimbursement" }
            require(payment.date >= expense.date) { "Reimbursement predates expense" }
            val claim = requireNotNull(expense.reimbursement) { "Missing expense for reimbursement" }
            require(payer == null || claim.payer.equals(payer, ignoreCase = true)) { "Payment covers different payers" }
            payer = claim.payer
            val balance = (remaining[id] ?: claim.expected) - paid
            require(!balance.isNegative) { "Payment exceeds outstanding reimbursement" }
            remaining[id] = balance
        }
    }
}
