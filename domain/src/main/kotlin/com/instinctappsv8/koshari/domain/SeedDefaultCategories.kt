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
 * It is the same guard [SeedDefaultAccount] uses for accounts, and for the same reason.
 *
 * Names come from the caller because they are localized: the domain layer holds the set, the app
 * holds the language.
 */
class SeedDefaultCategories(private val repo: LedgerRepository) {
    operator fun invoke(nameFor: (DefaultCategory) -> String): List<Category> {
        if (repo.load().categories.isNotEmpty()) return emptyList()
        val categories = DefaultCategory.entries.map { default ->
            val name = nameFor(default).trim()
            require(name.isNotEmpty()) { "the name for $default must not be blank" }
            Category(id = newId(), name = name, kind = default.kind)
        }
        repo.saveCategories(categories)
        return categories
    }
}
