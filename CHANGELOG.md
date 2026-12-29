# Changelog

## Alpha (unreleased)

- Video (Android Auto / Car Apps over CarbitLink USB AOA): reduced macroblock ("square") artifact recovery time by lowering the H.264 keyframe interval from 3 s to 1 s, clearing stale queued/backlogged frames during recovery, and resending SPS/PPS before the recovery keyframe.
- First launch (fresh install / clear data): when standalone Car Apps is the default mode, setup no longer blocks on Android Auto; Android Auto developer-mode and server steps are shown only when Android Auto is required.
- Settings: moved the theme picker from the main Settings screen to Advanced settings; Advanced settings now follows the app's day/night mode and launcher palette.
- Diagnostics: added an "Upload log" action that uploads the latest log to a public paste service, copies the public link to the clipboard, and shows it in a dialog.
