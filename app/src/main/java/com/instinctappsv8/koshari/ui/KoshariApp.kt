package com.instinctappsv8.koshari.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.instinctappsv8.koshari.R
import com.instinctappsv8.koshari.domain.LedgerRepository
import com.instinctappsv8.koshari.domain.SeedDefaultAccount
import com.instinctappsv8.koshari.ui.motion.MotionHost
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The Phase 1 shell: two destinations so far, the account list and the card statements. The full
 * customisable navigation of F-127 comes later; this exists so a second real screen can be
 * reached without inventing navigation the pack has not specified yet.
 */
@Composable
fun KoshariApp(repo: LedgerRepository, defaultCashAccountName: String) {
    var tab by remember { mutableStateOf(0) }
    var seeded by remember { mutableStateOf(false) }

    // D-019: one cash account on a fresh install, nothing else. Off the main thread, once.
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) { SeedDefaultAccount(repo)(defaultCashAccountName) }
        seeded = true
    }
    // The transition host (docs/design/motion.md): hosting alone shares no bounds, so the tabs
    // below behave exactly as before until a screen opts in.
    run {
        Scaffold(
            bottomBar = {
                NavigationBar {
                    NavigationBarItem(
                        selected = tab == 0,
                        onClick = { tab = 0 },
                        icon = {},
                        label = { Text(stringResource(R.string.nav_accounts)) },
                    )
                    NavigationBarItem(
                        selected = tab == 1,
                        onClick = { tab = 1 },
                        icon = {},
                        label = { Text(stringResource(R.string.nav_statements)) },
                    )
                }
            },
        ) { inner ->
            MotionHost(modifier = Modifier.fillMaxSize().padding(inner)) {
                Box(modifier = Modifier.fillMaxSize()) {
                    if (seeded) {
                        when (tab) {
                            0 -> AccountsScreen(repo)
                            else -> CardStatementScreen(repo)
                        }
                    }
                }
            }
        }
    }
}
