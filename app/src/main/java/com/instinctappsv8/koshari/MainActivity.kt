package com.instinctappsv8.koshari

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import com.instinctappsv8.koshari.data.LedgerStore
import com.instinctappsv8.koshari.data.openKoshariDatabase
import com.instinctappsv8.koshari.ui.CardStatementScreen

/**
 * Phase 1 shell with the first real screen: the card statement view (F-003/F-070).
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
                    CardStatementScreen(repo = store)
                }
            }
        }
    }
}
