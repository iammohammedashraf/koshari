package com.instinctappsv8.koshari.ui

/**
 * What the list area of the account detail draws.
 *
 * This sits outside the composable so a test can assert what the screen shows without a device.
 * The builder tests assert the rows the builder produces; a `when` in the screen that returns
 * early is invisible to them.
 */
sealed interface DetailList {
    /** The period holds rows and none of them survives the filter or the search. */
    data object NoMatches : DetailList

    /** The period holds no rows at all. */
    data object EmptyPeriod : DetailList

    /** The rows to draw. */
    data class Rows(val rows: List<HistoryRow>) : DetailList
}

/** The "showing n of m" count, drawn only when the filter or the search is doing something. */
val AccountDetailView.showingCount: Pair<Int, Int>?
    get() = if (isNarrowed) rows.size to periodRowCount else null

/**
 * What the list body draws.
 *
 * A narrowed period draws its rows. The count is a separate line, so narrowing the list can never
 * take the list away with it.
 */
val AccountDetailView.detailList: DetailList
    get() = when {
        isNarrowedToNothing -> DetailList.NoMatches
        isEmpty -> DetailList.EmptyPeriod
        else -> DetailList.Rows(rows)
    }
