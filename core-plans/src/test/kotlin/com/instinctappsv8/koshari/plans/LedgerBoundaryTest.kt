package com.instinctappsv8.koshari.plans

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Architecture guard (A-01, DeepSeek17r4). The ledger registry and confirmation calls can
 * register a settlement or reverse one without its debt record, and an opt-in annotation
 * alone cannot stop code that opts in. So only the audited debt operations (and their tests)
 * may name them. Any other file that mentions them fails CI and needs a reviewed change here.
 */
class LedgerBoundaryTest {
    private fun repoRoot(): File {
        var d: File? = File("").absoluteFile
        while (d != null && !File(d, "settings.gradle.kts").exists() && !File(d, "settings.gradle").exists()) d = d.parentFile
        return requireNotNull(d) { "repo root not found" }
    }

    @Test
    fun `only the audited debt operations use the internal ledger API`() {
        val allowed = setOf(
            "core-ledger/src/main/kotlin/com/instinctappsv8/koshari/ledger/Ledger.kt",
            "core-plans/src/main/kotlin/com/instinctappsv8/koshari/plans/Debts.kt",
            "core-plans/src/test/kotlin/com/instinctappsv8/koshari/plans/DebtsTest.kt",
            "core-plans/src/test/kotlin/com/instinctappsv8/koshari/plans/LedgerBoundaryTest.kt",
        )
        val root = repoRoot()
        val names = listOf("LedgerInternalApi", "registerChildEvent", "issueConfirmation", "correctChildEvent")
        val offenders = root.walkTopDown()
            .onEnter { it.name != "build" && it.name != ".git" && it.name != ".gradle" }
            .filter { it.isFile && it.extension == "kt" }
            .filter { f -> val t = f.readText(); names.any { it in t } }
            .map { it.relativeTo(root).invariantSeparatorsPath }
            .filter { it !in allowed }
            .toList()
        assertEquals(emptyList(), offenders, "these files use the internal ledger API: $offenders")
        assertTrue(allowed.all { File(root, it).exists() })
    }
}
