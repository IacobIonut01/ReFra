## What's new in 6.0.0

ReFra 6.0.0 is the biggest release yet. Every main screen is redesigned around floating gallery chrome, the new ReFra photo and video editor becomes the default, and the viewer can now read the text and codes in your photos on the device. Smart search gains a second engine and an optional self-hosted server, people and categories move to new models, and the Library learns to find exact duplicates. Backup & restore now covers the whole app, large libraries and HEIC photos open faster, and the cloud providers get a long list of fixes.

### New Features

- **Expressive redesign** — The timeline, viewer, Library, places, People, Memories, cloud hub, settings, setup wizard, vault and media picker are rebuilt around floating chrome, with a floating rail and side-by-side panes on tablets and foldables
- **Library home** — Albums and Library merge into one editable home. Shortcuts resize by dragging from a 1x1 icon to 2x3 cards, Locations, People and Categories become resizable tiles, and Favorites gets a scrapbook card (#1389, #1401, #1411, #1417, #1459)
- **ReFra photo and video editor** — A full editor with crop, straighten and warp, light and colour tools with curves, HSL and colour wheels, looks, markup with automatic face mosaic, RAW development and a video editor, now the default for photos and videos. Crop adds circle and rounded-square shapes and remembers your last aspect preset (#1396, #1481)
- **Text in photos** — Text in photos is read on the device with downloadable language packs: select it word by word, then copy, share or search for it. Search can find photos by the words in them
- **QR codes and barcodes** — The viewer finds codes in photos and lets you open links, join Wi-Fi, copy numbers and more (#1363)
- **Two smart search engines** — Choose between CLIP and the multilingual EmbeddingGemma 2, which can also index videos
- **Remote inference** — Point Smart search at a self-hosted ReFra Handover server to index and search on stronger hardware, with an automatic fallback to the phone
- **New people models** — Face grouping moves to YuNet and SFace in Balanced and Accurate tiers, smaller and much more accurate than before
- **Categories that fill in** — Categories use calibrated scoring on both engines and learn from the photos you remove from them
- **Exact duplicates** — A Duplicates tile in the Library finds byte-identical photos and videos, suggests which copy to keep and removes nothing without confirmation (#1482)
- **Monthly highlights** — Tapping a month card opens a recap of the month's best photos, its places and everything taken in it
- **Album order and per-album views** — Arrange albums by hand, give each album its own sort and filters, show album names on the cover, and add an album to a collection from its options sheet (#1112, #1357, #1286, #1448)
- **Viewer controls** — Choose the long-press action, put any quick action in the top bar, view panoramas flat, loop every video and use instant side taps (#895, #1394, #1398, #1440)
- **Whole-app backup & restore** — Backups now cover albums, collections, categories, people, metadata, search history, cloud preferences and layout. Restores merge with existing data and keep running in the background
- **Better metadata removal** — Remove all metadata or location only, or pick categories, across JPEG, PNG, WebP, GIF, JPEG 2000, JPEG XL, HEIF, AVIF and video, with every result verified before it is saved
- **Lossless rotation** — JPEGs rotate through EXIF orientation without re-encoding, and bulk rotate shows progress
- **Settings search** — Search every setting from the settings hub (#1453)
- **Timeline shortcuts and selection** — The top bar gets Select, Favorites and selection search, a configurable shortcut slot (Camera included), high-resolution labels on thumbnails and an opt-in Remember filters switch (#1387, #1400, #1407, #1413, #1430, #1461)
- **ISO date formats** — ISO 8601 and RFC 3339 presets for the date format fields (#1464)
- **WebDAV Library folder** — Each WebDAV account can have its own Library folder (#1469)

### Improvements

- **Faster on large libraries** — Albums and the timeline load faster, the fast scroller stays smooth and cached thumbnails decode on several threads (#1519)
- **HEIC and HEIF** — Large HEIC photos open and zoom faster, grids no longer flicker, and HEIF/AVIF files the platform rejects still decode (#1385, #1553, #1558, #1562)
- **Cloud providers** — WebDAV and Nextcloud use the real capture date, WebDAV-only media shows up in search, thumbnails no longer flood the connection, WebDAV backups keep moving after uploads, SMB/NFS handle large originals and JPEG XL, and Immich keeps moved media in sync between albums (#1294, #1295, #1310, #1467, #1468, #1476, #1540, #1552, #1555, #1564)
- **Free Up Space** — Offers recent items, explains why nothing qualified or why newer items were skipped, and checks candidates in parallel (#1470, #1575, #1576)
- **Backup progress** — Backup progress shows as a ring around the ReFra mark (#1577)
- **Smart Scan on cloud libraries** — Smart Scan keeps progressing and gives an honest ETA when the library includes cloud media (#1517)
- **Reorganised settings** — New Gestures, Editors, Security, video playback and code scanning pages, and one Appearance page for the app name and logo (#1419, #1422, #1423, #1424, #1509, #1526)
- **Security hardening** — The cast server only serves the connected receiver, wallpaper URI permissions are no longer forwarded, Wi-Fi rules fail closed when the network name can't be read, and exported editors reject the app's own provider URIs (#1502, #1503, #1504, #1506)
- **Restored data recovery** — Encrypted data restored without its Keystore keys is detected and recovered instead of failing
- **Documentation website** — ReFra now has a documentation site with live previews of every feature

### Bug Fixes

- **Future dates** — Media dated in the future is no longer labelled Today (#1324)
- **Repeat deletes** — Deleting again from the trash dialog is no longer silently ignored (#1321)
- **Editor saves** — The editor asks for write access on the right media URI and saves copies at full resolution (#1314)
- **JPEG XL smoothing** — JPEG XL images honour Disable smoothing (#1311)
- **Copied filenames** — Copying media keeps the original filename (#1358)
- **Bulk vault work** — Large vault operations no longer fail on the work-input size limit, and vault restores stop before storage runs out (#1240, #1567)
- **Offline build crash** — The offline variant no longer crashes at startup (#1384)
- **Old Android versions** — The viewer no longer crashes below Android 13 when it shows a map (#1477)
- **Settings writes** — A pruned Keystore operation no longer crashes settings writes (#1414)
- **Moves and copies** — Moves and copies go through the MediaStore collection that accepts the folder (#745, #875)
- **Sharing** — Sharing a selection declares its real MIME type (#1513)
- **Restored favorites** — Restored favorites match against the full library (#1494)
- **Locked albums** — Biometric errors show when moving or copying into a locked album, and the move uses the selection taken at tap time (#1458, #1514)
- **Predictive back** — The fade on predictive back is back (#1527)
- **Fake barcodes** — Textured photos no longer show fake GS1 DataBar codes (#1539)
- **PIN keypad** — The whole PIN keypad stays on the unlock page (#1533)
- **Video details** — Frame rates and quoted strings render correctly, and videos without a MediaStore duration are treated as videos (#1542, #1548)
- **Immich motion photos** — Immich motion-photo videos stay out of the trash and read-only accounts are respected (#1544)
- **Edited folder** — Edited copies save to a translated Edited folder (#1565)
- **New screenshots** — New screenshots and downloads appear at the top of the timeline right away (#1449)
- **Viewer reopening** — A new viewer no longer reopens the previous viewer's photo (#1475)
- **Selections** — Selection mode stays open after Deselect all, and the last grid row stays clear of the selection bar (#1432, #1433)
- **Scan for people** — The Scan for people button works again (#1386)
