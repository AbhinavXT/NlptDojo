# NlptDojo

Android app for the [N5 Dojo](https://github.com/AbhinavXT/jlpt-dojo) JLPT trainer, offline. It shows the dojo page in a WebView and adds what a browser file can't do:

- **Watch**: learn from anime and other videos. Pick a video plus its Japanese subtitles and get word-by-word romaji and furigana, dictionary forms, grammar notes and meanings (kuromoji + JMdict, bundled).
- Japanese (and English, for hands-free review prompts) audio through the phone's text-to-speech, with an end-of-speech signal so hands-free review and read-aloud can pace themselves.
- The microphone for shadowing, the pitch accent drill and recordings (asked the first time you record).
- The Android file picker for videos, subtitles and progress import. Export saves through the system save dialog.
- Fullscreen video, Back button navigation, progress kept on the device.

## Build

The page and dictionary come from the jlpt-dojo repo, cloned next to this one (`../../jlpt-dojo` by default, or pass `-PdojoDir=…`):

```sh
cd ../../jlpt-dojo && python3 n5-dojo/build.py && python3 n5-dojo/dict_build.py
cd - && ./gradlew assembleDebug
```

Every build copies `n5-dojo.html` and `dist/dict/` into `app/src/main/assets/` (generated, not committed).

## Release

Push a tag and GitHub Actions builds a signed APK and attaches it to a GitHub Release:

```sh
git tag v1.0.0 && git push origin v1.0.0
```

It needs four repository secrets: `KEYSTORE_BASE64` (`base64 -i release.jks`), `KEYSTORE_PASSWORD`, `KEY_ALIAS` and `KEY_PASSWORD`. See `.github/workflows/release.yml`. Keep the keystore safe: Android only installs updates signed with the same key.

## Data and licences

The APK bundles **JMdict** (© EDRDG, [EDRDG licence](https://www.edrdg.org/edrdg/licence.html), CC BY-SA 4.0, via scriptin/jmdict-simplified), **kuromoji.js** (Apache-2.0) with the **IPADIC** dictionary (© NAIST), and the dojo's own data (KANJIDIC, KanjiVG, Tatoeba). Full list: [jlpt-dojo ATTRIBUTION.md](https://github.com/AbhinavXT/jlpt-dojo/blob/main/n5-dojo/src/data/ATTRIBUTION.md). The same credits appear in the app under Settings → About the data.
