## What's new in 6.0.2

ReFra 6.0.2 is a bug-fix release. Full-size saves from the editor are much faster, videos that can't play now say why, and the timeline scrollbar reaches both ends of the library. It also fixes vault items going missing, a crash in the category editor, stale thumbnails after rotating a photo, broken Samsung HEIC grid cells, backup dates and several smaller problems.

### Improvements

- **Faster full-size saves** — The editor reads the source photo once and spreads the work over every core. Saving a copy of a 9248×6936 JPEG with an exposure change took 3 s instead of 92 s on a Pixel 6, and saves with large Mosaic strokes no longer sit at 12% for minutes (#1642)
- **Unplayable videos** — When a video can't play, such as a 10-bit H.264 MKV, the viewer says why and offers Retry and Open with. A decoder that fails to start now falls back to the next one for the format (#1650)
- **Timeline scrollbar** — The scrollbar reaches the first and last items, is grabbed by its handle instead of a wide strip that blocked the grid, and stays visible for 3 seconds after scrolling (#1616, #1365)
- **OCR language packs** — A pack that has its recognizer but lacks the shared text finder or text direction files says which files it still needs, and Download fetches only those (#1652). In release builds, Pack list and download links opens the list for that build's own version (#1536)
- **Smaller offline NoML builds** — Offline NoML APKs no longer carry the ONNX runtime: about 32 MB less for arm64 and about 132 MB less for the universal APK. These builds have no text recognition; Offline WithML keeps it
- **Play Store builds** — Play Store builds no longer record debug logs and startup tracing, so shared logs are no longer filled with startup telemetry (#1651)

### Bug Fixes

- **Vault items** — A photo hidden in more than one vault stays in each of them instead of disappearing from the first (#839). Hide in vault from a selection opens vault setup when you have no vault yet
- **Category editor** — Editing categories no longer runs out of memory on large libraries (#1649), and saving a category, changing its sensitivity or resetting categories starts a visible rescan right away instead of waiting for the charger (#1290)
- **Rotated photos** — After rotating a photo from the selection bar or the viewer, the grid, month cards and viewer all show the new orientation, also after a restart (#1646)
- **Samsung HEIC grid** — 64 MP HEIC photos no longer show black blocks or misplaced slices in a 2-column grid (#1644)
- **Backup dates** — Photos backed up to WebDAV, SMB or NFS keep their local original's date instead of appearing under Today (#1375)
- **Set as wallpaper** — When the default wallpaper cropper declines a photo, the app uses the device's preinstalled cropper instead of showing "no app available" (#1584)
- **Developer mode** — Developer mode stays off after you disable it, and the Developer row stays hidden until you unlock it again (#1581)
- **People birthdays** — People without a birthday show "Add a birthday" again instead of an empty chip (#1230)
- **Map tiles** — A CARTO basemap key entered in settings now replaces the built-in key, so maps showing "API key expired" tiles can use your own, and the setting is shown whenever maps are on (#1532)
- **Crash reports** — Each crash writes one complete log, and the crash prompt no longer offers empty "Uncaught exception" reports (#1653)
- **Thumbnail errors** — Photos trashed or deleted while the grid loads no longer log thumbnail errors that offered a bug report (#1647)
