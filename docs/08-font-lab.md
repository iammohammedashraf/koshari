# 8. Font comparison prototype

Throwaway Android lab in the private repo, branch `phase0/font-lab` (https://github.com/iammohammedashraf/koshari/tree/phase0/font-lab). It is not Koshari. It shows six pairings A to F as Latin plus Arabic text with amounts, dates, minus signs, columns and the Arabic and Western digit sets. The Compose lab now builds and renders on an Android 14 emulator (CI run 46751780064). The pictures show fonts A, E, F on page 1, but an emulator pop-up (System UI isn't responding, a CI emulator hiccup) covers the lower half, so **the Android test is not finished**: a rerun that dismisses the pop-up is still needed before a font is chosen (your instruction, Telegram 46575898). The pictures below are Chrome renderings of the same fonts and are not what Android will draw, so the final choice waits for the emulator images and for your A55.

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


Android emulator, page 1: A (left), E (middle), F (right). Top half is readable, the dialog is an emulator artefact.

![Android run](android-run3.png)
