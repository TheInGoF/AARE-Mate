# Language library

Every text Mate shows or says stands in the language library, never in the code. A text is changed only there,
in every language at once.

| What | Where | Base (English) | German |
|---|---|---|---|
| Screens, messages, head-up display words (`hud_*`) | Android resources, one file per part: `strings.xml` (car screen, tablet app, AARE base), `strings_navi.xml`, `strings_music.xml`, `strings_sound.xml`, `strings_speech.xml`, `strings_dash.xml`, `strings_link.xml`, `strings_trips.xml` | `app/src/main/res/values/` | `app/src/main/res/values-de/` (same file names) |
| Voice control: command words and spoken answers (`say_*`) | `app/src/main/resources/app/idmate/mate/language/` | `commands-en.json` | `commands-de.json` |

The language Mate uses follows the device (`Language.code`): German on a German device, English, the base, on any
other. Speech recognition (Whisper) and the place search ask in that language too.

## Listening and speaking per language

`Language.speech(lang)` lists per language the Whisper models offered (the first is set up first) and the first voice;
`Voices.ALL` holds the voices with their language. The phone app offers the device language's models and voices side by
side; with more than one model on the device the user marks the one Mate listens with (`Settings.asrModel`).

| Language | Whisper (download) | Voices (Piper unless noted) |
|---|---|---|
| English | `base.en` English only, the most exact (160 MB); `base` multilingual (160 MB) | high first: Lessac high (US, first), Ryan high (US), Cori high (GB), LJSpeech high (US); then medium: Lessac, Ryan, HFC (US), Alba, Northern English (GB) |
| German | `base` (160 MB) | high first: Thorsten hoch (first), Dii hoch, Miro hoch; then Thorsten, Eva, Kerstin, Karlsson (Ramona only where already on the device); Kokoro Thorsten and Kerstin (on the device only) |

Mate as the tablet's speech engine for other apps answers in the chosen voice's language. The high voices come first
(the medium and low ones sound hardly better than the tablet's own voice). Mate computes the next sentence while one
plays (Dii hoch on the S6 Lite: computing 0.2 x the speech's length); a voice slower than its speech would start once
its second sentence is ready.

## Rules

- A new text: an entry with the same name in **every** language file. Names that are not translated (product names)
  get `translatable="false"` and stand in the base file only.
- Placeholders (`%s`, `%1$s`, `%d`) the same in every language.
- Head-up display words (`hud_*`): at most nine characters.
- The voice files: the same commands in the same order and the same `words` keys in every language.

## The check

The unit tests keep the languages level and fail with a list of what is missing:

- `StringsParityTest`: same entries (same count), same placeholders, same number of list items in every
  `values-<language>/`, each entry in the file of the same name as in English; prints the count per language.
- `VoiceCommandsEnTest.everyLanguageHasEveryCommandAndAnswer`: the voice files against the German one.
- `HudTextTest.everyLanguageFits`: the head-up display words fit the line.
- `LanguageSpeechTest`: every language has Whisper models and voices of its own to choose from.

```
./gradlew :app:testDebugUnitTest --tests net.prototux.aare.StringsParityTest
```

## Another language

1. Copy the `values/strings*.xml` files to `values-<language>/` (without the `translatable="false"` entries) and
   translate them.
2. Copy `commands-en.json` to `commands-<language>.json` and translate the words people say and the answers.
3. Add the language to `Language.SUPPORTED` and `Language.SPEECH` (Whisper models, first voice), its voices to
   `Voices.ALL` with `lang`, and the language to the list in `VoiceCommandsEnTest`.
4. Run the tests.

Not yet in the library: the navigation's spoken directions come from the route server in German and are read with
German patterns (`NaviSpeaker`); in English they need the route server's English and English patterns first.
