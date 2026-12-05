package com.instinctappsv8.koshari

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import com.instinctappsv8.koshari.data.LedgerStore
import com.instinctappsv8.koshari.data.openKoshariDatabase
import com.instinctappsv8.koshari.settings.PrefsSettingsStore
import com.instinctappsv8.koshari.settings.SettingsLocales
import com.instinctappsv8.koshari.ui.KoshariApp
import com.instinctappsv8.koshari.ui.LocalSettings
import com.instinctappsv8.koshari.ui.theme.KoshariTheme

/**
 * Phase 1 shell: the account list and the card statements, reached from one navigation bar.
 *
 * The database is opened here with the committed migration chain, so an upgraded install migrates
 * rather than throwing. No INTERNET, no cloud backup: the store is the only data source
 * (docs/04-threat-model.md).
 *
 * Settings are read before the first composition, because the theme, the language and the digit rule
 * all decide what that composition draws. On API 32 and below the language is applied to the
 * resources in attachBaseContext, which is why the store is readable from a context rather than
 * from the database.
 */
class MainActivity : ComponentActivity() {

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(SettingsLocales.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val settingsStore = PrefsSettingsStore(applicationContext)
        val store = LedgerStore(openKoshariDatabase(applicationContext))
        setContent {
            val settings by settingsStore.settings.collectAsState()
            CompositionLocalProvider(LocalSettings provides settings) {
                KoshariTheme(settings = settings) {
                    Surface(modifier = Modifier.fillMaxSize()) {
                        KoshariApp(
                            repo = store,
                            defaultCashAccountName = getString(R.string.default_cash_account),
                            settingsStore = settingsStore,
                            onLanguageChanged = {
                                SettingsLocales.apply(applicationContext, settings.language)
                                if (SettingsLocales.needsManualRecreate()) recreate()
                            },
                        )
                    }
                }
            }
        }
    }
}
