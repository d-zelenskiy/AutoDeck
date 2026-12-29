# Changelog

## Alpha (unreleased)

- Reconnect stability: fixed `ForegroundServiceStartNotAllowedException` crash when a USB accessory attach intent arrived while `MainActivity` was not resumed; foreground service start is now deferred until resumed, with a safe fallback on exception.
- Updates: local debug builds on alpha now see alpha pre-releases (and are not offered an identical stable version); downloaded update APKs are validated before install (ZIP entry CRC/size, package name, and signing certificate matching the installed app), and corrupted downloads are deleted with a clear retryable error instead of reaching the package installer.
- Spatial Glass launcher theme for the auto-starting F-Auto car launcher: new "Spatial Glass" style in the theme picker with tinted dark/light glass modes, a full-window procedural spatial map backdrop (real GPS speed/bearing and active trip/phone guidance route), and glass rail, bottom bar, dashboard cards, app tiles and settings chrome. Hosted navigation maps/SurfaceViews keep an opaque safe path; no fake speed limit/POI. Existing styles are unchanged.
- Video (Android Auto / Car Apps over CarbitLink USB AOA): follow-up fixes for frame-aware ADB backlog cleanup (avoids truncating multi-chunk frames), adaptive bitrate ignoring idle traffic and resetting the drop baseline on stream boundaries, pull queue increased from 2 to 4, one-shot keyframe request, and SPS/PPS reset on keyframe overflow recovery.
- Video (Android Auto / Car Apps over CarbitLink USB AOA): reduced macroblock ("square") artifact recovery time by lowering the H.264 keyframe interval from 3 s to 1 s, clearing stale queued/backlogged frames during recovery, and resending SPS/PPS before the recovery keyframe.
- First launch (fresh install / clear data): when standalone Car Apps is the default mode, setup no longer blocks on Android Auto; Android Auto developer-mode and server steps are shown only when Android Auto is required.
- Settings: moved the theme picker from the main Settings screen to Advanced settings; Advanced settings now follows the app's day/night mode and launcher palette.
- Diagnostics: added an "Upload log" action that uploads the latest log to a public paste service, copies the public link to the clipboard, and shows it in a dialog.
