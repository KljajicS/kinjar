package app.kinjar.domain

/**
 * Reporting projection only. Keep the full cost until money is received, then
 * attribute the returned share to the purchase, even across month boundaries.
 * Callers pass posted rows across all dates before applying period filters.
 */
internal fun List<Transaction>.personalTransactions(): List<Transaction> {
    val remaining = outstandingByExpense(this)
    return mapNotNull { tx ->
        if (tx.reimbursement == null && tx.allocations.isEmpty()) return@mapNotNull tx
        val net = remaining[tx.id]?.let { tx.personalAmount + it } ?: tx.personalAmount
        when {
            net.isZero -> null
            net == tx.money -> tx
            else -> tx.copy(money = net, reimbursement = null, allocations = emptyMap())
        }
    }
}
