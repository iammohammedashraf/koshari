package com.instinctappsv8.koshari.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.data.KoshariDatabase
import com.instinctappsv8.koshari.data.LedgerStore
import com.instinctappsv8.koshari.ledger.AccountKind
import java.io.File
import java.io.FileOutputStream
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Renders the new-account form (F-001) in both locales, on a card and on a pay-later account.
 * A card shows the limit and the two cycle days; a pay-later account shows the cycle days and no
 * limit field, which is a screen rule a logic test cannot prove. Test-only; nothing ships.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AddAccountScreenshotTest {

    private fun store(): LedgerStore = LedgerStore(
        Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(), KoshariDatabase::class.java,
        ).allowMainThreadQueries().build(),
    )

    private fun render(name: String, kind: AccountKind = AccountKind.CARD) {
        val repo = store()
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        activity.setContent {
            MaterialTheme {
                Surface {
                    AddAccountScreen(
                        repo = repo,
                        today = java.time.LocalDate.of(2027, 1, 1),
                        initialKind = kind,
                        onCreated = {},
                        onCancel = {},
                    )
                }
            }
        }
        repeat(30) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        val view: View = activity.window.decorView
        val width = 1080
        val height = 1500
        view.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
        )
        view.layout(0, 0, width, height)
        shadowOf(Looper.getMainLooper()).idle()
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        val out = File("build/reports/screenshots/$name.png")
        out.parentFile?.mkdirs()
        FileOutputStream(out).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        check(out.length() > 0) { "screenshot $name was not written" }
    }

    @Test
    @Config(qualifiers = "en-rGB")
    fun add_account_english() = render("add-account-en")

    @Test
    @Config(qualifiers = "ar-rEG")
    fun add_account_arabic() = render("add-account-ar")

    @Test
    @Config(qualifiers = "en-rGB")
    fun add_account_paylater_english() = render("add-account-paylater-en", AccountKind.PAYLATER)

    @Test
    @Config(qualifiers = "ar-rEG")
    fun add_account_paylater_arabic() = render("add-account-paylater-ar", AccountKind.PAYLATER)
}
