package com.instinctappsv8.koshari

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import com.instinctappsv8.koshari.data.LedgerStore
import com.instinctappsv8.koshari.data.openKoshariDatabase
import com.instinctappsv8.koshari.ui.KoshariApp

/**
 * Phase 1 shell: the account list and the card statements, reached from one navigation bar.
 *
 * The database is opened here with the committed migration chain, so an upgraded
 * install migrates rather than throwing. No INTERNET, no cloud backup: the store is
 * the only data source (docs/04-threat-model.md).
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val store = LedgerStore(openKoshariDatabase(applicationContext))
        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    KoshariApp(repo = store, defaultCashAccountName = getString(R.string.default_cash_account))
                }
            }
        }
    }
}
