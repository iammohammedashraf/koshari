package com.instinctappsv8.koshari.ui

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.data.KoshariDatabase
import com.instinctappsv8.koshari.data.LedgerStore
import com.instinctappsv8.koshari.domain.AddCategory
import com.instinctappsv8.koshari.domain.SeedDefaultCategories
import com.instinctappsv8.koshari.ledger.CategoryKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * D-037: a fresh install opens with the default category set, and an existing ledger keeps its own.
 *
 * The tests pin what the ruling turns on: the exact set and its split, names in the language of the
 * first run, and the line between a seed and a migration - a ledger that already holds a category is
 * never touched, not on a later launch and not over a user's own set.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class SeedDefaultCategoriesTest {

    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()

    private fun store(): LedgerStore = LedgerStore(
        Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(), KoshariDatabase::class.java,
        ).allowMainThreadQueries().build(),
    )

    private fun english() = DefaultCategoryNames.resolver(context)

    /** The same app context under an Arabic configuration, which is what an Arabic first run is. */
    private fun arabicContext() = context.createConfigurationContext(
        android.content.res.Configuration(context.resources.configuration).apply {
            setLocale(java.util.Locale.forLanguageTag("ar"))
        },
    )

    @Test
    fun a_fresh_install_gets_thirteen_expense_and_four_income_categories() {
        val s = store()
        assertTrue(s.readStored().categories.isEmpty())

        val created = SeedDefaultCategories(s)(english())
        val categories = s.readStored().categories.values

        assertEquals(17, created.size)
        assertEquals(17, categories.size)
        assertEquals(13, categories.count { it.kind == CategoryKind.EXPENSE })
        assertEquals(4, categories.count { it.kind == CategoryKind.INCOME })
        assertEquals(0, categories.count { it.kind == CategoryKind.OPENING_BALANCE })
        // The set is flat: no default subcategories, which is what D-037 replaced F-041 with.
        assertTrue(categories.all { it.parentId == null })
        // Every one of them is an ordinary user category, spending only where it is an expense.
        assertTrue(categories.all { it.countsAsSpending == (it.kind == CategoryKind.EXPENSE) })
        // The default set seeds categories and nothing else.
        assertTrue(s.readStored().accounts.isEmpty())
        assertTrue(s.readStored().events.isEmpty())
    }

    @Test
    fun the_english_set_is_the_one_the_ruling_names() {
        val s = store()
        SeedDefaultCategories(s)(english())
        val names = s.readStored().categories.values.map { it.name }.toSet()
        assertEquals(
            setOf(
                "Groceries", "Restaurants", "Transport", "Bills", "Rent", "Phone and internet",
                "Health", "Education", "Clothing", "Home", "Gifts and occasions", "Entertainment",
                "Other", "Salary", "Self-employment", "Gifts",
            ),
            names,
        )
    }

    @Test
    fun an_arabic_first_run_stores_the_arabic_names() {
        val s = store()
        SeedDefaultCategories(s)(DefaultCategoryNames.resolver(arabicContext()))
        val categories = s.readStored().categories.values
        assertEquals(17, categories.size)
        val names = categories.map { it.name }.toSet()
        // Sixteen distinct names, because "أخرى" is the approved name of both the expense and the
        // income catch-all: the set carries seventeen rows and the pair is deliberate.
        assertEquals(16, names.size)
        assertEquals(2, categories.count { it.name == "أخرى" })
        assertTrue(names.contains("بقالة"))
        assertTrue(names.contains("مواصلات"))
        assertTrue(names.contains("موبايل وإنترنت"))
        assertTrue(names.contains("هدايا ومناسبات"))
        assertTrue(names.contains("راتب"))
        assertTrue(names.contains("عمل حر"))
    }

    @Test
    fun the_seed_is_idempotent_and_never_adds_a_second_set() {
        val s = store()
        SeedDefaultCategories(s)(english())
        assertTrue(SeedDefaultCategories(s)(english()).isEmpty())
        assertEquals(17, s.readStored().categories.size)
    }

    @Test
    fun a_ledger_that_already_holds_a_category_keeps_exactly_what_it_has() {
        val s = store()
        // An existing user's ledger: one category of their own, with a name the default set also uses.
        AddCategory(s)("Groceries", CategoryKind.EXPENSE)
        val before = s.readStored().categories.values.map { it.id to it.name }

        assertTrue(SeedDefaultCategories(s)(english()).isEmpty())

        val after = s.readStored().categories.values.map { it.id to it.name }
        assertEquals(before, after)
        assertEquals(1, after.size)
    }

    @Test
    fun a_ledger_that_holds_the_defaults_plus_a_users_own_category_is_not_reseeded() {
        val s = store()
        SeedDefaultCategories(s)(english())
        // The user adds their own on top of the set; the seed must not come back on a later launch.
        val own = AddCategory(s)("My own", CategoryKind.EXPENSE)
        val db = s.readStored()
        assertEquals(18, db.categories.size)
        assertTrue(SeedDefaultCategories(s)(english()).isEmpty())
        assertEquals(18, s.readStored().categories.size)
        assertTrue(s.readStored().categories.containsKey(own.id))
    }

    /**
     * The rule the guard actually implements, asserted on its own so it is visible: a ledger holding
     * no category at all is treated as a first run and receives the set. Nothing in the app can reach
     * that state after a seed today, because no screen deletes a category (D-037 leaves the rename,
     * reorder and delete screen to D-021). If one lands, this rule has to become a persisted
     * first-run marker instead of an emptiness test.
     */
    @Test
    fun a_ledger_holding_no_category_at_all_is_treated_as_a_first_run() {
        val s = store()
        assertEquals(0, s.readStored().categories.size)
        assertEquals(17, SeedDefaultCategories(s)(english()).size)
        assertEquals(17, s.readStored().categories.size)
    }

    /**
     * The race the guard has to survive: two startup workers that both begin from the same empty
     * ledger. With the check and the insert in one transaction the second sees the committed set and
     * writes nothing, so the user gets one set, not two.
     */
    @Test
    fun two_seeds_starting_from_the_same_empty_ledger_write_one_set_between_them() {
        val s = store()
        val start = java.util.concurrent.CyclicBarrier(2)
        val seededCounts = java.util.Collections.synchronizedList(mutableListOf<Int>())
        val failures = java.util.Collections.synchronizedList(mutableListOf<Throwable>())
        val workers = (1..2).map {
            Thread {
                try {
                    start.await()
                    seededCounts += SeedDefaultCategories(s)(english()).size
                } catch (t: Throwable) {
                    failures += t
                }
            }
        }
        workers.forEach { it.start() }
        workers.forEach { it.join() }

        // A worker that threw would otherwise pass unnoticed: one result of 17 would satisfy the
        // count assertion below without the competing caller ever returning.
        assertTrue(failures.toString(), failures.isEmpty())
        assertEquals(listOf(0, 17), seededCounts.sorted())
        assertEquals(17, s.readStored().categories.size)
    }
}
