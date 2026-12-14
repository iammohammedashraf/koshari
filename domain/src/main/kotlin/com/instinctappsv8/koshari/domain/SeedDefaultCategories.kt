package com.instinctappsv8.koshari.domain

import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.newId

/**
 * D-037: a fresh install opens with the default category set already in place.
 *
 * First run only, and the guard is what makes that true: it seeds nothing once any category exists.
 * That is the line between a seed and a migration. An existing ledger keeps exactly the categories
 * it has, and no launch afterwards adds, renames or reorders one, so a user who renamed, replaced or
 * removed a default keeps their ledger as they left it.
 *
 * The check and the insert are one repository call ([LedgerRepository.seedCategoriesIfEmpty]) so two
 * startup workers cannot both see an empty table and each write a set.
 *
 * It is the same guard [SeedDefaultAccount] uses for accounts, and for the same reason.
 *
 * Names come from the caller because they are localized: the domain layer holds the set, the app
 * holds the language, and the app seeds after onboarding so the language is the one the user chose
 * in that first run rather than the one the app happened to start in.
 */
class SeedDefaultCategories(private val repo: LedgerRepository) {
    operator fun invoke(nameFor: (DefaultCategory) -> String): List<Category> =
        repo.seedCategoriesIfEmpty {
            DefaultCategory.entries.mapIndexed { index, default ->
                val name = nameFor(default).trim()
                require(name.isNotEmpty()) { "the name for $default must not be blank" }
                // F-040: the seed order is the order this list already had, so a fresh ledger
                // opens with the categories where the user expects them.
                Category(id = newId(), name = name, kind = default.kind, sortOrder = index)
            }
        }
}
