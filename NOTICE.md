# Notice / Hinweis

## English

**Mate** is a fork of [AARE](https://github.com/prototux/AARE) (Android Auto Reverse Engineering) by prototux and
its contributors. AARE provides Mate's base: the Android Auto protocol, the USB and Wi-Fi link to the head unit, the
video and touch path, the host for Android Auto apps (templates) and the media bridge.

Everything else is Mate's own development by **Ingo Fredersdorf**, written from November 2026 on (some of its files
still hold parts of AARE, see the table): the car interface
(control bar, areas, split view, dashboard), Mate Navi (guidance, charge planning, vehicle model, places, map server),
Mate Music, the sound system (DSP, equalizer presets, level matching), speech, the cinema for other apps, the phone app,
and the connections to the IDmate server and the IDTelemetry stick.

Copyright © 2026 Ingo Fredersdorf for Mate's own code. Copyright of the parts taken from AARE stays with their authors.

**Licences from version 2.5.32 (29 November 2026) on:**

- Mate's own code: **AGPL-3.0-or-later** (see [LICENSE](LICENSE)). Its files carry
  `SPDX-License-Identifier: AGPL-3.0-or-later` and `SPDX-FileCopyrightText: 2026 Ingo Fredersdorf`.
- Files that hold parts of AARE: **GPL-3.0-or-later** (see [LICENSE-GPL-3.0](LICENSE-GPL-3.0)), with both copyright
  lines. Files without an SPDX line (among them `aap/` and `headunit/`) come from AARE or are build files and are
  under the GPL-3.0-or-later.
- Both licences allow their code to be combined into one program (section 13 of each); each part keeps its licence.
- Mate up to version 2.5.31 was licensed as a whole under the GPL-3.0-or-later; those versions stay so.

Other licences for Mate's own code, also commercial ones, can only be granted by its author, Ingo Fredersdorf, on
request.

Since 2.5.38 the folder shows it: Mate's own code lies in `app/src/main/java/app/idmate/mate/`
(AGPL-3.0-or-later); AARE's files and files that still hold lines from AARE lie in `app/src/main/java/net/prototux/aare/`
(GPL-3.0-or-later). See `docs/code-map.md`.

Share of own code, by part (non-empty lines, compared file by file with AARE 1.4.0+58, commit `5d932ae`; common lines
such as closing brackets count for AARE, so the shares of own code are rather too low than too high):

| Part | Lines | Own |
|---|---:|---:|
| Mate interface (control centre): bar, areas, dashboard, speech, cinema, phone app | 13,880 | 89 % |
| Mate Navi: guidance, charge planning, vehicle model, places, map server | 17,921 | 100 % |
| Mate Music | 2,828 | 100 % |
| Mate Sound: DSP, equalizer presets, level matching | 1,932 | 91 % |
| Connections: IDmate server, IDTelemetry stick | 2,692 | 100 % |
| Android Auto base (from AARE): protocol, USB/Wi-Fi link, video, template host, media bridge | 37,304 | 14 % |

## Deutsch

**Mate** ist ein Fork von [AARE](https://github.com/prototux/AARE) von prototux und Mitwirkenden. AARE liefert den
Unterbau: das Android-Auto-Protokoll, die Verbindung per USB und WLAN zum Auto, Bild und Touch, den Baukasten für
Android-Auto-Apps und die Medien-Brücke.

Alles andere ist Eigenentwicklung von **Ingo Fredersdorf** ab November 2026 (einzelne Dateien darin enthalten noch
Teile von AARE, siehe Tabelle): die Oberfläche im Auto (Bedienleiste,
Bereiche, geteilte Ansicht, Dashboard), Mate Navi (Führung, Ladeplanung, Fahrzeugmodell, Ziele, Kartenserver), Mate
Musik, das Klangsystem (DSP, Equalizer-Presets, Audioangleich), Sprache, das Kino für fremde Apps, die Telefon-App und
die Anbindungen an den IDmate-Server und den IDTelemetry-Stick.

Copyright © 2026 Ingo Fredersdorf für den eigenen Code von Mate. Das Urheberrecht an den Teilen aus AARE bleibt bei
deren Urhebern.

**Lizenzen ab Version 2.5.32 (29. November 2026):**

- Mates eigener Code: **AGPL-3.0-or-later** (siehe [LICENSE](LICENSE)). Diese Dateien tragen
  `SPDX-License-Identifier: AGPL-3.0-or-later` und `SPDX-FileCopyrightText: 2026 Ingo Fredersdorf`.
- Dateien mit Teilen aus AARE: **GPL-3.0-or-later** (siehe [LICENSE-GPL-3.0](LICENSE-GPL-3.0)), mit beiden
  Copyright-Zeilen. Dateien ohne SPDX-Zeile (darunter `aap/` und `headunit/`) stammen aus AARE oder sind Bau-Dateien
  und stehen unter der GPL-3.0-or-later.
- Beide Lizenzen erlauben, ihren Code in einem Programm zusammenzuführen (jeweils § 13); jeder Teil behält seine Lizenz.
- Mate bis Version 2.5.31 stand als Ganzes unter der GPL-3.0-or-later; diese Versionen bleiben es.

Andere Lizenzen für Mates eigenen Code, auch kommerzielle, vergibt nur sein Urheber, Ingo Fredersdorf, auf Anfrage.

Seit 2.5.38 zeigt es der Ordner: Mates eigener Code liegt in `app/src/main/java/app/idmate/mate/`
(AGPL-3.0-or-later); die Dateien von AARE und Dateien, die noch Zeilen aus AARE enthalten, liegen in
`app/src/main/java/net/prototux/aare/` (GPL-3.0-or-later). Siehe `docs/code-map.md`.

Anteil eigener Code je Teil (nicht leere Zeilen, Datei für Datei verglichen mit AARE 1.4.0+58, Commit `5d932ae`;
allgemeine Zeilen wie schließende Klammern zählen für AARE, die eigenen Anteile sind also eher zu niedrig als zu hoch):

| Teil | Zeilen | Eigen |
|---|---:|---:|
| Mate-Oberfläche (Steuerzentrale): Bedienleiste, Bereiche, Dashboard, Sprache, Kino, Telefon-App | 13.880 | 89 % |
| Mate Navi: Führung, Ladeplanung, Fahrzeugmodell, Ziele, Kartenserver | 17.921 | 100 % |
| Mate Musik | 2.828 | 100 % |
| Mate Klang: DSP, Equalizer-Presets, Audioangleich | 1.932 | 91 % |
| Anbindungen: IDmate-Server, IDTelemetry-Stick | 2.692 | 100 % |
| Android-Auto-Unterbau (aus AARE): Protokoll, USB/WLAN, Bild, Baukasten, Medien-Brücke | 37.304 | 14 % |
