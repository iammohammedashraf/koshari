package com.instinctappsv8.koshari.fontlab

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private fun fam(vararg f: Pair<Int, Int>) =
    FontFamily(f.map { (w, r) -> Font(r, FontWeight(w)) })

private val metropolis = fam(400 to R.font.metropolis_400, 500 to R.font.metropolis_500, 600 to R.font.metropolis_600, 700 to R.font.metropolis_700)
private val plexAr = fam(400 to R.font.plexar_400, 500 to R.font.plexar_500, 600 to R.font.plexar_600, 700 to R.font.plexar_700)
private val plexLat = fam(400 to R.font.plexlat_400, 500 to R.font.plexlat_500, 600 to R.font.plexlat_600, 700 to R.font.plexlat_700)
private val jakarta = fam(400 to R.font.jakarta_400, 500 to R.font.jakarta_500, 600 to R.font.jakarta_600, 700 to R.font.jakarta_700)
// Tajawal has no 600 file: 600 deliberately maps to the 700 file to show the gap.
private val tajawal = fam(400 to R.font.tajawal_400, 500 to R.font.tajawal_500, 600 to R.font.tajawal_700, 700 to R.font.tajawal_700)
private val readex = fam(400 to R.font.readex_400, 500 to R.font.readex_500, 600 to R.font.readex_600, 700 to R.font.readex_700)
private val poppins = fam(400 to R.font.poppins_400, 500 to R.font.poppins_500, 600 to R.font.poppins_600, 700 to R.font.poppins_700)
private val cairo = fam(400 to R.font.cairo_400, 500 to R.font.cairo_500, 600 to R.font.cairo_600, 700 to R.font.cairo_700)

private data class Pair2(val name: String, val latin: FontFamily, val arabic: FontFamily)

private val pairs = mapOf(
    "A" to Pair2("A. Metropolis + IBM Plex Sans Arabic", metropolis, plexAr),
    "B" to Pair2("B. Plus Jakarta Sans + Tajawal", jakarta, tajawal),
    "C" to Pair2("C. Metropolis + Readex Pro", metropolis, readex),
    "D" to Pair2("D. Poppins + Cairo", poppins, cairo),
    "E" to Pair2("E. IBM Plex Sans Arabic (Latin + Arabic)", plexLat, plexAr),
    "F" to Pair2("F. Plus Jakarta Sans + IBM Plex Sans Arabic", jakarta, plexAr),
)

private fun isArabic(c: Char) = c in '\u0600'..'\u06FF' || c in '\u0750'..'\u077F' || c in '\uFB50'..'\uFDFF' || c in '\uFE70'..'\uFEFF'

/** Per-script font runs: Arabic-block characters use the Arabic family, everything else the Latin family.
 *  Neutrals (space, punctuation) follow the previous strong run. ASCII digits always use the Latin family. */
private fun runs(text: String, p: Pair2): AnnotatedString = buildAnnotatedString {
    var cur = p.latin
    var start = 0
    val sb = StringBuilder()
    fun flush() { if (sb.isNotEmpty()) { withStyle(SpanStyle(fontFamily = cur)) { append(sb.toString()) }; sb.clear() } }
    for (c in text) {
        val want = when {
            isArabic(c) -> p.arabic
            c.isLetterOrDigit() -> p.latin
            else -> cur
        }
        if (want !== cur) { flush(); cur = want }
        sb.append(c)
    }
    flush()
}

private fun east(s: String) = s.map { when (it) { in '0'..'9' -> '\u0660' + (it - '0'); ',' -> '\u066C'; '.' -> '\u066B'; else -> it } }.joinToString("")
private const val LRI = "\u2066"
private const val PDI = "\u2069"
private const val MINUS = "\u2212"

@Composable
private fun T(text: String, p: Pair2, size: Int, weight: Int = 400, rtl: Boolean = false, tnum: Boolean = false, modifier: Modifier = Modifier, align: TextAlign = TextAlign.Start, naive: FontFamily? = null) {
    val style = TextStyle(
        fontSize = size.sp, lineHeight = (size * 1.35f).sp, fontWeight = FontWeight(weight),
        textDirection = if (rtl) TextDirection.Rtl else TextDirection.Content,
        textAlign = align, color = Color(0xFF111111),
        fontFeatureSettings = if (tnum) "tnum" else null,
        fontFamily = naive,
    )
    if (naive != null) Text(text, style = style, modifier = modifier) else Text(runs(text, p), style = style, modifier = modifier)
}

@Composable
private fun H(s: String) = Text(s.uppercase(), fontSize = 10.sp, color = Color(0xFF777777), modifier = Modifier.padding(top = 12.dp, bottom = 3.dp))

private val rows = listOf(
    Triple("Salary", "+18,500.00", "01/12"), Triple("Rent / الإيجار", "-6,200.00", "01/12"),
    Triple("Fawry+ instalment", "-1,245.50", "01/12"), Triple("كارفور Carrefour", "-842.75", "01/12"),
    Triple("Gam3ya / جمعية", "-2,000.00", "01/12"), Triple("Transfer fee", "-5.00", "01/12"),
    Triple("Electricity bill فاتورة الكهرباء", "-312.40", "01/12"), Triple("Loan interest", "-1,100.10", "01/12"),
)

@Composable
private fun Table(p: Pair2, eastern: Boolean, fixed: Boolean, tnum: Boolean) {
    CompositionLocalProvider(LocalLayoutDirection provides if (eastern) LayoutDirection.Rtl else LayoutDirection.Ltr) {
        Column(Modifier.fillMaxWidth()) {
            for ((name, amt, date) in rows) {
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    var d = if (eastern) east(date) else date
                    var a = if (eastern) east(amt) else amt
                    if (fixed) { a = LRI + a.replace("-", MINUS) + PDI; d = LRI + d + PDI }
                    T(d, p, 12, modifier = Modifier.width(54.dp))
                    T(name, p, 14, rtl = eastern, modifier = Modifier.weight(1f))
                    T(a, p, 14, tnum = tnum, align = TextAlign.End)
                }
            }
        }
    }
}

@Composable
private fun Lab(key: String, page: Int) {
    val p = pairs[key] ?: pairs.getValue("A")
    Column(Modifier.fillMaxSize().background(Color.White).verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 12.dp)) {
        Text(if (key == "N") "N. Naive: Latin family only, Arabic left to system fallback" else p.name + "   [page ${page + 1}/3]", fontSize = 12.sp, color = Color(0xFF555555))
        when (page) {
            0 -> {
                H("Display amount, Western")
                T("EGP 1,234,567.89", p, 32, 700, tnum = true)
                H("Display amount, Eastern digits (Arabic locale)")
                T(east("1,234,567.89") + " ج.م", p, 32, 700, rtl = true)
                H("Weights 400 / 500 / 600 / 700")
                for (w in listOf(400, 500, 600, 700)) T("Balance الرصيد 12,450.00", p, 17, w)
                H("Mixed Arabic + English (RTL)")
                T("تم دفع قسط Valu لشراء iPhone 15 Pro بمبلغ " + east("4,250.00") + " ج.م من حساب CIB-4411", p, 15, rtl = true)
                T("الرصيد: -1,245.50 EGP (Fawry+ #A-22)", p, 15, rtl = true)
                H("Same line with isolates + U+2212 (proposed fix)")
                T("الرصيد: " + LRI + MINUS + "1,245.50" + PDI + " EGP (Fawry+ #A-22)", p, 15, rtl = true)
            }
            1 -> {
                H("Western, tabular figures requested (tnum)"); Table(p, false, false, true)
                H("Western, default figures"); Table(p, false, false, false)
                H("Eastern digits RTL, plain strings"); Table(p, true, false, true)
                H("Eastern digits RTL, isolates + U+2212"); Table(p, true, true, true)
            }
            else -> {
                H("Long Arabic with diacritics, 16sp, line height 1.35")
                T("مَصْرُوفَاتُ الْمَنْزِلِ وَالْمُسْتَلْزَمَاتُ الشَّهْرِيَّةُ الْخَاصَّةُ بِالْأُسْرَةِ", p, 16, rtl = true)
                H("Same, line height 1.0 (clipping stress)")
                Text(runs("مَصْرُوفَاتُ الْمَنْزِلِ وَالْمُسْتَلْزَمَاتُ الشَّهْرِيَّةُ", p), style = TextStyle(fontSize = 16.sp, lineHeight = 16.sp, textDirection = TextDirection.Rtl))
                H("Small caption 11sp")
                T("Updated 01/12/2026 • آخر تحديث " + east("01/12/2026") + " • 12 transactions", p, 11)
                H("Dense numerals 12sp, Western vs Eastern")
                T("0123456789  ·  " + east("0123456789"), p, 12, tnum = true)
                H("Naive FontFamily (Latin family only), Arabic text")
                T("Balance الرصيد " + east("12,450.00"), p, 16, naive = p.latin)
                H("Per-script runs (this lab's approach)")
                T("Balance الرصيد " + east("12,450.00"), p, 16)
            }
        }
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val key = intent.getStringExtra("pair") ?: "A"
        val page = intent.getIntExtra("page", 0)
        setContent { Lab(key, page) }
    }
}
