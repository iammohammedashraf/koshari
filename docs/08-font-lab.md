# 8. Font comparison prototype

Throwaway Android lab in the private repo, branch `phase0/font-lab` (https://github.com/iammohammedashraf/koshari/tree/phase0/font-lab). It is not Koshari. It shows six pairings A to F as Latin plus Arabic text with amounts, dates, minus signs, columns and the Arabic and Western digit sets. The Compose lab now builds and renders on an Android 14 emulator (CI run 46751780064). The pictures show fonts A, E, F on page 1, The final run (CI run 46753311477) is clean and is the real Android test (Android 14 emulator at 1080x2340, 420 dpi, the size class of a Galaxy A55; not your actual phone). The pictures below are Chrome renderings of the same fonts and are not what Android will draw, so the final choice waits for the emulator images and for your A55.

Measured facts (font files audited by script):
- Metropolis (public domain): Latin digits have different widths (357 to 683 units) and there is no fixed-width digit feature. It **fails the column-alignment rule** for money.
- IBM Plex Sans Arabic (OFL-1.1): Latin digits are all the same width (600), weights 400 to 700.
- Plus Jakarta Sans static files keep the fixed-width digit feature.
- Poppins, Readex Pro, Cairo: no fixed-width digits.
- Tajawal: no 600 weight and lacks 2 of 6 checked Arabic punctuation marks. Readex looks large and Cairo heavy.
- No Arabic font tested has fixed-width Arabic-Indic digits.
- A text bug appears in plain right-to-left strings: the minus sign ends up after the number and dates reorder. Wrapping amounts in Unicode isolates and using the true minus sign fixes it. The app will do this in one formatting function.
- Compose cannot fall back per script across font files, so the lab styles each script separately and does not edit or merge fonts (merging would raise the OFL reserved-name issue).

Provisional recommendation: **F** (Plus Jakarta Sans plus IBM Plex Sans Arabic) or **E** (Plex only). Your first choice A works visually but needs Plex Latin digits for amounts to align.

![A vs E](AE.png)

![B vs F](BF.png)

![C vs D](CD.png)



## Android results (page 1 and page 2; A left, E middle, F right)

![Android page 1](android-p1.png)

![Android page 2](android-p2.png)

What the Android render shows:
- Amount columns: in E and F the Western digits line up in a straight column (+18,500.00, -6,200.00, -1,245.50). In A (Metropolis for Latin) the digits are visibly uneven in width, as the font audit predicted.
- All three render Arabic cleanly. Plex Arabic is the same in A and E. In F the Latin part is Plus Jakarta Sans, a little rounder and more open.
- The bug is confirmed on Android: in plain right-to-left strings the minus sign lands after the number (e.g. "1,245.50-" and the Eastern digit lines). The isolate-plus-true-minus line at the bottom of page 1 renders correctly ("-1,245.50"). So one formatting function that wraps every amount is a hard requirement.
- Eastern (Arabic-Indic) digits are not fixed-width in any option. Default amounts should stay Western digits, with Eastern digits as an option.
- Mixed Arabic and English lines (merchant names, Fawry+, CIB-4411) render without broken shaping.

Recommendation: **F (Plus Jakarta Sans for Latin, IBM Plex Sans Arabic for Arabic)**: fixed-width digits, clean Arabic, a friendlier Latin face than E. E is the fallback if you want a single family. A is not recommended because of uneven digit widths. Final choice is yours. Please also glance at it on your A55; the emulator cannot show real-screen sharpness.

**DECIDED 2026-12-02 (Telegram 46678760): F. Plus Jakarta Sans + IBM Plex Sans Arabic, Western digits as the default. The final rendering check on your A55 happens later, before release.**
