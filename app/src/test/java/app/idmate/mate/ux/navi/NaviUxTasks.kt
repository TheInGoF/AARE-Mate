// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.ux.navi

import app.idmate.mate.ux.UxTasks.Task

/**
 * System L-147: Mate Navi's tasks from the review of 06.12.2026 (menu.md, section 2, A01-A15) - their way now, the taps
 * before and now, the limit. The click paths check each count ([naviDone]); NaviUxSummaryTest writes them all down.
 * Limit 3 where V2 promised three (A12, A12v), else 5.
 */
internal object NaviUxTasks {
    val all = listOf(
        Task("A01", "Navigation zu gespeichertem Ort (Zuhause)", "Ziel → Zuhause → Navigation starten", 3, 3, 5,
            "NaviDestinationUxTest.a01Home", "oder 15 s warten (2 Taps)"),
        Task("A01p", "Navigation zu angepinntem Ort", "Ziel → Bäckerei am Markt → Navigation starten", 3, 3, 5, "NaviDestinationUxTest.a01Pinned"),
        Task("A02", "Navigation zu Ort aus eigener Liste (Arbeit)", "Ziel → Arbeit → Ort → Navigation starten", 4, 4, 5, "NaviDestinationUxTest.a02OwnList"),
        Task("A03", "Navigation zu gesuchter Adresse (Tastatur)", "Ziel → Tastatur → Adresse tippen → Treffer → Navigation starten", 5, 5, 5,
            "NaviDestinationUxTest.a03Address", "Tippen als ein Schritt (Zählregel); der Text kommt über die Test-Naht wie getippt, Treffer aus den eigenen Orten"),
        Task("A04", "Navigation zu Schnelllader", "Ziel → Schnelllader → Ladesäule → Navigation starten", 4, 4, 5, "NaviDestinationUxTest.a04FastCharger"),
        Task("A05", "Letztes Ziel erneut", "Ziel → Letzte Ziele → Eintrag → Navigation starten", 4, 4, 5, "NaviDestinationUxTest.a05Recent"),
        Task("A06", "Unterbrochene Fahrt fortsetzen", "Fortsetzen → Navigation starten", 2, 2, 5, "NaviDestinationUxTest.a06Resume",
            "Review zählte 1; die Vorschau kommt dazwischen (startet nach 15 s auch allein)"),
        Task("A07", "Zwischenstopp Raststätte (während Führung)", "Reiseplan › → Zwischenziel hinzufügen → Raststätten → Treffer → Navigation starten",
            5, 5, 5, "NaviGuidingUxTest.a07RestStopOnTheWay", "V5: „Reiseplan ›“ jetzt sichtbar; Karte lange drücken → Als Zwischenziel bleibt (2–3, nicht im JVM-Test)"),
        Task("A07p", "Zwischenstopp angepinnter Ort (während Führung)", "Reiseplan › → Zwischenziel hinzufügen → Bäckerei am Markt → Navigation starten",
            4, 4, 5, "NaviGuidingUxTest.a07PinnedStop"),
        Task("A08", "Ladestopp herausnehmen", "Reiseplan › → Ladestopp entfernen", 2, 2, 5, "NaviGuidingUxTest.a08DropChargingStop"),
        Task("A09", "Ladeziel an einem Ladestopp ändern", "Reiseplan › → Ladestopp → 80 %", 3, 3, 5, "NaviGuidingUxTest.a09ChargeLevel"),
        Task("A10", "Anderen Lader für einen Ladestopp", "Reiseplan › → Ladestopp → Alternativen anzeigen → Station → Nehmen", 5, 5, 5,
            "NaviGuidingUxTest.a10OtherCharger"),
        Task("A11", "Routenoptionen vor dem Start", "Ziel → Routenoptionen → Autobahnen meiden", 3, 3, 5, "NaviDestinationUxTest.a11OptionsBeforeTheStart",
            "keine Neuberechnung (es wird noch nicht geführt)"),
        Task("A12", "Routenoptionen während der Führung", "Reiseplan › → Routenoptionen → Autobahnen meiden", 4, 3, 3,
            "NaviGuidingUxTest.a12OptionsWhileGuiding", "V2: Menü-Ebene entfällt; die Route wird 1,5 s nach dem letzten Schalter neu berechnet (vorher gar nicht)"),
        Task("A12v", "Routenoptionen während der Führung (Viertel-Split)", "Reiseplan › → Routenoptionen → Autobahnen meiden", 4, 3, 3,
            "NaviGuidingUxTest.a12QuarterSplit", "V2: auch im Viertel-Split alle vier Knöpfe (zwei mal zwei); „Mehr“ nur, wenn der Plan noch schmaler ist"),
        Task("A13", "Ziel ändern während der Führung", "Reiseplan › → Ziel ändern → Zuhause → Navigation starten", 4, 4, 5,
            "NaviGuidingUxTest.a13ChangeDestination"),
        Task("A14", "Navigation beenden", "Reiseplan › → Beenden", 2, 2, 5, "NaviGuidingUxTest.a14EndFromThePlan",
            "V2: vorher über das Menü 3; Karte antippen → Navigation beenden bleibt 2 (a14EndFromTheMap)"),
        Task("A14k", "Navigation beenden (Karte)", "Karte → Navigation beenden", 2, 2, 5, "NaviGuidingUxTest.a14EndFromTheMap",
            "die Karte ist im Test ein Platzhalter, der wie die echte die Knöpfe zeigt"),
        Task("A15", "Navi-Ansage stumm schalten", "Karte → Laut → Kurz → Nur Warnungen", 4, 4, 5, "NaviGuidingUxTest.a15MuteTheVoice",
            "ein Knopf im Kreis: Laut → Kurz → Nur Warnungen → Stumm"),
        Task("A16", "Falsches Tempolimit-Schild korrigieren", "Schild → richtiges Schild", null, 2, 3, "NaviGuidingUxTest.a16CorrectTheSign",
            "L-027: ohne Schild auf der Karte ein Tap auf das Tempo"),
    )

    fun of(id: String): Task = all.firstOrNull { it.id == id } ?: error("no task $id in the navigation's catalog")
}
