// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.ux

/**
 * System L-147: the tasks of the car screen from the review of 06.12.2026 (menu.md, section 2) - their way now, the taps
 * before and now, the limit. The click paths check each tested count ([Taps.done]); the summary writes them all down.
 * Limit 3 where a proposal promised three (V3, V6), 2 for the visible split (V5), else 5. System L-148 took V1 back (no
 * settings, no sound in "Bereiche"): those go through the app overview, where both come first.
 */
internal object UxTasks {
    /** [test]: "Class.method" of the click path, empty when a JVM test cannot play it ([note] says why). */
    class Task(val id: String, val name: String, val way: String, val before: Int?, val after: Int, val limit: Int,
               val test: String = "", val note: String = "")

    val all = listOf(
        Task("A16", "Musik öffnen", "Noten-Zeichen", 1, 1, 5, "BarUxTest.a16MusicOpensWithOneTap"),
        Task("A17", "Titel überspringen", "Weiter", 1, 1, 5, "BarUxTest.a17NextAndPause"),
        Task("A17p", "Pause", "Pause", 1, 1, 5, "BarUxTest.a17NextAndPause"),
        Task("A18", "Wiedergabeliste wählen", "Bereiche → Audio → Durchsuchen → Liste → Titel", 6, 5, 5, "",
            "System I-198 (10.12.2026): die zuletzt gehörten Listen über der Audio-Kachel entfielen auf Wunsch (dort nur Apps); " +
                "Durchsuchen braucht MediaBrowser, nicht im JVM-Test; geprüft ist das Merken des Reiters (MusicUxTest.browseKeepsTheTab)"),
        Task("A19n", "Album wählen (neu, Reiter gemerkt)", "Bereiche → Audio → Durchsuchen → Album → Titel", 6, 5, 5, "",
            "Durchsuchen braucht MediaBrowser, nicht im JVM-Test; geprüft ist nur das Merken des Reiters (MusicUxTest.browseKeepsTheTab)"),
        Task("A20", "Musik-App wechseln", "Bereiche → Wisch hoch auf Audio → App", 3, 3, 5, "AreasUxTest.a20OtherMusicApp"),
        Task("A21", "Split Navi + Audio (sichtbarer Weg)", "Bereiche → Ansichten (Lesezeichen) → Navi + Audio", 2, 3, 5, "BarUxTest.a21SplitChip",
            "V5; L-152: im Lesezeichen-Menü statt eigenem Chip; Kachel ziehen (2) und Geste (1) bleiben"),
        Task("A21g", "Split Navi + Audio (Geste)", "Noten-Zeichen lange drücken", 1, 1, 5, "BarUxTest.a21SplitByLongPress", "bleibt als Abkürzung"),
        Task("A21f", "Split beenden, Karte im Vollbild", "Balken an den Rand ziehen", 2, 1, 5, "BarUxTest.a21DrawnToTheEdge",
            "L-149; vorher Bereiche → Navi + Audio"),
        Task("A21p", "Split beenden, Player im Vollbild", "Balken an den anderen Rand ziehen", 2, 1, 5, "BarUxTest.a21DrawnToTheOtherEdge",
            "L-149; vorher Bereiche → Audio"),
        Task("A22", "Split-Seiten tauschen", "Balken antippen → Seiten tauschen", 1, 2, 5, "BarUxTest.a22SwapSides",
            "L-150: Knopf auf dem Balken (5 s sichtbar) statt Doppeltipp/Wischen"),
        Task("A23", "Gespeicherte Ansicht aufrufen", "Bereiche → Ansichten (Lesezeichen) → Ansicht", 3, 3, 5, "ViewsUxTest.a23SavedView",
            "L-152: Lesezeichen über der Dashboard-Kachel statt eigener Kachel"),
        Task("A24", "Favorit anrufen", "Bereiche → Wisch hoch auf Messenger|Telefon → Name", 3, 3, 5, "",
            "Favoriten brauchen ContactsContract, nicht im JVM-Test"),
        Task("A26", "Anruf annehmen", "Annehmen", 1, 1, 5, "BarUxTest.a26AnswerCall"),
        Task("A27", "Anruf beenden", "Anrufzeichen → Auflegen", 2, 2, 5, "BarUxTest.a27EndCall"),
        Task("A28", "Nachricht vorlesen lassen", "Bereiche → Messenger → Person → Vorlesen", 4, 4, 5, "AreasUxTest.a28ReadMessageAloud",
            "V5: ungelesen-Zahl an der Messenger-Kachel, auch bei Navi vorne"),
        Task("A29", "Nachricht beantworten", "Bereiche → Messenger → Person → Antworten → (sprechen) Senden", 5, 5, 5,
            "AreasUxTest.a29AnswerMessage", "Antworten und Senden nicht im JVM-Test (Mikrofon)"),
        Task("A30", "Dashboard öffnen", "Bereiche → Dashboard", 2, 2, 5, "AreasUxTest.a30Dashboard"),
        Task("A31", "Kino + YouTube öffnen (geparkt)", "Bereiche → Kino → YouTube", 3, 3, 5, "CinemaUxTest.a31CinemaParked"),
        Task("A32", "YouTube neben die Karte", "Bereiche → Kino → YouTube → Neben die Karte", 4, 4, 5, "CinemaUxTest.a32BesideTheMap"),
        Task("A33", "Android-App öffnen (geparkt)", "Bereiche → Apps → Blitzer.de", 3, 3, 5, "AreasUxTest.a33PhoneApp"),
        Task("A36", "Klang-Preset der laufenden Art", "Bereiche → Apps → Mate EQ → Preset", 4, 4, 5, "SettingsUxTest.a36SoundPreset",
            "L-148: Mate EQ vorne in der App-Übersicht"),
        Task("A37", "Klang-Preset für andere Art", "Bereiche → Apps → Mate EQ → Hörbuch → Preset", 5, 5, 5, "SettingsUxTest.a37PresetForAudioBooks",
            "L-148; plus Scrollen"),
        Task("A38", "Beifahrermodus umschalten", "Bereiche → Apps → Einstellungen → Beifahrermodus", 4, 4, 5, "SettingsUxTest.a38PassengerMode",
            "L-148; plus Scrollen"),
        Task("A39", "Tag/Nacht/Farben", "Bereiche → Apps → Einstellungen → Farben-Pille", 4, 4, 5, "SettingsUxTest.a39Colours", "L-148"),
        Task("A40", "Kontrastfarbe", "Bereiche → Apps → Einstellungen → Regler", 4, 4, 5, "SettingsUxTest.a40AccentColour", "L-148"),
        Task("A41", "App aktualisieren (neue Version gefunden)", "Bereiche → Apps → Einstellungen → Herunterladen und installieren", 5, 4, 5,
            "SettingsUxTest.a41NewVersionInFourTaps", "V4: Mate sucht täglich selbst, Zeile oben, Punkt an „Apps“ und „Einstellungen“"),
        Task("A42", "Fehler markieren", "Bereiche → Fehler markieren → (sprechen) Senden", 3, 3, 5, "AreasUxTest.a42MarkFault",
            "Fehler markieren und Senden nicht im JVM-Test (Mikrofon)"),
        Task("A43", "Navi-App wechseln", "Bereiche → Wisch hoch auf Navi → App", 3, 3, 5, "AreasUxTest.a43OtherNaviApp"),
        Task("A44", "Telefon-Sprachassistent", "Mikrofon lange drücken", 1, 1, 5, "BarUxTest.a44PhoneAssistant"),
        Task("A45", "Musik suchen (Tastatur)", "Noten-Zeichen → Suche → tippen → Treffer", 4, 4, 5, "",
            "Suche im Player braucht MediaBrowser, nicht im JVM-Test"),
        Task("A46", "Benachrichtigungen ansehen", "Bereiche → Apps → Benachrichtigungen", 3, 3, 5, "AreasUxTest.a46Notifications"),
        Task("A47", "Track-Aufzeichnung starten", "Bereiche → Apps → Track → Start", null, 4, 5, "TrackUxTest.a47StartTrack", "L-156: danach kein Tipp mehr nötig"),
        Task("B03", "Ansicht anlegen (Navi + Musik)", "im Auto: Bereiche → Ansichten (Lesezeichen) → Lesezeichen mit Plus", 7, 3, 3,
            "ViewsUxTest.b03SaveCurrentView", "V6, L-152; Formular am Tablet bleibt"),
        Task("B22", "App aktualisieren am Tablet", "Einstellungen → App aktualisieren → Herunterladen und installieren", null, 3, 3,
            "UpdateUxTest.b22TabletCard", "V4; vorher nicht möglich; die beiden Taps in der Tablet-App bis zur Seite nicht im JVM-Test"),
    )

    fun of(id: String): Task = all.firstOrNull { it.id == id } ?: error("no task $id in the catalog")
}
