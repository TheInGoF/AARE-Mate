# Code map

Where to find what in the app module (`app/src/main/java`). Two roots:

| Root | What | Licence |
|---|---|---|
| `net/prototux/aare/` | AARE, the base: Android Auto protocol session, USB/Wi-Fi, video and touch, the host for Android Auto apps, the media bridge - and every file that still holds lines from AARE (e.g. `ui/MainActivity.kt`, `host/CarRuntime.kt`). Paths as in AARE, so AARE's changes can be taken over (`docs/upstream.md`). | GPL-3.0-or-later |
| `app/idmate/mate/` | Mate's own code, one folder per part. The parts are the apps Mate is to be split into later (base, Mate interface, Navi, Music, Sound, connections). | AGPL-3.0-or-later |

## Mate's parts (`app/idmate/mate/`)

| Folder | What | Main files |
|---|---|---|
| `core/` | base: storage places, token vault, memory watch, geo sums, the car's smooth way between two positions, Shizuku shell, moved class names | `Storage`, `Memory`, `GeoMath`, `CarMotion`, `ShizukuShell`, `MovedComponents` |
| `theme/` | Mate's look: its colours (from `res/values/mate_colors.xml`) | `Mate` |
| `language/` | everything per language: the language Mate uses, regional clock times, pronunciation for the voices, the navigation's phrases; the voice command words in `app/src/main/resources/app/idmate/mate/language/` (screen texts: `res/values-<language>/`, see `docs/language-library.md`) | `Language`, `Clock`, `Pronounce`, `NaviPhrases` |
| `debug/` | diagnosis: fault note, recorders, what the car's models see kept in small files (`ModelBook`), the screen's thread watched, battery and power for the log, test hooks of the car screen | `FaultMark`, `CarRecorder`, `MainWatch`, `BatteryWatch`, `ShellDebug` |
| `shell/` | the car screen: bar, areas, split, switcher, cinema, calls | `IdmateShell`, `ShellControls`, `ShellSwitcher`, `ShellSplit`, `ShellCinema`, `TvRemote` (apps made for a television: Mate as their remote) |
| `phone/` | parts of the tablet app (its pages are in `net/prototux/aare/ui/Settings*.kt`): home panels, backup and transfer | `MateTransfer`, `PanelArt` |
| `dash/` | the dashboard: map, range, values, IDmate Auto's drawing | `CarDashboard`, `DashMap`, `DashPainter`, `CarStage` |
| `speech/` | speech output and recognition on the device, voices, dictation, the assistant | `LocalTts`, `Voices`, `Dictation`, `VoiceAssistant` |
| `trips/` | logbook and charging book | `TripDetector`, `LogbookPage`, `ChargesUi` |
| `carlink/` | Mate's own additions to the link with the car: car Wi-Fi login and internet, pairing, Bluetooth, power, Shizuku start, head-up display text | `PortalLogin`, `InternetWatch`, `CarPairing`, `SelfAdb`, `HudText` |
| `navi/map/` | Mate Navi's screen: `MateNaviScreen` puts it together; its state and plain steps (`NaviScreenState`), planning (`NaviPlanning`), going on with a trip (`NaviGoOn`, `NaviTripRules`), changes on the way (`NaviGuiding`), the effects (`NaviTripEffects`, `NaviGuideEffects`, `NaviCameraEffects`) and its parts (`NaviMap`, `NaviTurnArea`, `NaviPanels`, `NaviTripTiles`, `NaviHints`); map style, tiles (`PackFirst`: the packages on the device before the map server), region packs, menus | `MateNaviScreen`, `NaviScreenState`, `NaviPlanning`, `MapStyle`, `RegionPacks`, `NaviMenu` |
| `navi/route/` | routing session, routes, stops, resume, the trip from IDmate, trip plan, the way's time as shown, the times learned on its roads (`LearnedTimes`), leaving the route for the log (`NaviOffRoute`); what goes to the map server's collecting point (`CollectingPoint`) | `NaviSession`, `NaviTripPlan`, `NaviStops`, `NaviWayTime`, `IdmatePlan`, `TripRules` |
| `navi/guide/` | guidance in the background (`NaviKeep` with `NaviKeepWatch`, `NaviKeepWarnings`, `NaviKeepTraffic`, `NaviKeepClosures`, `NaviKeepCharge`), maneuvers, announcements, speed and limits, arrival; signs corrected by the driver (`SignFixes`, `SignFixCard`) | `NaviKeep`, `NaviManeuver`, `NaviSpeaker`, `NaviLimits` |
| `navi/traffic/` | traffic messages (`NaviIncidents` reads and places them), closures, flow tiles, the day's calls (`TomTomBudget`); the speeds really driven, for the collecting point | `NaviTraffic`, `NaviClosures`, `NaviFlowTiles`, `DrivenPace` |
| `navi/search/` | search, places, destinations | `NaviSearch`, `Places`, `NaviDestination` |
| `navi/charge/` | charge planning: chargers, chain, rolling plan, speeds | `ChargePlanner`, `ChargeChain`, `ChargeRolling`, `ChargerIndex` |
| `navi/vehicle/` | vehicle model: energy, heights, weather, preheating; the model data as a file | `EnergyModel`, `ChargeEnergy`, `NaviPreheat`, `VehicleModels`, `ModelExport`, `ModelRecords` |
| `music/` | Mate Music: Plex, offline, shuffle - one media app among others; what Android Auto asks of it in `MusicCallback`; voice wishes in `MusicVoice`, the level per title in `MusicLevel`, subscribed lists without a net in `MusicOffline` | `MusicService`, `MusicCallback`, `MusicVoice`, `MusicLevel`, `MusicOffline`, `Plex`, `Offline` |
| `sound/` | Mate Sound: equaliser, measuring, presets, loudness, fades | `CarEq`, `CarSound`, `Loudness` |
| `track/` | the app Track: laps found in the positions, drag values, power at the road | `LapFinder`, `DragMeter`, `TrackRecorder`, `TrackScreen` |
| `link/` | connections: IDmate server (read API, logbook, plans) and IDTelemetry stick, IDmate Auto (the car app behind the dashboard) | `VehicleHub`, `Telemetry`, `ReadApi`, `StickLink`, `ServerLogbook` |
| `link/send/` | the car's values on to IDmate over MQTT with TLS, in the stick's format: rows picked (`RowCapture`), kept sealed (`SendQueue`), sent and confirmed (`SendLoop`, `MqttLink`); the page is `phone/TelemetryPage` | `SendService`, `SendSource`, `StickTelegram`, `SendConfig` |
| `link/obd/` | Mate's own questions to the car through an ELM327 module, only while Android Auto is connected: what is asked and how it is read (`ObdQuery`), the module's language (`ElmTalk`), when it may be asked (`ObdLink`), the lines (`BluetoothPorts`); chosen on `phone/TelemetryModule` | `ObdLink`, `ElmTalk`, `ObdQuery`, `ObdModule` |

`media/` (AARE) is not `music/`: `media/` is the player on the car screen for every media app (Spotify,
podcasts, Mate Music); `music/` is Mate Music, one source for it.

## Outside the app code

| Folder | What |
|---|---|
| `scripts/` | `build.sh` (finds a JDK, runs Gradle), `headunit.sh` (Mate through the desktop head unit) |
| `aap/`, `headunit/` | AARE's protocol module and desktop head unit |
| `kartenserver/` | the map server stack (names as on the server) |
| `docs/` | this map, notes, release notes, screenshots |

## Rules

- A new file of Mate's own goes into `app/idmate/mate/<part>/`; a file with lines from AARE stays under
  `net/prototux/aare/`. Tests lie in the same folder below `app/src/test/java`.
- A part uses only the parts below it: base (`core`, `theme`, `language`, `debug`) → `sound`, `speech`, `music`, `link` →
  `navi`, `carlink`, `trips`, `dash` → `shell` and `phone` on top. `BoundaryTest` checks this and the licence
  per folder; the few known crossings are listed there with their reason.
- Texts: `res/values/strings.xml` and one file per part (`strings_navi.xml`, `strings_music.xml` ...), German
  in the same file names below `values-de/` (`docs/language-library.md`).
- Android keeps some classes by name (car apps in saved views, jobs, the chosen speech recognizer). When such a
  class moves, add it to `MovedComponents.MOVED`.
