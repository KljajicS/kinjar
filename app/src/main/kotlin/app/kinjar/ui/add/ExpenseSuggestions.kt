package app.kinjar.ui.add

import app.kinjar.domain.Category
import app.kinjar.domain.Transaction
import app.kinjar.domain.TransactionType
import java.time.LocalDate

data class ExpenseSuggestions(
    val frequency: Map<String, Int> = emptyMap(),
    val payers: List<String> = emptyList(),
) {
    /** Stable ties retain the user's familiar category order, including on first use. */
    fun ranked(categories: List<Category>) = categories.sortedByDescending { frequency[it.id] ?: 0 }

    companion object {
        fun from(transactions: List<Transaction>, today: LocalDate): ExpenseSuggestions {
            val first = today.minusDays(89)
            val expenses = transactions.asSequence().filter { it.type == TransactionType.EXPENSE && it.date <= today }
            val frequency = expenses.filter { it.date >= first }.mapNotNull { it.categoryId }.groupingBy { it }.eachCount()
            val payers = expenses.filter { it.reimbursement != null }.sortedByDescending { it.date }
                .mapNotNull { it.reimbursement?.payer }.distinctBy { it.lowercase() }.take(5).toList()
            return ExpenseSuggestions(frequency, payers)
        }
    }
}
