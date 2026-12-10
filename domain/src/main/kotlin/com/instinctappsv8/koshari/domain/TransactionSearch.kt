package com.instinctappsv8.koshari.domain

/**
 * Whether a transaction answers what someone typed.
 *
 * F-030 is one rule in one place, because two screens ask the same question: the account's history
 * and the all-transactions list. A rule copied into both is a rule that drifts, and the drift shows
 * up as one screen finding a transaction the other cannot, which a person reads as a lost record.
 *
 * What is searched is what a person typed and can remember: the names on the transaction (the
 * category, the account, the other side of a transfer) and the note. Each screen says which text a
 * row offers; this decides what a query means against that text.
 *
 * The search is case-insensitive and ignores surrounding space. It does not transliterate between
 * Arabic and Latin, and it does not normalise Arabic orthography: guessing what someone meant by a
 * spelling is worse than finding nothing, and a matching rule that quietly widens is a rule whose
 * results cannot be explained. Normalisation is its own decision with its own evidence.
 */
object TransactionSearch {

    private val WHITESPACE = Regex("\\s+")

    /**
     * The words a query is made of.
     *
     * Surrounding space is ignored and an empty query is no words at all, which is what makes an
     * empty field show the whole trail rather than nothing.
     */
    fun terms(query: String): List<String> =
        query.trim().split(WHITESPACE).filter { it.isNotEmpty() }

    /**
     * Whether the row answers the query.
     *
     * A row is a list of the texts it offers, and an empty query matches every row.
     */
    fun matches(query: String, haystacks: List<String>): Boolean {
        val wanted = terms(query)
        if (wanted.isEmpty()) return true
        return wanted.all { term -> haystacks.any { it.contains(term, ignoreCase = true) } }
    }
}
