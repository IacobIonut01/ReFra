## What's new in 6.0.1

ReFra 6.0.1 is a follow-up to 6.0.0. RAW photos now open on the camera's own preview, with a Full RAW switch for the developed image, and very large JPEG XL files open without running out of memory. WebDAV, Nextcloud and ownCloud libraries start on your backup folders, and Simplified Chinese is fully translated. The viewer loads its full-size image again, and this release fixes crashes in video export, background work, the editor and the Offline & cache screen, plus cloud reconnect and merged-album loading.

### New Features

- **RAW preview and Full RAW** — RAW photos open on the camera's embedded JPEG preview, and zoom stays on that same image. A Full RAW pill under the date switches to a full develop of the sensor data, which is developed at full resolution only when you zoom in. The choice is remembered. CR3 and RAF files now preview at full size, and CR3 files appear in the library when all-files access is on
- **Very large JPEG XL files** — A streaming JPEG XL decoder with disk-backed tiled zoom opens photos over 16,384 px or hundreds of megabytes without running out of memory (#1602)
- **Library scope for WebDAV-family accounts** — New WebDAV, Nextcloud and ownCloud accounts show only their backup folders in the library. Existing accounts are asked once, and the Library folder picker is also in Backup options (#1620)
- **Simplified Chinese** — The Simplified Chinese translation is complete across the app and the editor (#1614)

### Improvements

- **Sharper viewer** — The viewer loads its full-size image for every photo instead of stopping at the 600 px preview, follows rotation, unfolding and window resizes, and stays within Android's bitmap limit on very large external displays
- **Smoother RAW browsing** — Each RAW file is read once and the preview is sized to the screen, which cut janky frames when swiping between RAW photos from about 12% to under 4%
- **Server video dates** — Videos on a server sort by their capture date (#1624)
- **Smart Scan stays in the background** — A Smart Scan that Android restarts after a force stop continues as a background job instead of a foreground service (#1589)
- **Faster startup** — App startup no longer opens the database for the local people provider (#1538)
- **Platform updates** — Compose 1.13, Android Gradle Plugin 9.5.3, Gradle 9.9.4 and other dependency updates

### Bug Fixes

- **Rotated video export** — Exporting a rotated video with the hardware encoder no longer crashes the app (#1630)
- **SMB/NFS JPEG XL thumbnails** — Folders of large JPEG XL files on SMB and NFS no longer run out of memory while making thumbnails (#1587)
- **Background work timeouts** — The app no longer crashes when Android stops a long background task after its daily foreground time limit (#1611)
- **Cloud reconnect** — Accounts whose server was down reconnect from Retry, Sync now or when you return to the app (#1609)
- **Large merged albums** — Albums merged from more than about 80 subfolders load instead of loading forever (#1606)
- **Home brand mark** — The ReFra mark on the home bars is sharp again (#1605)
- **Action editors** — An action swiped away in the viewer or selection action editor can be added back (#1593)
- **NFS permissions** — Folders and files created on NFS get 0755/0644 permissions instead of 0000 (#1619)
- **JPEG XL actions** — JPEG XL files can be favorited, trashed, renamed, edited and indexed by Smart Scan without all-files access (#1600)
- **Blend & opacity** — Opening Blend & opacity no longer closes the editor, and layer frames stay on the photo when zoomed (#1597)
- **Offline & cache** — The Offline & cache screen no longer crashes while an offline download runs (#1588)
- **WebDAV names** — Album and file names from WebDAV servers that omit a display name are decoded properly (#1590)
