# Zeiterfassung (Android)

Einfache Stempeluhr: Knopf drücken → Zeitstempel wird gespeichert. Kein Hintergrunddienst, kein Timer, nichts zählt hoch.

## Download
Fertige APK (immer aktuell): `apk/Zeiterfassung.apk` in diesem Branch.

## Aktualisieren
Ab Version 1.9 wird jede APK mit demselben Schlüssel (`app/zeiterfassung.keystore`) signiert.
Neue Versionen lassen sich daher einfach über die alte installieren – die Daten bleiben erhalten.
Den Schlüssel nicht löschen oder austauschen, sonst klappt das Aktualisieren nicht mehr.

## Installieren
1. Ordner in **Android Studio** öffnen (File → Open → Ordner `Zeiterfassung`).
2. Gradle-Sync abwarten (lädt Android-Plugin und SDK 35 einmalig herunter).
3. Handy per USB (Entwicklermodus + USB-Debugging) anschließen → ▶ **Run**.
   Oder: Build → Build App Bundle(s)/APK(s) → Build APK(s) → APK aufs Handy kopieren und installieren.

Voraussetzung: Android 8.0 oder neuer.

## Funktionen
- **Grün = Einstempeln, Rot = Ausstempeln** – in der App und im Widget.
- **Widget** „Stempeluhr“: lange auf den Homescreen drücken → Widgets → Zeiterfassung. Zeigt den letzten Stempel; Tipp auf den Text öffnet die App.
- **Manuell eintragen**: ganze Arbeitszeit (Beginn + Ende) oder einzelne Ein-/Aus-Stempel, beliebiges Datum.
- **Urlaub, halbe Urlaubstage, Gleitzeittage**: über „+ Manuell eintragen“ (Urlaub auch als Zeitraum –
  es werden nur Arbeitstage markiert) oder im Tagesdetail. Urlaub wird mit dem Tages-Soll gutgeschrieben,
  ein halber Tag mit dem halben Soll; ein Gleittag zählt 0 h und verbraucht so Überstunden.
  Die Statistik zeigt Saldo, genommene Urlaubstage und Gleittage; der CSV-Export hat eine Spalte „Abwesenheit“.
- **Verlauf**: zuerst nur Monate. Monat antippen → Wochen, Woche antippen → Tage. Überall stehen Summe,
  Plus/Minus des Zeitraums und klein der Gesamtsaldo (Stand Monatsende / Wochenende / Tag bzw. heute).
- **Startsaldo** (Einstellungen): Datum + Saldo, z. B. „ab 01.12.2026: +12:30“. Ab diesem Tag zählt jeder Tag dazu,
  frühere Tage gehen nicht in den Gesamtsaldo ein.
- **Stempel korrigieren**: jeden Stempel antippen (✎) – auf der Startseite unter „Heute“, im Tagesdetail
  (Tag im Verlauf antippen) oder den letzten Stempel über die Statuszeile bzw. die Zeile unter den Widget-Knöpfen.
  Im Korrektur-Fenster lassen sich Ein/Aus, Datum und Uhrzeit ändern oder der Stempel löschen.
- **Automatische Pause**: Schieberegler „Gesetzliche Pausenregelung“ in den Einstellungen (Standard: an) –
  mehr als 6 h → 30 min, mehr als 9 h → 45 min. Ausgeschaltet lassen sich eigene Regeln anlegen
  („ab X h → Y min“, beliebig viele); es gilt jeweils die höchste überschrittene Grenze.
  Selbst gestempelte Pausen (Aus … Ein) werden angerechnet, es wird also nicht doppelt abgezogen.
- **Pause abschalten**: Schieberegler „Auto-Pause heute“ auf dem Startbildschirm, für andere Tage der Schalter im Tagesdetail.
- **Statistik**: diese Woche (Ist/Soll, noch offen), aktueller Monat und letzte 6 Monate
  (Summe, Ø pro Tag, Ø pro Woche – jeweils mit Plus/Minus zum Soll). Abschnitte ohne Daten werden ausgeblendet.
- **Einstellungen (⚙)**: Wochenarbeitszeit (z. B. 40 oder 38,5) und Arbeitstage pro Woche → Tages-Soll.
  Im Verlauf steht pro Tag das Plus/Minus.
- **Alte Daten übernehmen** (in den Einstellungen ⚙, braucht man meist nur einmal):
  - **CSV/Excel (.xlsx)**: Die App sucht eine Kopfzeile mit „Datum“ + „Beginn/Start/Von/Kommen“ + „Ende/Bis/Gehen“.
    Ohne Kopfzeile nimmt sie pro Zeile das erste Datum und die zwei Uhrzeiten danach. Altes .xls bitte als .xlsx/.csv speichern.
  - **Zettel abfotografieren / Foto aus der Galerie**: Texterkennung direkt auf dem Gerät (ohne Internet).
    Pro Zeile werden Datum, Beginn und Ende gesucht; „24.11.“ ohne Jahr wird ergänzt, „8:00-16:30“ getrennt.
  - Vor dem Übernehmen kommt immer eine Vorschau: jede Zeile antippen zum Korrigieren oder Entfernen.
    Tage, die schon Einträge haben, können übersprungen oder ersetzt werden.
- **CSV-Export**: dieser Monat / letzter Monat / alles. Semikolon-getrennt mit UTF-8-BOM, öffnet sich direkt in Excel.
  Spalten: Datum; Wochentag; Beginn; Ende; Brutto; Pause gestempelt; Pause automatisch; Netto; Netto dezimal; Auto-Pause deaktiviert; Stempel – plus eine Summenzeile.

## Regeln der Auswertung
- Ein + Aus ergeben einen Arbeitsblock. Doppeltes „Ein“ oder „Aus“ ohne Gegenstück wird ignoriert (bleibt aber sichtbar zum Korrigieren).
- Schichten über Mitternacht zählen zum Tag des Einstempelns.
- Ein noch offener Block (eingestempelt, nicht ausgestempelt) wird erst nach dem Ausstempeln gezählt.

Daten liegen lokal in einer SQLite-Datenbank auf dem Gerät.
