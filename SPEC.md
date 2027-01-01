# Fernie Cam Widget — Spec

## Purpose
Single-purpose Android app for Sean's Pixel 10 Pro: a home-screen widget showing the
live Fernie Fox Hotel webcam (Fernie, BC — faces SW over Hwy 3 / Elk River toward the
Lizard Range), refreshed automatically, tap to open the live stream page.

## Frame source (discovered 2026-12-04, verified live)
- The hotel page embeds an **Angelcam** player (camera public id `9kyzn42ey4`,
  numeric id `121292`). Angelcam exposes **no public snapshot/JPEG endpoint**
  (all candidate snapshot URLs probed → 404).
- The Angelcam iframe page (`https://v.angelcam.com/iframe?v=9kyzn42ey4`) contains an
  **HLS playlist URL** (`https://e1-na8.angelcam.com/cameras/121292/streams/hls/playlist.m3u8?token=<JWT>`,
  token lifetime ~2 h). The playlist's first segment is a black "loading" slate;
  seeking ~14 s in yields the real 1920×1080 live frame.
- **Chosen mechanism: server-side frame extraction.** A GitHub Actions scheduled
  workflow (every 15 min) in this repo runs `scripts/grab_snapshots.py`
  (streams configured in `streams.json`; per-stream `<id>.jpg`/`<id>.json` plus
  `index.json` are published):
  fetch iframe page → extract fresh playlist URL → fetch playlist → download the
  newest real "video" MPEG-TS segments (the window also contains a black
  "loading" slate segment; in-playlist seeking proved unreliable because
  discontinuities reset timestamps) → extract one frame → downscale to 960 px
  wide JPEG → force-push as the single commit on the orphan `snapshot` branch
  (`snapshot.jpg` + `snapshot.json` with the capture timestamp taken from the
  segment's own timestamp). Near-black frames (mean luma < 40; slate ≈ 16, real
  night frame ≈ 97) are rejected so a dead camera never overwrites a good frame.
  The widget then only ever downloads one small JPEG — battery-friendly, no HLS
  stack in the app, and a dead token can never break the widget.
- Verified 2026-12-04 10:59 UTC: script exit 0, frame captured 15 s before wall
  clock (night IR view, snow on Hwy 3), mean luma 96.3.

## Server streams (streams.json)
All sources are **genuine live video feeds** — Sean's standing rule for this
app (Dec 4, 2026): no periodic-still cameras. Verified live Dec 4, 2026:
- `fernie-fox` — Fernie Fox Hotel, Angelcam HLS (see above).
- `fernie-golf` — Fernie Golf Club IP camera, direct motion-JPEG
  (`http://184.68.127.82:89/mjpg/video.mjpg`); the frame's burned-in clock
  runs on UTC (the camera's own setting). Grabber kind `mjpeg`.
- `pass-powderkeg` — Pass Powderkeg SnowCam (Blairmore, AB), a Google Nest
  public share (`video.nest.com/embedded/live/xoH5x41WHn`). The site's
  SnowCam page links only to the Nest embed; frames come from the camera's
  live HLS: the Nest public-token API
  (`video.nest.com/api/dropcam/cameras.get_by_public_token`) returns
  `live_stream_host` + `uuid`, and the playlist
  `https://<host>/nexus_aac/<uuid>/playlist.m3u8?public=<token>` is live
  video (the still-image `get_image` endpoint 403s headless clients and is
  not used). Grabber kind `hls`, resolver `nest`. Night frames are IR and
  very dark (mean luma ~33), so this stream sets `min_luma: 20`.
- `lethbridge-water-tower` — Lethbridge Water Tower camera (Securcom
  CityCams, via HDOnTap stream 529396). The HDOnTap page embeds a signed
  Wowza HLS playlist (`live.hdontap.com/hls/.../playlist.m3u8?t=…&e=…`);
  the resolver re-reads the page each run for a fresh token. Grabber kind
  `hls`, resolver `hdontap`.
- `whoop-up-drive` — Whoop-Up Drive, Lethbridge. **Live-feed test applied:**
  the City of Lethbridge's official Whoop-Up traffic cameras are
  stills-only (one image every 2 minutes, per the City's own release) and
  were **rejected**. The stream used instead is the independent
  westlethbridgeweather.com camera (Pemmican Lodge, PTZ, live since 2012),
  whose player is HDRelay: the resolver calls the HDRelay player-profile
  API for the live `streamUrl` (`east.hdrelay.io/.../index.m3u8`) — genuine
  live HLS video. Pre-dawn frames are dark (mean luma ~39), so this stream
  sets `min_luma: 25`.
- The grabber also tolerates flaky provider APIs: plain fetches retry once,
  and JSON fetches retry up to 4 times and accept a complete JSON document
  recovered from an IncompleteRead partial body (HDRelay's chunked
  responses lose their terminator through some proxies).
- **vc6 additions (Dec 7, 2026, Sean's request — Hwy 3 corridor cams):**
  the original five are genuine live video; the corridor expansion admits
  *refreshing-still* feeds (grabber kind `image`) where the image
  demonstrably republishes — each verified live Dec 7, 2026 (content hash
  changed between fetches minutes apart and/or the server `Last-Modified`
  was seconds old), then proven end-to-end through the snapshot pipeline:
  - `turtle-mountain-south-peak` / `turtle-mountain-bellevue` — Alberta
    Geological Survey monitoring cams over the Frank Slide
    (`static.ags.aer.ca/files/turtleMountain/…`).
  - `fernie-alpine-griz` (fecam6), `fernie-alpine-cedar-bowl` (fecam1),
    `fernie-alpine-lizard-bowl` (fecam8), `fernie-alpine-white-pass`
    (fecam11) — Fernie Alpine Resort (RCR) cams via `secure.skircr.com`,
    labels taken from skifernie.com's mountain-cam page.
  - **Verified live but NOT addable with this pipeline** (checked Dec 7,
    2026; revisit if the grabber's hosting ever changes): Alberta 511
    Hwy 3 cams (Cowley `Cctv/213`, Lundbreck `Cctv/53`, Crowsnest border
    `Cctv/208/209/210`) — live from a residential connection (hash +
    Last-Modified fresh) but **403 from the GitHub Actions runners**
    (datacenter-IP block; browser UA + Referer made no difference), and
    DriveBC cams (Morrissey Junction `cameras/60.jpg`, Cranbrook
    `cameras/213.jpg`) — `images.drivebc.ca` does not resolve from the
    runners. NAV CANADA MetCam TM19 (Coleman / Crowsnest Pass Airport,
    W + SE views) is live on the MetCam site but its old `dawc_images`
    URLs now return the site's JS-app shell — no stable feed URL. The
    St. Eugene (Cranbrook) cam is a CamStreamer/YouTube embed only — no
    direct feed. The HDOnTap snapshot Sean linked for the Lethbridge
    Water Tower is stream 529396 — already in the app.
  - `grab_image` now sends a browser UA + the stream's page as Referer
    (helps strict image hosts; it did not lift the 511 datacenter block).
- **vc7 change (Dec 7, 2026, Sean's ruling — honest still labelling):**
  the six vc6 `image` cams were presented in the picker exactly like the
  five true streams ("▶ LIVE" badge, "tap picture for live stream"),
  which was wrong — they are still photos that republish periodically,
  with no live video. Sean's call: keep the six, labelled honestly.
  vc7 threads the streams.json `kind` through the grabber (published in
  each `<id>.json` and in `index.json`) into the app's `CamStream`
  (`isStillPhoto` when kind = `image`; a missing kind defaults to live
  for pre-vc7 indexes). In the picker, a still's row badge reads
  "📷 STILL PHOTO" (amber) instead of "▶ LIVE", its sub-line reads
  "Still photo — updates periodically", the preview caption reads
  "still photo, updates periodically (no live video)", the preview
  never attempts live playback for a still, and tapping a still opens
  its source page rather than the live player. True streams are
  unchanged, as is the back-navigation rule (picker is root → "Leave
  Fernie Cam?" prompt).
- **vc12 change (Dec 17, 2026, Sean accepted the "live snow" Idea):**
  three of the four Fernie Alpine stills and the St. Eugene cam are
  YouTube live streams — the very thing that made St. Eugene
  un-addable in vc6 is now a supported kind. Grabber kind `youtube`:
  the meta publishes `youtube_id` + `youtube_live`, and the frame is
  YouTube's live thumbnail (`i.ytimg.com/vi/<id>/hqdefault_live.jpg`),
  which YouTube serves only while the stream is live (404 = offline,
  published as `youtube_live: false` via the failure path). Ids,
  verified live + embeddable Dec 17, 2026 (oEmbed titles + yt-dlp
  `is_live`): Griz `MGKJlITiEZA` ("Fernie Griz Fresh Snow"), Lizard
  Bowl `KAMmoKIweUM`, White Pass `rz6_8QU5iBA`, St. Eugene golf
  course view `1w3vDGPofvs` (the resort's second stream, "Front",
  `75_mNQUeTS4`, is not added — one St. Eugene view, per the Idea).
  The app plays them in an embedded YouTube player (YoutubeLive);
  Cedar Bowl stays a still (RCR still + the resort's own Cedar Bowl
  stream were both outside the Idea's four named views). Lizard
  Bowl's `min_luma` drops to 20: the 480×360 live thumbnail is
  letterboxed and its night scene measured 20.9 (a true black slate
  measures ~16).

## Multi-stream behaviour (Sean's requirement, added Dec 4, 2026)
- One widget, **one active stream**. Tapping the widget opens the app's **picker**.
- The app keeps a stream list:
  - **Server streams** — configured in `streams.json` in this repo; the Actions
    grabber publishes `<id>.jpg` + `<id>.json` per stream plus `index.json` on the
    `snapshot` branch. The **Fernie Fox Hotel cam is the preloaded first/default**.
  - **Local streams** — added by Sean in the app (name + URL), stored on-device,
    removable in the picker. A snapshot-image URL gets a live widget frame
    immediately; a webpage URL is a tap-through stream (see conflict note).
- **Picker** (MainActivity): preview of the active stream at top (tap → its live
  page), then the list — thumbnail, name, status; tap a row to make it the
  widget's stream; ▶ LIVE opens that stream's page; ✕ removes a local stream.
- **Known conflict (noted, not hidden):** the frame pipeline is server-side, so a
  stream Sean adds in the app as a *webpage* URL cannot get extracted frames
  until it is also added to the server-side `streams.json` — the app says so on
  the add screen. Direct snapshot-image URLs work fully with no server change.

## App behaviour
- Package `ca.seansarrasin.ferniecam`, minSdk 26, target/compileSdk 35. Native Kotlin.
  vc1/vc2 used **zero third-party dependencies** (HttpURLConnection + platform
  APIs only); vc3 adds AndroidX Media3 (ExoPlayer + HLS + PlayerView) for the
  in-app live player — frame fetching and everything else stays platform-only.
- **Widget** (`FernieCamWidgetProvider`):
  - Downloads the active stream's frame (server: `<id>.jpg` on the `snapshot`
    branch, cache-busted; local: its URL), decodes, centre-crops.
  - Label bar: stream name + capture time (America/Edmonton) and age, from the
    stream's meta JSON; falls back to download time if unavailable.
  - `updatePeriodMillis = 1800000` (30 min — Android's practical floor for
    battery-friendly periodic widget updates). The server refreshes every 15 min,
    so the widget is never more than ~45 min behind, typically ~15–30.
  - Tap anywhere on the widget → opens the picker.
  - Every downloaded frame is cached per-stream in app-private storage; on any
    fetch failure the widget shows the **last good frame** with its original
    timestamp (never blank).
- Permissions: INTERNET only.
- **Live wallpaper (vc2, Sean approved Dec 4, 2026)** — `CamWallpaperService`
  (a `LiveWallpaperService`, chosen over scheduled `WallpaperManager.setBitmap`
  calls: the engine draws only while the wallpaper is visible, so there is no
  wake-up cost with the screen off and no alarm for Doze to defer, and a
  stream switch is picked up immediately instead of at the next scheduled
  set). The wallpaper shows the **active stream's** latest frame,
  centre-cropped to fill the screen (`WallpaperLogic.centerCropSrcRect`),
  refreshed on the widget's ~30 min cadence while visible
  (`WallpaperLogic.shouldFetch` — a stream change always forces a fetch).
  Frames come from the same per-stream disk cache as the widget. Enabled via
  the picker's "Set as wallpaper" button (system live-wallpaper preview).
  Widget behaviour is unchanged.
- **In-app live player (vc3, Sean approved Dec 5, 2026)** — `PlayerActivity`.
  Tapping the picker's preview or a row's ▶ LIVE opens the player for
  **server streams**; user-added (local) streams have no server meta and
  keep opening their web page, as before. The grabber publishes each
  stream's current live-playback URL in its `<id>.json` on the snapshot
  branch — `hls_url` + `hls_fetched_at_utc` for HLS streams, `mjpeg_url`
  for the direct-MJPEG camera — refreshed every grabber run (and refreshed
  in place even when a grab fails after the URL was resolved, so an
  expired token never lingers just because frame extraction hiccuped).
  The player re-reads that JSON when it opens; on a playback error it
  re-reads it **once** and retries, then falls back to opening the
  stream's web page (pre-vc3 behaviour). HLS plays via Media3 ExoPlayer
  (`PlayerView`, standard tap-for-controls); the MJPEG camera plays via a
  small built-in multipart-JPEG reader (`MjpegStreamer` — ExoPlayer has
  no MJPEG support). Player UX is deliberately simple: stream name +
  close button in a top bar, tap toggles controls (HLS) or the top bar
  (MJPEG), no orientation lock (landscape works), screen kept on while
  playing. The cameras are silent; there is no audio handling. The golf
  camera's plain-HTTP feed is the one cleartext exception, scoped by
  `network_security_config.xml` to that camera's IP only.
  - **Per-stream playback matrix (feeds verified live Dec 5, 2026):**
    | Stream | Feed (verified) | In-app playback |
    |---|---|---|
    | Fernie — Fernie Fox Hotel | Angelcam HLS media playlist, H.264 + AAC | ✅ ExoPlayer (HLS) |
    | Fernie Golf Club | multipart/x-mixed-replace MJPEG (`boundary=myboundary`), frame pulled live | ✅ built-in MJPEG reader |
    | Pass Powderkeg | Nest HLS **master** playlist, 1080p H.264 variant (`avc1.77.41`) | ✅ ExoPlayer (HLS) |
    | Lethbridge Water Tower | HDOnTap/Wowza HLS master playlist, H.264 2688×1520 variant | ✅ ExoPlayer (HLS) |
    | Whoop-Up Drive | HDRelay HLS master playlist, H.264 704×480 @ 10 fps | ✅ ExoPlayer (HLS) |
  All five streams play in-app; the page fallback remains for any stream
  whose live URL is missing or fails twice. (This corrects the vc3
  brief's expectation that the Nest and city cams would stay tap-out:
  both expose standard HLS after all — the Nest share resolves to a
  public HLS master playlist, and HDOnTap/HDRelay are ordinary HLS.)
- **Player fixes + live preview (vc4, Sean's reports, Dec 6, 2026)** —
  three vc3 problems fixed and one feature added:
  - **True fullscreen.** vc3's player never hid the system bars and
    kept its title chrome on screen. vc4 enters immersive fullscreen
    on open (status + navigation bars hidden), the chrome starts
    hidden, a tap on the video toggles chrome + system bars together,
    and visible chrome auto-hides after ~3 s. The Media3 controller
    stays usable for HLS.
  - **Golf cam fits the frame.** The MJPEG view used `centerCrop`,
    which zoomed/cropped the picture; it (and every other live view)
    now uses `fitCenter`.
  - **Fernie Fox heals itself.** The Angelcam token lives ~2 h but
    the snapshot workflow effectively runs every ~6–8 h (GitHub
    throttles the 15-min schedule), so the published `hls_url` was
    usually expired (verified Dec 6: HTTP 401) and vc3 bounced to the
    browser. The grabber now also publishes `iframe_url` in the Fox
    meta; when the published link is over 60 min old the app fetches
    the Angelcam iframe page and extracts a fresh playlist itself
    (`AngelcamResolver`, mirroring the grabber's extraction), with one
    more fresh resolve after a playback error before re-reading the
    meta. Final failure shows an **in-app error panel** (Retry /
    Open stream page) — the player never auto-opens the browser.
  - **The picker preview streams live.** The preview at the top of
    the picker is now a layered container (HLS `PlayerView` / MJPEG
    view under the snapshot): on resume and on every stream switch it
    loads the active server stream's meta with the same freshness
    logic as the player and plays it (muted); the snapshot stays on
    top while connecting and returns on any failure. Playback stops
    on pause and on stream switches. Local streams keep the
    snapshot-only preview. `MjpegStreamer` was extracted to its own
    file so both activities share it.

## Failure / edge-case matrix
| # | Case | Expected behaviour |
|---|------|--------------------|
| 1 | Snapshot workflow run fails (Angelcam down/token page changed) | Old snapshot stays on the branch; widget keeps showing it with its true (older) timestamp — staleness is visible, never faked |
| 2 | Phone offline at widget update | Last cached frame shown with its timestamp; next scheduled update retries |
| 3 | Snapshot.jpg downloads but is corrupt/truncated | Decode returns null → cached frame kept; no crash, no blank widget |
| 4 | First install, no cache, no network | Widget shows placeholder text "Fernie Cam — waiting for first frame…" |
| 5 | Angelcam serves the black "loading" slate as the whole stream (camera offline) | Server script rejects near-black frames (mean luma check) and keeps the previous snapshot instead of publishing black |
| 6 | Timestamp JSON missing/malformed | Widget falls back to the JPEG's download time for the label |
| 7 | User taps widget | Picker opens; preview / ▶ LIVE opens the in-app player (server streams) or the stream's page (local streams) |
| 8 | Widget resized | Image centre-crops; label stays readable (min size 110×110 dp declared) |
| 9 | Wallpaper set, no frame cached yet | Dark screen with the stream name + "Waiting for first frame…"; the frame replaces it on the first successful fetch |
| 10 | Stream switched while wallpaper is live | The wallpaper follows: the old stream's frame is dropped as soon as the new active stream resolves (a stream change forces a fetch regardless of the 30 min interval) |
| 11 | Player opens, meta JSON has no live URL (grabber has not published one yet) | Player shows the in-app error panel (Retry / Open stream page); it never auto-opens the browser (vc4 — vc3 opened the page with a toast) |
| 12 | HLS playback errors (e.g. Angelcam JWT expired since the last grabber run) | Player resolves a fresh Angelcam playlist from the iframe page when one is published and not yet tried, then re-reads the meta JSON once and retries; final failure shows the error panel (vc4) |
| 13 | MJPEG stream stalls/ends mid-play | Same recovery ladder as HLS, ending at the error panel |
| 15 | Picker preview live playback fails or is still connecting | The snapshot still shows in the preview; the picker is unaffected (vc4) |
| 14 | Player open, app backgrounded | Playback stops (player released / MJPEG reader stopped); returning to the player resumes from the live edge — no background playback |
| 16 | Player open, phone rotated portrait → landscape | Picture goes true fullscreen: fill scale (crop overflow, no letterbox bars), window extends into the display cutout, chrome hidden, system bars stay hidden; the stream is NOT restarted (configChanges — no activity recreate). Rotating back to portrait restores the letterboxed whole-picture view and default cutout behaviour (vc16) |
| 17 | Player rotated while casting, while the error panel is up, or with an exotic/undefined orientation | Casting: only the phone poster's scale changes, the TV is unaffected. Error panel: stays up, views behind it rescale. Undefined/square orientation: standard presentation kept — the cropped mode engages only on an explicit landscape (vc16) |
| 18 | Player opens, feed still connecting (meta fetch, HLS prepare, MJPEG connect, YouTube embed load) | Loading overlay — spinner + camera name + "Loading…" — over the snapshot poster (or black when no snapshot is cached); it hides the moment the first frame renders (vc17) |
| 19 | HLS stalls mid-play (STATE_BUFFERING after playing) | Overlay returns with "Buffering…"; STATE_READY / the next rendered frame hides it again. The indicator never spins over a playing feed, and PlayerView's own buffering spinner is disabled so the two never stack (vc17) |
| 20 | MJPEG frames stop arriving without an error (the streamer's read timeout is 30 s) | A frame watchdog flags the stall after 10 s without a frame → "Buffering…" overlay; the next frame hides it; the eventual stream error still runs the recovery ladder (vc17) |
| 21 | YouTube embed reports BUFFERING | Overlay shows until the embed reports PLAYING again (vc17) |
| 22 | Playback fails; the recovery ladder runs and then exhausts | Overlay stays up ("Loading…") through the ladder's reconnect attempts; when the ladder gives up, the error panel replaces the overlay — the indicator never spins over the error panel (vc17) |
| 23 | Casting starts / ends | No loading overlay on the phone while casting (poster + "Casting to TV" status carry the state); when casting ends, the local feed shows the overlay until its first local frame (vc17) |
| 24 | A late feed callback lands after the error panel shows, or after casting started (stale frame / buffering event) | Ignored for the indicator: ERROR and CASTING are sticky stages in PlayerLoading, so the overlay cannot reappear over the panel or the casting poster (vc17) |
| 25 | HLS feed stalls mid-play with no hard error — the Angelcam JWT expires ~2 h into a viewing and ExoPlayer retries the failing playlist/segment requests indefinitely behind the "Buffering…" overlay | A stall watchdog treats ≥25 s of continuous STATE_BUFFERING as a stalled link: the cached resolved link is evicted, a fresh link is re-resolved (Angelcam iframe first, meta re-read as fallback) and playback restarts at the live edge; at most 2 stall recoveries, then the existing error panel (vc18) |
| 26 | HLS buffering recovers on its own before the 25 s threshold | Nothing restarts: the buffering clock resets on STATE_READY / first frame and playback continues untouched (vc18) |
| 27 | A long Angelcam viewing approaches the token's ~2 h lifetime without stalling | At 100 minutes of link age the player proactively re-resolves and swaps to the fresh link at the live edge before the old token dies; a failed proactive resolve keeps the old link playing and defers the next attempt. MJPEG, YouTube and non-Angelcam HLS links are never swapped (vc18) |
| 28 | Hero preview HLS stalls — no first frame, or buffering after playing, for ≥25 s | The preview takes the vc14 failure path: the cached link is evicted and the preview retries once with a fresh resolve (MAX_PREVIEW_RETRIES), then falls back to the snapshot (vc18) |

## Verification (Coding Verification Protocol) — results, Dec 4, 2026
1. `scripts/grab_snapshots.py` — run locally (exit 0; frame 15 s old; mean luma
   96.3) and in CI (snapshot run 47322051911 green; frame luma 97.9). Published
   `snapshot` branch verified at the exact raw.githubusercontent URLs the widget
   uses; frame fetched 58 s after capture, visibly live (traffic passing).
   Two real failure modes were found and fixed during verification: in-playlist
   seeking landing on the black slate (→ segment-based extraction), and an
   all-"loading" playlist window right after a stream restart (→ poll/retry).
2. Kotlin unit tests: **10/10 pass** in CI (`testDebugUnitTest`, run 47322981862)
   — index parsing, merge/active resolution, local-store round-trip, capture-time
   parsing, label formatting, age text. (Two early failures were errors in the
   test's own hand-computed expectation — weekday, then the tzdata offset —
   each corrected against `date`/JDK ground truth; production logic unchanged.)
3. CI release build green (run 47322981862, BUILD SUCCESSFUL). APK inspected:
   `aapt dump badging` → `ca.seansarrasin.ferniecam` vc1 / 1.0, **INTERNET
   permission only**; manifest tree confirms MainActivity, AddStreamActivity and
   the `FernieCamWidgetProvider` receiver (APPWIDGET_UPDATE + provider meta-data);
   `apksigner verify` → **v2 signature valid** against the dedicated keystore.
4. Widget rendering: no emulator was viable in the sandbox (no KVM, no system
   images, and stock-launcher widget placement is not adb-automatable), so the
   evidence is a pixel-faithful composite of the shipped widget layout using the
   real published frame (`build-logs/widget-composite.jpg`) — layout, label bar,
   name and time/age text all render as designed. On-device rendering is the one
   check that completes when Sean installs the APK.

## Verification — vc2 (wallpaper), Dec 4, 2026
1. CI release run **47330290104 green** (`testDebugUnitTest assembleRelease`):
   **20/20 unit tests** — the 10 vc1 tests plus 10 new `WallpaperLogicTest`
   cases (centre-crop rects for landscape→portrait, portrait→landscape,
   same-aspect, square destination, centred/in-bounds property; refresh
   policy: no frame, stream change, fresh, interval elapsed, no timestamp).
   The crop expectations were cross-checked against IEEE-double arithmetic
   before committing (the vc1 lesson).
2. Published APK inspected locally: `ca.seansarrasin.ferniecam` **vc2 / 1.1**,
   **INTERNET permission only**; manifest tree confirms `CamWallpaperService`
   with `BIND_WALLPAPER`, the `android.service.wallpaper.WallpaperService`
   intent-filter and the `android.service.wallpaper` meta-data, alongside the
   unchanged widget receiver and activities; `apksigner verify` → signature
   valid, same dedicated keystore as vc1.
3. On-device check completes when Sean installs vc2 and sets the wallpaper
   (same sandbox emulator limitation as vc1).

## Verification — vc3 (live player), Dec 5, 2026
1. **Feeds verified live** from the sandbox before building: all five
   resolvers returned current URLs; ffprobe confirmed H.264 video on the
   four HLS feeds (Fox: H.264 + AAC media playlist; Powderkeg: 1080p
   master playlist; Water Tower: 2688×1520 master playlist; Whoop-Up:
   704×480 master playlist) and a live frame was pulled from the golf
   cam's multipart MJPEG (`boundary=myboundary`).
2. **Grabber** run locally: 5/5 streams OK, every `<id>.json` carries its
   live URL fields; the scheduled snapshot workflow (run 47599898768,
   success) republished the snapshot branch in the new format — all five
   live JSONs re-read from the exact raw.githubusercontent URLs the app
   uses and confirmed to carry `hls_url`/`mjpeg_url`.
3. **CI release**: first run (47599904383) failed at
   `checkDebugAarMetadata` — the pre-AndroidX project had
   `android.useAndroidX=false`; fixed to `true` (commit ceddd89) and the
   re-run **47600030912 was green**: `testDebugUnitTest` passed —
   **27/27 unit tests** (10 vc1 + 10 vc2 wallpaper + 7 new `LiveLinksTest`:
   HLS/MJPEG parsing, HLS-wins, absent/null/empty/malformed meta, JSON
   unescaping, fetched-at parsing, retry policy) — and `assembleRelease`
   BUILD SUCCESSFUL.
4. **Published APK inspected locally**: `ca.seansarrasin.ferniecam`
   **vc3 / 1.2**; manifest tree confirms `PlayerActivity` and the
   `networkSecurityConfig` alongside the unchanged MainActivity,
   AddStreamActivity, widget receiver and wallpaper service;
   `apksigner verify` → **v2 signature valid**, signer certificate
   SHA-256 identical to vc2's (same dedicated keystore). Permissions are
   no longer INTERNET-only: Media3 adds `ACCESS_NETWORK_STATE` (plus
   AndroidX's standard dynamic-receiver permission). APK is 3.8 MB
   (Media3 included, no minification — unchanged build setting).
5. On-device playback is the one check that completes when Sean installs
   vc3 (same sandbox emulator limitation as vc1/vc2). The player's
   retry-once-then-page fallback bounds the risk if a provider feed
   behaves differently in ExoPlayer than in ffprobe.

## Verification — vc4 (fullscreen, Angelcam self-heal, live preview), Dec 6, 2026
1. **Diagnosis re-verified before building:** the then-current published
   Fox `hls_url` returned **HTTP 401** (token dead — fetched ~5 h
   earlier; the grabber's own comment puts the token life at ~2 h and
   the snapshot runs that day landed ~6–8 h apart), the player layout
   had no fullscreen handling, and the MJPEG view was `centerCrop`.
2. **CI release run 47654594430 green** (`testDebugUnitTest
   assembleRelease`, BUILD SUCCESSFUL): **35/35 unit tests** — the 27
   vc1–vc3 tests plus 8 new (4 `AngelcamResolverTest`: JS-escaped
   `\/`/`\u0026` extraction, plain URL, absent → null, first-match
   wins; 4 new `LiveLinksTest`: `iframe_url` parsing, `isHlsStale`
   59/60/61-min + null boundaries, the fresh-resolve decision, the
   fresh-vs-published link choice). Local Gradle is not viable in the
   sandbox (no JDK on PATH / daemon TCP blocked), so CI is the test
   route, as with vc1–vc3.
3. **Published APK inspected locally**: `ca.seansarrasin.ferniecam`
   **vc4 / 1.3**; manifest tree confirms MainActivity,
   AddStreamActivity, PlayerActivity, CamWallpaperService and the
   widget receiver; permissions unchanged (INTERNET +
   ACCESS_NETWORK_STATE); `apksigner verify` → **v2 signature valid**,
   signer certificate SHA-256 identical to vc3's (same dedicated
   keystore). APK 3.8 MB.
4. **Grabber change live**: snapshot run 47654599656 (workflow_dispatch,
   success) republished the branch; `fernie-fox.json` re-read from the
   exact raw.githubusercontent URL the app uses now carries
   `iframe_url` (`https://v.angelcam.com/iframe?v=9kyzn42ey4`)
   alongside a fresh `hls_url`.
5. On-device checks (fullscreen feel, Golf framing, Fox in-app
   playback on a stale published token, live preview) complete when
   Sean installs vc4 — same sandbox emulator limitation as vc1–vc3.
   The recovery ladder bounds the risk: worst case is the in-app
   error panel, never a browser bounce.

## Verification — vc5 (back-navigation exit confirmation), Dec 6, 2026
Sean's standing back-navigation rule (Dec 6, 2026): back inside an app
returns to the previous in-app screen; only at the root does back ask
before leaving. Fernie Cam's only silent exit was the picker
(MainActivity, the root) — the player already returned to the picker on
back (verified in code: `PlayerActivity` has no back override, so back
finishes it) and still does. vc5 changes nothing else: no vc4 behaviour
(fullscreen player, live preview, Angelcam resolve, error panel) was
touched.
1. **Change**: `MainActivity` now extends `ComponentActivity`
   (androidx.activity 1.9.3, added as an explicit dependency) and
   registers an `OnBackPressedCallback` that shows an AlertDialog —
   "Leave Fernie Cam?" with **Stay** (dismiss) and **Leave** (finish).
   Back on the dialog itself dismisses it.
2. **CI release run 47660850231 green** (`testDebugUnitTest
   assembleRelease`, BUILD SUCCESSFUL): **35/35 unit tests** — the full
   vc4 suite unchanged (10 Streams + 10 WallpaperLogic + 11 LiveLinks +
   4 AngelcamResolver); the Gradle test task fails the build on any
   failure, and the step is green. CI remains the test route (local
   Gradle not viable in the sandbox, as vc1–vc4).
3. **Published APK inspected locally**: `aapt dump badging` →
   `ca.seansarrasin.ferniecam` **versionCode='5' versionName='1.4'**;
   `apksigner verify` → **signature valid**, signer certificate SHA-256
   `d9e31a194760a8b445bc3dd3abdf7c224d77f8a02756a9ad59f408a3fda3f36f`
   — identical to vc4 (same dedicated keystore). APK 4,392,308 bytes.
   Published prerelease: tag `apk-vc5-47660850231`, asset
   `fernie-cam-vc5.apk` —
   https://github.com/Sean864367/fernie-cam-widget/releases/download/apk-vc5-47660850231/fernie-cam-vc5.apk
4. On-device confirmation of the back gesture + exit prompt completes
   when Sean installs vc5 — same sandbox emulator limitation as
   vc1–vc4.

## Verification — vc6 (Hwy 3 corridor cams), Dec 7, 2026
Sean asked for the other good live cams between Lethbridge and Cranbrook
to be added "if those cameras are in fact live cameras". No app-code
change: the picker list is data-driven from the snapshot branch's
`index.json`; vc6 is `streams.json` additions + the grabber tweak above +
the version bump. Back navigation and all vc5 behaviour are untouched.
1. **Per-cam liveness, from the sandbox** (two fetches ~3 min apart +
   response headers): Alberta 511 ×5 — hashes changed, `Last-Modified`
   seconds old → LIVE; AGS Turtle Mountain ×2 — hashes changed,
   `Last-Modified` ~20 s old → LIVE; NAV CANADA TM19 — listed image
   URLs return the MetCam JS-app shell (HTML, not JPEG) → live camera,
   **no usable feed**; St. Eugene — YouTube embed only → **no feed**;
   Lethbridge Water Tower link → stream 529396, **already in the app**.
   FAR (skircr) and DriveBC image hosts close connections from the
   sandbox egress, so their decisive test was the production pipeline
   itself (step 2/3).
2. **Local grabber test** (production script, exact code path):
   `python3 scripts/grab_snapshots.py test-streams.json out-local` on
   the 7 sandbox-reachable new streams → **7/7 OK, exit 0** (mean luma
   114.6–128.1).
3. **CI snapshot runs**: run 47920969727 — Turtle Mountain ×2 and Fernie
   Alpine ×4 grabbed OK from the runners (skircr reachable there);
   Alberta 511 ×5 → HTTP 403; DriveBC ×2 → DNS failure. Run 47922079245
   re-tested 511 after the browser-UA + Referer change → still 403
   (datacenter-IP block), so the 7 blocked streams were removed from
   `streams.json`. Final run **47923056960: 11/11 streams updated,
   11 publishable, zero failures**; the published `index.json` was
   re-read from the exact raw.githubusercontent URL the app uses and
   lists all 11 streams with fresh capture timestamps.
4. **CI release run 47924026280 green** (`testDebugUnitTest
   assembleRelease`, BUILD SUCCESSFUL): the 35/35 Kotlin unit tests of
   the unchanged vc5 suite pass (no Kotlin code changed in vc6; the
   Gradle test task fails the build on any failure).
5. **Published APK inspected locally**: `aapt dump badging` →
   `ca.seansarrasin.ferniecam` **versionCode='6' versionName='1.5'**;
   `apksigner verify` → **signature valid**, signer certificate SHA-256
   `d9e31a194760a8b445bc3dd3abdf7c224d77f8a02756a9ad59f408a3fda3f36f`
   — identical to vc5 (same dedicated keystore). APK 4,392,308 bytes.
   Published prerelease: tag `apk-vc6-47924026280`, asset
   `fernie-cam-vc6.apk` —
   https://github.com/Sean864367/fernie-cam-widget/releases/download/apk-vc6-47924026280/fernie-cam-vc6.apk
   — the asset was re-downloaded from that public URL and its MD5
   matches the CI artifact byte-for-byte.
6. On-device confirmation (new cams in the picker) completes when Sean
   installs vc6 — same sandbox emulator limitation as vc1–vc5.

## Verification — vc7 (honest still labelling), Dec 7, 2026
Sean's ruling after the vc6 correction: the six still-photo cams stay,
labelled clearly as stills, not live video. vc7 is the app-code +
grabber change described in the vc7 note above; the back-navigation
rule and all other behaviour are untouched.
1. **Published index carries the type flag**: snapshot run 47957902246
   (the updated grabber) republished `index.json`; re-read from the
   exact raw.githubusercontent URL the app uses, all 11 streams now
   carry `kind` — the five true streams `angelcam`/`mjpeg`/`hls`, the
   six stills `image`. Per-stream `<id>.json` carries `kind` too.
2. **CI release run 47957913176 green** (`gradle testDebugUnitTest
   assembleRelease`, BUILD SUCCESSFUL in 41 s): 37/37 Kotlin unit tests
   pass (35 vc5/vc6 suite + 2 new vc7 tests: index `kind` parsing →
   `isStillPhoto`, and missing-kind defaults to live; the Gradle test
   task fails the build on any failure).
3. **Published APK inspected locally**: `aapt dump badging` →
   `ca.seansarrasin.ferniecam` **versionCode='7' versionName='1.6'**;
   `apksigner verify` → **signature valid**, signer certificate SHA-256
   `d9e31a194760a8b445bc3dd3abdf7c224d77f8a02756a9ad59f408a3fda3f36f`
   — identical to vc5/vc6 (same dedicated keystore). APK 4,392,968
   bytes, matching the release asset size.
   Published prerelease: tag `apk-vc7-47957913176`, asset
   `fernie-cam-vc7.apk` —
   https://github.com/Sean864367/fernie-cam-widget/releases/download/apk-vc7-47957913176/fernie-cam-vc7.apk
4. On-device confirmation (badges/captions in the picker) completes
   when Sean installs vc7 — same sandbox emulator limitation as
   vc1–vc6.

## vc8 (1.7) — empty-picker fix, Dec 7, 2026
Bug report from Sean minutes after installing vc7: the picker showed
NO streams at all — black preview, hint text, the two buttons, and an
empty list area; the preview caption was blank too. Diagnosis:
- The live `index.json` was healthy (fetched from the exact URL the
  app uses, same User-Agent: 11 entries, valid JSON), and the shipped
  vc7 regex does parse it under JVM semantics — the publisher was not
  the failure.
- The blank caption is the tell: the caption and the list adapter are
  only ever set at the END of vc7's single background load, after the
  index PLUS a meta + snapshot download for every one of the 11
  streams (23 sequential requests, each allowed 15 s connect + 15 s
  read timeouts). Any stall on that path left the screen completely,
  silently empty for minutes — no list, no caption, no error, no
  retry. The fallbacks inside `loadStreams` could never rescue the
  screen because the UI update itself was gated behind all of that
  network work.
- Compounding fragility: the index parser was a hand-rolled regex
  demanding fields in one exact order (`id`, `name`, `page_url`,
  `kind`); any future grabber-side field reordering would have
  silently emptied the list the same way.
vc8 changes:
- The picker renders the on-device list (cached index, else bundled
  defaults, plus local streams) immediately; the fresh index replaces
  it when it lands; thumbnails/preview fill in per stream afterwards
  and never gate the list.
- A failed fresh load (download failure, unparseable or empty index)
  shows a plain error bar — "Couldn't refresh the camera list —
  check your connection." — with a Retry button, over the saved list.
  Never a silent empty screen again.
- `parseIndex` is now a real JSON parse (org.json): field order does
  not matter, unknown fields are ignored, and one malformed entry is
  skipped instead of emptying the list. The fallback ladder (fresh →
  cache → defaults) is extracted as the pure, unit-tested
  `Streams.resolveServerList`, also reporting `freshFailed`.
- New tests: the real published index (fetched live Dec 8, 2026)
  parses to all 11 cams with exactly the six `image` cams flagged as
  stills; field-order independence; one broken entry does not empty
  the list; the full resolveServerList fallback matrix.
- vc7's still labelling, back rule, widget and wallpaper unchanged.
Verification (Dec 7, 2026): first CI run 47981690107 failed to
compile (smart-cast on the new mutable `activeSnap` property); fixed
by reading it into a local in `updatePreviewLabel`. CI release run
47981908714 green — `gradle testDebugUnitTest assembleRelease`
**BUILD SUCCESSFUL in 38 s**, 45/45 unit tests pass (37 vc7 suite + 8
new vc8 tests; the Gradle test task fails the build on any failure).
Published APK inspected locally: `aapt dump badging` →
`ca.seansarrasin.ferniecam` **versionCode='8' versionName='1.7'**;
`apksigner verify` → **v2 signature valid**, signer SHA-256
`d9e31a194760a8b445bc3dd3abdf7c224d77f8a02756a9ad59f408a3fda3f36f`
— identical to vc5–vc7, so vc8 installs as an update. APK 4,395,744
bytes, matching the release asset. Prerelease tag
`apk-vc8-47981908714`, asset `fernie-cam-vc8.apk`. On-device
confirmation completes when Sean installs vc8 — same sandbox
emulator limitation as vc1–vc7.

## vc9 (1.8) — "Peak Cams" redesign + Powderkeg fast-start (Dec 12, 2026)
Sean renamed the app **Peak Cams** (it covers Fernie + Crowsnest Pass +
Lethbridge now) and approved the Stitch redesign previews the same
night (Stitch project 13648096599840990553). Full spec + edge-case
matrix: `build-logs/SPEC-UPDATE-vc9.md`. Design is implemented against
the real 11 cameras only — Stitch's invented names, elevations and
weather figures were dropped (no weather chips: no real weather
source; no elevation chip: no cam carries a verified elevation).
- Light theme (white, deep pine green, slate). Main screen: "Peak
  Cams" header + cam count; hero = selected cam live over its
  snapshot poster, LIVE (red) / STILL PHOTO (slate) badge overlay,
  refresh + fullscreen buttons, name overlay, "Updated …" caption.
- Cameras grouped by area via the pure, tested `CamAreas` (Fernie 6,
  Crowsnest Pass 3, Lethbridge 2, then "Your cameras" for local
  streams, "More cameras" for unknown ids — never dropped). Selected
  row is checkmarked and tinted; selection still drives the widget +
  wallpaper.
- Bottom nav Cams / Favourites / Settings, all real: favourites are a
  persisted id set (`Favourites` + StreamPrefs) with a star toggle on
  every row and an explanatory empty state; Settings shows the
  selected camera, the app version, and working buttons (open the
  selected cam's source page, set wallpaper, add a camera).
- **Powderkeg fix**: Nest/dropcam answers each request in ~1.5–2.5 s,
  so the cold chain (meta → playlist → chunklist → segments) took
  5–10 s. vc9 (a) pre-warms a process-wide `LiveLinkCache` (TTL
  10 min) with every live stream's resolved meta when the app opens —
  the player's error-recovery refetch bypasses it; (b) builds both
  ExoPlayers via `PlayerFactory` with `PlaybackTuning` buffers
  (playback starts at 500 ms ≈ 1 segment instead of the 2 500 ms
  default); (c) holds the snapshot as a poster in the hero (as
  before) AND in PlayerActivity (new, from the on-disk snapshot
  cache) until the first frame renders — never a black wait.
- Rename is display-only: applicationId unchanged, so vc9 installs
  over vc8. Back rule extended: back on a non-Cams tab returns to
  Cams; back on Cams asks "Leave Peak Cams?" and Leave exits.
- New pure logic + tests: CamAreas (6 tests), Favourites (6),
  LiveLinkCache (5), PlaybackTuning (2) — suite grows 45 → 64 tests.
Verification (Dec 12, 2026): local Gradle is impossible in the
sandbox (the daemon's loopback channel is blocked by the egress
layer — "The first result from the daemon was empty"), so the pure
suite was also run locally via a kotlinc + JUnit harness: 64 run,
63 pass; the single failure is the pre-existing
`labelFormats_inFernieZone` tzdata assertion (this sandbox JDK's
tzdata puts Edmonton at UTC-7 on Dec 4, 2026; CI's Temurin tzdata
says UTC-6, and the same test passed in the vc8 CI run — untouched
by vc9). All 19 new vc9 tests pass locally. The full Android source
set also compiled locally with kotlinc against android.jar + the
real Media3/AndroidX jars (stub R), and aapt2 compiled all
resources (only the expected Media3 PlayerView library-attribute
notes in the bare link, which AGP resolves in the real build).
CI release run 49074641187 green — `gradle testDebugUnitTest
assembleRelease` **BUILD SUCCESSFUL in 44 s** (the test task fails
the build on any failure; 64/64 on CI's tzdata). Published APK
inspected locally: `aapt dump badging` →
`ca.seansarrasin.ferniecam` **versionCode='9' versionName='1.8'**,
application-label **'Peak Cams'**; `apksigner verify` → signer
SHA-256 `d9e31a194760a8b445bc3dd3abdf7c224d77f8a02756a9ad59f408a3fda3f36f`
— identical to vc5–vc8, so vc9 installs as an update. APK 4,406,524
bytes, matching the release asset. Prerelease tag
`apk-vc9-49074641187`, asset `peak-cams-vc9.apk`. On-device
confirmation (grouped tabs, favourites, Powderkeg start time)
completes when Sean installs vc9 — same sandbox emulator
limitation as vc1–vc8.

## vc10 (1.8.1) — emergency fix: vc9 crashed on open

Sean installed vc9 on his Pixel 10 Pro (Dec 13, 2026 ~12:08 AM) and
the app would not open. Root cause, pinned and reproduced on the JVM:
vc9's PlayerFactory handed PlaybackTuning's values to media3's
`DefaultLoadControl.Builder.setBufferDurationsMs(min, max,
forPlayback, afterRebuffer)` = (1 000, 20 000, 500, 1 500). media3
1.4.1 asserts `minBufferMs >= bufferForPlaybackAfterRebufferMs`
(bytecode-verified in the shipped jar; the assertion lives in
setBufferDurationsMs, DefaultLoadControl.java:176), so the call threw
`IllegalArgumentException: minBufferMs cannot be less than
bufferForPlaybackAfterRebufferMs`. MainActivity builds the hero
player during its first render whenever the selected camera is a
live stream, so the throw killed the app on open, every launch.
vc8 used a plain default ExoPlayer — no LoadControl — and worked.

Fix: MIN_BUFFER_MS 1 000 → 5 000 and
BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS 1 500 → 2 500 (all media3
orderings satisfied with margin; the 500 ms fast start — the actual
Powderkeg point — is unchanged). PlayerFactory now also falls back
to a default player if tuned construction ever throws, so a tuning
mistake can never again take down launch. Regression coverage:
PlaybackTuningTest gains `minBuffer_coversAfterRebufferRequirement`
(the exact ordering vc9's suite missed) and
`media3AcceptsTheTunedDurations`, which executes the real media3
call with the shipped constants. Negative control: run against the
vc9 constants, both new tests fail, the media3 one throwing at
DefaultLoadControl.java:176 — the production crash, caught by the
suite. Everything else is vc9 unchanged (applicationId, signing,
streams.json, snapshot formats).

Verification: local pure harness 66 run, 65 pass — the one failure
is the pre-existing sandbox-tzdata `labelFormats_inFernieZone`
(passed on CI in vc8/vc9; untouched here). PlayerFactory.kt +
PlaybackTuning.kt compile clean against android.jar + media3 jars.
CI release run 49075692523 green — `gradle testDebugUnitTest
assembleRelease` BUILD SUCCESSFUL, `gh run watch` exit 0 (66 tests
on CI incl. the 2 new regression tests). Published APK inspected
locally: `aapt dump badging` → `ca.seansarrasin.ferniecam`
**versionCode='10' versionName='1.8.1'**, application-label
**'Peak Cams'**; `apksigner verify` exit 0, signer SHA-256
`d9e31a194760a8b445bc3dd3abdf7c224d77f8a02756a9ad59f408a3fda3f36f`
— identical to vc5–vc9, so vc10 installs as an update over vc9.
APK 4,406,560 bytes, matching the release asset. Prerelease tag
`apk-vc10-49075692523`, asset `peak-cams-vc10.apk`. Remaining
unprovable-from-the-sandbox item: the on-device launch itself —
Sean's install of vc10 is the final confirmation (same emulator
limitation as vc1–vc9; the defect mechanism itself is proven by
the JVM repro + negative control above, not inferred).

## vc11 (1.9) — Chromecast (Dec 17, 2026)

Sean asked for an easy way to cast Peak Cams to a Chromecast, with
the TV carrying the feed directly. Built with Jetpack Media3 Cast
per the Google media3-cast skill (which takes precedence over the
legacy GMS Cast SDK): all Media3 modules move 1.4.1 → 1.9.0, a new
PlaybackService (MediaSessionService) holds one CastPlayer whose
local player is the vc9-tuned ExoPlayer, and PlayerActivity drives
it through a MediaController with a MediaRouteButton in its chrome
(FragmentActivity + AppCompat-descendant player theme, as the
skill requires). The manifest's DefaultCastOptionsProvider selects
the Default Media Receiver (CC1AD845) — no custom receiver is
registered. Full design + failure matrix:
`build-logs/SPEC-UPDATE-vc11.md`.

Per-feed treatment: the four HLS feeds (Fernie Fox, Pass
Powderkeg, Lethbridge Water Tower, Whoop-Up Drive) hand their
resolved playlist URL to the TV, which streams it itself; opening
a different camera while casting switches the TV's feed; leaving
the player stops local playback but a cast keeps playing. The
MJPEG Fernie Golf feed cannot be played by the Default Media
Receiver at all, so while casting it the TV shows the camera's
latest snapshot photo, refreshed every 60 s (CastMedia plan logic,
9 new JVM tests; the phone still plays the real MJPEG stream when
not casting). The six still-photo cameras' JPEGs are the castable
photo item under the same plan logic.

Verification: CI release run 50042565149 green — `gradle
testDebugUnitTest assembleRelease` BUILD SUCCESSFUL, `gh run
watch` exit 0 (75 tests incl. the 9 new). Published APK inspected
locally (aapt2): `ca.seansarrasin.ferniecam` **versionCode='11'
versionName='1.9'**; manifest carries the
DefaultCastOptionsProvider meta-data, MediaTransferReceiver and
PlaybackService (mediaPlayback); `apksigner verify` signer
SHA-256 `d9e31a194760a8b445bc3dd3abdf7c224d77f8a02756a9ad59f408a3fda3f36f`
— identical to vc5–vc10, so vc11 installs as an update. APK
12,552,190 bytes (Cast/mediarouter/appcompat/session libraries now
bundled). Prerelease tag `apk-vc11-50042565149`, asset
`peak-cams-vc11.apk`. Remaining unprovable-from-the-sandbox item:
a real Chromecast handshake — Sean's on-device cast test is the
final confirmation (same limitation class as vc1–vc10).

## vc12 (1.10) — Live snow: YouTube live playback (Dec 17, 2026)

Sean accepted the "live snow" Idea: Fernie Alpine Griz, Lizard Bowl
and White Pass plus St. Eugene Resort stop being still photos and
play as live video in-app. All four are YouTube live streams (ids
verified live + embeddable Dec 17, 2026 — oEmbed titles and yt-dlp
`is_live`; the Fernie page's tab labels sit one position off from
its embeds, so the mapping comes from YouTube's own metadata, not
page order). Grabber kind `youtube`: the frame is YouTube's live
thumbnail (served only while the stream is live — a 404 publishes
`youtube_live: false` via the failure path, frame kept), and the
meta carries `youtube_id` + `youtube_live`. The player embeds the
YouTube IFrame player in a WebView (YoutubeLive): a known-offline
stream goes straight to the error panel ("This live stream is
offline right now"), an embed error or 25 s without PLAYING runs
one meta refetch then the panel — never a frozen frame. Casting a
YouTube cam gives the TV the photo plan (its live thumbnail,
refreshed every 60 s), like MJPEG. St. Eugene joins under a new
Cranbrook picker group; Cedar Bowl and Turtle Mountain ×2 remain
still photos. Full design + failure matrix:
`build-logs/SPEC-UPDATE-vc12.md`.

Fox cam (Sean's Dec 17 "doesn't seem as seamless" report) —
diagnosed, no fix shipped: it is the only Angelcam feed, so its
~2 h JWT is usually expired at open and the app must scrape a fresh
playlist from the Angelcam iframe first (extra round-trip the other
cams never pay); and the camera's feed into Angelcam is itself
unstable — it dropped off Angelcam entirely Dec 12, and on Dec 18
~02:50–02:57 UTC its playlist window swung between all-"loading"
slate segments and healthy all-video windows. Slate padding is
generated by Angelcam when the camera stops sending, so the cause
is on the camera/uplink side; the app's fresh-resolve path already
mitigates the token half. Detail in the vc12 design note.

Verification: CI release run 50214227786 green — `gradle
testDebugUnitTest assembleRelease` BUILD SUCCESSFUL, `gh run view`
conclusion success (87 tests incl. 12 new). Published APK inspected
locally (aapt2): `ca.seansarrasin.ferniecam` **versionCode='12'
versionName='1.10'**; `apksigner verify` signer SHA-256
`d9e31a194760a8b445bc3dd3abdf7c224d77f8a02756a9ad59f408a3fda3f36f`
— identical to vc5–vc11, so vc12 installs as an update. APK
12,552,698 bytes. Prerelease tag `apk-vc12-50214227786`, asset
`peak-cams-vc12.apk`. Server side proven end-to-end: snapshot run
50214235107 (exit 0) published all 12 streams; at 03:07 UTC all
four YouTube metas carried `youtube_live: true` with fresh frames,
and Cedar Bowl (image), Powderkeg (HLS) and the rest grabbed as
before. Remaining unprovable-from-the-sandbox item: on-device
playback of the embed (the IFrame player needs a real WebView) —
Sean's install test is the final confirmation (same limitation
class as vc1–vc11).

## vc13 (1.11) — first-tap fast start (Dec 20, 2026)

Sean: "I want all the links to be very responsive and turn on the
live camera as soon as I press the camera the first time" — the
Fernie Fox camera above all, which spent its first tap on a meta
fetch plus an Angelcam iframe fetch (the published playlist token
is stale almost always), and could then start playback on the
black "loading" slate segment at the back of Angelcam's playlist
window. Fix, all link work moved to app-open time:

- MainActivity's phase-3 pre-warm now resolves the FINAL playable
  link for every live server stream — `LiveLinkLoader.resolveLink`
  (meta read + Angelcam fresh-playlist resolve when the published
  link is stale) — into a new `ResolvedLinkCache` (pure logic in
  LiveLinks.kt: `ResolvedLink`, `resolveFinalLink`,
  `isResolvedUsable`). Trust windows: HLS follows the link's own
  resolution time under the existing 60-minute `isHlsStale` rule;
  MJPEG/YouTube entries live for the 10-minute cache TTL.
- PlayerActivity plays a still-trusted cached link immediately on
  open — zero network calls first. With no usable cached link it
  runs the pre-vc13 fetch-then-resolve chain (and stashes the
  result for the next open); a cached link that errors is evicted
  and the unchanged recovery ladder revalidates it. The hero
  preview takes the same cached links.
- Every HLS item (fullscreen player + hero preview) is built by
  `PlayerFactory.liveHlsItem` with a Media3 LiveConfiguration
  pinned to the live edge (target offset 3 s, min 1 s, max 15 s —
  `PlaybackTuning.LIVE_*_OFFSET_MS`), so playback starts at the
  live frame instead of deep in the window on the slate segment.

Verification: local unit-test run is blocked in the sandbox (the
Gradle daemon's loopback channel is denied by the egress layer —
the standing environment quirk), so CI is the test run, as for
vc9–vc12: release run 50732949210 green — `gradle
testDebugUnitTest assembleRelease` BUILD SUCCESSFUL (104 tests
incl. 16 new ResolvedLinksTest + 1 new PlaybackTuningTest guard).
Published APK inspected locally (aapt2): `ca.seansarrasin.ferniecam`
**versionCode='13' versionName='1.11'**; `apksigner verify` signer
SHA-256
`d9e31a194760a8b445bc3dd3abdf7c224d77f8a02756a9ad59f408a3fda3f36f`
— identical to vc5–vc12, so vc13 installs as an update. APK
12,552,698 bytes. Prerelease tag `apk-vc13-50732949210`, asset
`peak-cams-vc13.apk`. Remaining unprovable-from-the-sandbox item:
on-device first-frame timing (needs Sean's Pixel) — his install
test is the final confirmation (same limitation class as
vc1–vc12).

## vc14 (1.12) — pressing a live camera goes live (Dec 21, 2026)

Sean, Dec 21, 2026 09:27 Alberta: "The Foscam hotel camera is still
not going to the live version when I press the tab" — in vc13,
despite the Dec 20 fast-start fix. (The hotel camera is
`fernie-fox`, the Fernie Fox Hotel Angelcam feed; it is the app's
only hotel camera.) Diagnosis, grounded in the vc13 code:

- **The row press never opened the live player.** `buildRow` wired
  the row click to `selectStream` (make it the widget/wallpaper
  camera + reload); only the small LIVE badge and the hero picture
  called `playOrOpen`. vc13 made the player start instantly once
  opened, but pressing the camera itself still only selected it —
  so the press Sean described never went live.
- **The hero preview could silently stay on the snapshot.** A
  preview playback error called `stopPreviewPlayback` and restored
  the snapshot, without evicting the failed link from the vc13
  resolved cache (trusted up to 60 minutes) and without retrying —
  every later press replayed the same bad Angelcam link. The
  fullscreen player already evicted + re-resolved; the preview did
  not. Reload phases also restarted the same camera's preview
  repeatedly, killing the slow-connecting Fox preview (Angelcam
  iframe resolve + 6 s segments) before its first frame.
- **The source itself was live when checked Dec 21, 2026 ~16:31
  UTC:** the published meta (captured 16:10 UTC, mean luma 122)
  and a fresh Angelcam iframe resolve both returned a healthy
  playlist — 3 segments × 6 s, all labelled `video`, no slate, no
  EXT-X-PROGRAM-DATE-TIME, media sequence advancing every fetch,
  newest segment (1.26 MB) downloading in ~1.7 s. So this was an
  app-side press/preview bug, not a dead feed that morning.

Fix:

- Pressing a live camera's row opens its live player immediately
  and makes it the widget/wallpaper camera (`Streams.rowTapAction`
  + `MainActivity.onRowTap`). Still-photo rows stay select-only
  (no live video — vc7) and user-added rows stay select-only (no
  server meta/player; widget selection must stay possible). The
  picker hint text says so.
- The hero preview is not restarted while the same camera is
  already running/connecting (`LiveLinks.previewRestartNeeded`);
  hero refresh and error retry still force a restart.
- A preview error (or a failed link resolve) evicts the failed
  cached link and retries exactly once with a fresh uncached
  resolve (`LiveLinks.previewRetryAllowed`), then falls back to
  the snapshot as before.

## vc16 (1.14) — landscape goes true fullscreen in the player (Dec 25, 2026)

Sean: "when I'm using the Peak Cam app, if I have a camera up and
I change the phone orientation from Portrait to Landscape, I would
like the camera to go full screen in Landscape mode." Groundwork
check first: the player already hid the system bars and its chrome
in both orientations (vc4) and already survived rotation without
restarting the stream (the manifest declares configChanges for
orientation|screenSize on PlayerActivity). The actual gap was the
picture itself: every live view used a fit/letterbox scale, so in
landscape a 16:9 camera sat between black bars on the phone's
wider screen — fullscreen in name only.

- The orientation → presentation decision is the pure, unit-tested
  `PlayerOrientation`: an explicit landscape maps to
  LANDSCAPE_FULLSCREEN; portrait, undefined, square and any other
  value map to STANDARD, so a transient or exotic configuration
  can never crop the picture by accident. `isChange` lets the
  activity skip no-op re-applies (rotation callbacks also fire for
  unrelated configuration changes), and `extendsIntoCutout` gates
  the cutout behaviour to the fullscreen presentation only.
- `PlayerActivity.applyPresentation` does the view work, called
  from `onConfigurationChanged` and once from `onCreate` (a player
  opened with the phone already sideways starts fullscreen).
  Landscape: the HLS PlayerView switches RESIZE_MODE_FIT →
  RESIZE_MODE_ZOOM (fill, cropping the overflow), the MJPEG view
  and the snapshot poster switch fitCenter → centerCrop, the
  window's layoutInDisplayCutoutMode becomes SHORT_EDGES (API 28+;
  older devices simply skip that step) so the picture reaches the
  physical edge, and any visible chrome is put away (a tap brings
  it back, as before). Portrait restores FIT / fitCenter and the
  default cutout mode. The YouTube embed already fills its view and
  letterboxes internally — untouched.
- Nothing about playback changes: no activity recreate, so the
  MediaController session, the MJPEG streamer and the YouTube
  embed all keep running across the rotation; while casting, only
  the phone poster's scale changes and the TV is unaffected; with
  the error panel up, only the views behind it rescale.
- New tests: 7 `PlayerOrientationTest` cases (landscape → fullscreen;
  portrait / undefined / square / out-of-range values → standard;
  isChange truth table; cutout extension only in fullscreen).

Verification (Dec 25, 2026): local Gradle is not viable in the
sandbox (no JDK on PATH; the daemon loopback block stands), so CI
is the test route as for vc9–vc15. CI release run 51895312663
green — `gradle testDebugUnitTest assembleRelease bundleRelease`
**BUILD SUCCESSFUL in 55 s**, `gh run watch` exit 0: **118/118 unit
tests** pass (111 vc15 suite + 7 new PlayerOrientationTest; the
Gradle test task fails the build on any failure). Published APK
inspected locally: `aapt2 dump badging` →
`ca.seansarrasin.ferniecam` **versionCode='16'
versionName='1.14'**, minSdk 26 / targetSdk 36; `apksigner
verify` exit 0, signer SHA-256
`d9e31a194760a8b445bc3dd3abdf7c224d77f8a02756a9ad59f408a3fda3f36f`
— identical to vc5–vc15, so vc16 installs as an update. APK
12,552,714 bytes; AAB 11,644,103 bytes (1,600 entries, base
manifest + dex present). Prerelease tag `apk-vc16-51895312663`,
assets `peak-cams-vc16.apk` + `peak-cams-vc16.aab` (copies in
`build-logs/`). **Nothing was uploaded to Play Console.** On-device
confirmation (the landscape fill itself, on the Pixel) completes
when Sean installs vc16 — same sandbox emulator limitation as
vc1–vc15.

## vc17 (1.15) — loading animation in the player (Dec 26, 2026)

Sean: "while a feed is loading, can you display a loading
animation so the user doesn't think nothing is happening."
Groundwork check: the only feedback was a small centred
"Loading live stream…" status text on some paths and nothing on
others — the HLS PlayerView's built-in buffering spinner
(`show_buffering="when_playing"`) never appears before the first
frame and carries no label, the MJPEG camera and the snapshot
poster had no indicator at all, and a mid-play stall on any feed
simply froze the picture.

- The decision logic is the pure, unit-tested `PlayerLoading`:
  a Stage machine (CONNECTING / PLAYING / BUFFERING / ERROR /
  CASTING) driven by Events reported from every feed type.
  `isVisible` shows the overlay exactly in CONNECTING and
  BUFFERING; `label` gives "Loading…" / "Buffering…". ERROR and
  CASTING are sticky — a late frame or buffering callback can
  never revive the spinner over the error panel or the casting
  poster — and initial buffering stays CONNECTING, so the label
  only becomes "Buffering…" for a stall after playing.
  `isMjpegStalled` owns the MJPEG stall rule (a frame seen, then
  ≥10 s of silence; no frame yet, a backwards clock, or a
  non-positive threshold never counts).
- The overlay is one layout block over the poster and the feed
  views, under the error panel: a white indeterminate spinner,
  the camera name, and the label, on the same translucent chip
  background as the player's other centred chrome. PlayerView's
  `show_buffering` is now "never" so its unlabelled spinner can
  never stack with the overlay.
- Wiring (all in PlayerActivity, all events funnel through
  `onLoadingEvent`): the stage starts at CONNECTING, so the
  indicator is up from the player's first moment; `loadLinkAndPlay`,
  `startPlayback` and both failure handlers report LOAD_REQUESTED
  (initial load, feed switch, retry, recovery ladder). HLS reports
  from the controller listener — `onRenderedFirstFrame` →
  FIRST_FRAME, `onPlaybackStateChanged` BUFFERING/READY →
  BUFFERING_STARTED/ENDED (remote callbacks ignored; the TV's
  buffering is not the phone's to announce). MJPEG reports
  LOAD_REQUESTED at start, FIRST_FRAME on every frame, and a 2 s
  watchdog reports BUFFERING_STARTED when `isMjpegStalled` trips.
  YouTube: `YoutubeLive.playerHtml` now also forwards the embed's
  BUFFERING state; the bridge maps playing → FIRST_FRAME and
  buffering → BUFFERING_STARTED. `showErrorPanel` reports
  ERROR_SHOWN; casting reports CASTING_STARTED (device-info flip,
  remote HLS, cast photo) and CASTING_ENDED when playback comes
  back to the phone. The old "Loading live stream…" /
  "Reconnecting…" status texts are gone — the status line now
  carries casting messages only.
- Snapshot/poster feeds: still-photo cameras never open the
  player (they open their source page, vc7), so in-player
  snapshot coverage is the poster itself — the overlay sits over
  it while the live feed connects, and over black when no
  snapshot is cached yet. While casting, the poster + casting
  status remain the phone's whole display, as before.
- vc16 is untouched: the overlay is orientation-agnostic
  (centred in both), `applyPresentation` does not reference it,
  and rotation still never restarts a stream.
- New tests: 14 `PlayerLoadingTest` cases (the full transition
  table incl. sticky ERROR/CASTING, visibility and label truth
  tables, and the MJPEG stall rule's boundaries) plus a
  `YoutubeLiveTest` assertion that the embed page forwards the
  buffering state.

Verification (Dec 26, 2026): local Gradle is not viable in the
sandbox (no JDK on PATH; the daemon loopback block stands), so CI
is the test route as for vc9–vc16. CI release run 51960230747
green — `gradle testDebugUnitTest assembleRelease bundleRelease`
**BUILD SUCCESSFUL in 58 s**, `gh run watch` exit 0: **132/132 unit
tests** pass (118 vc16 suite + 14 new PlayerLoadingTest; the
Gradle test task fails the build on any failure). Published APK
inspected locally: `aapt2 dump badging` →
`ca.seansarrasin.ferniecam` **versionCode='17'
versionName='1.15'**, minSdk 26 / targetSdk 36; `apksigner
verify` exit 0, signer SHA-256
`d9e31a194760a8b445bc3dd3abdf7c224d77f8a02756a9ad59f408a3f36f`
— identical to vc5–vc16, so vc17 installs as an update. APK
12,553,050 bytes; AAB 11,648,485 bytes (1,600 entries, base
manifest + dex present, CRC clean). Prerelease tag
`apk-vc17-51960230747`, assets `peak-cams-vc17.apk` +
`peak-cams-vc17.aab` (copies in `build-logs/`). **Nothing was
uploaded to Play Console.** On-device confirmation (the overlay's
feel on the Pixel — spinner timing against the real Nest/MJPEG
waits, the 10 s MJPEG stall threshold against the camera's real
frame rate) completes when Sean installs vc17 — same sandbox
emulator limitation as vc1–vc16.

## vc18 (1.16) — Fernie Fox freeze: HLS stall watchdog + proactive Angelcam refresh (Dec 31, 2026)

Sean, Dec 31, 2026: "The Fernie fox cam in the peak cam space is
freezing." Diagnosis, verified live Dec 31, 2026 ~12:22 UTC before
any code was touched:

- **The source is healthy.** A fresh Angelcam iframe resolve
  (`https://v.angelcam.com/iframe?v=9kyzn42ey4`) returns a
  playlist whose media sequence advances between fetches and
  whose segments download fine — the Fernie Fox Hotel camera
  itself is live.
- **The playlist URL carries a JWT with a 7 200 s (2 h) lifetime**
  (iat→exp in the token the iframe page hands out); the segments
  are relative paths fetched under that same token. When the
  token dies, every playlist/segment request starts failing.
- **The app never notices.** ExoPlayer retries the failing live
  requests instead of surfacing a fatal error, so the picture
  sits on vc17's "Buffering…" overlay forever. Nothing
  re-resolves a fresh Angelcam link on a stall: the only stall
  watchdog in vc17 is the MJPEG frame watchdog, the YouTube path
  has its own timeout, and HLS link re-resolution happens only on
  a hard playback error (`onPlayerError` → the recovery ladder)
  or at player open. The hero preview in MainActivity has the
  same gap — its recovery triggers on error, not on a stall — so
  a preview whose token died mid-connect also froze.

Fix (all decision logic pure and unit-tested, as in vc13/vc14/vc17):

- **`PlayerLoading` gains the HLS stall rule**, mirroring the
  MJPEG one it already owns: `HLS_STALL_THRESHOLD_MS` = 25 000
  (named constant) and `isHlsStalled(bufferingSinceMs, nowMs)`
  — no buffering start (0) never counts, a backwards clock never
  counts, a non-positive threshold disables the check. The
  recovery budget is `MAX_HLS_STALL_RETRIES` = 2 with
  `hlsStallRetryAllowed(retriesSoFar)`.
- **`LiveLinks` gains the proactive-refresh rule**:
  `PROACTIVE_REFRESH_AGE_MINUTES` = 100 (safely inside the
  120-minute token lifetime) and `shouldProactivelyRefresh(
  resolved, now)` — true only for an HLS link that carries an
  Angelcam iframe to re-resolve from (`info.iframeUrl != null`,
  i.e. a link carrying the expiring token) whose resolution age
  has reached the threshold. MJPEG and YouTube links never
  expire and are excluded by kind; non-Angelcam HLS has no
  iframe to re-resolve from and is excluded too; a backwards
  clock never fires it.
- **PlayerActivity (fullscreen player)** tracks the current
  `ResolvedLink` (fast path, fetch path, and every recovery-ladder
  restart) and the continuous-buffering clock (set on
  STATE_BUFFERING, cleared on STATE_READY / first frame). A 2 s
  watchdog — the same cadence as the vc17 MJPEG watchdog — runs
  while an HLS item is current:
  - *Stall:* past the threshold, the stall is treated as a
    stalled link: the cached resolved link is evicted
    (`ResolvedLinkCache.remove`, exactly as the error path does),
    a fresh link is re-resolved (Angelcam iframe first, the
    meta re-read as fallback) and playback restarts at the live
    edge (`PlayerFactory.liveHlsItem`). The attempt counter
    resets when a frame renders again; after
    `MAX_HLS_STALL_RETRIES` stall recoveries the watchdog falls
    through to the existing error panel. A stall that recovers
    before the threshold restarts nothing. While casting, the
    stall half stays silent (the TV's buffering is the TV's
    business, as in vc17).
  - *Proactive refresh:* when `shouldProactivelyRefresh` fires,
    a fresh Angelcam playlist is resolved in the background and
    swapped in at the live edge (the controller item is force-set
    — the media id is unchanged, so the usual same-id shortcut
    would keep the dying URL), and the swapped link replaces the
    cached resolved link. A failed resolve keeps the old link
    playing and defers the next attempt by 5 minutes. The swap
    also runs while casting: the TV streams the URL itself, so
    its token dies on the same schedule.
- **MainActivity (hero preview)** gets the same stall treatment
  inside its existing vc14 recovery structure: the HLS preview
  records its connect start (no first frame yet counts as
  buffering) and any post-frame STATE_BUFFERING start, and the
  same 2 s watchdog pattern checks `isHlsStalled`; a stalled
  preview takes the existing `onPreviewFailed` path — evict the
  cached link, retry once with a fresh resolve
  (`MAX_PREVIEW_RETRIES` semantics), then fall back to the
  snapshot as today. The MJPEG preview is untouched (its
  streamer's read-timeout error already feeds `onPreviewFailed`).
- The other cameras' behaviour is unchanged: MJPEG stall
  handling, the YouTube timeout ladder, casting, the vc16
  landscape presentation and the vc17 overlay all work as in
  vc17. A stall recovery reports LOAD_REQUESTED like every other
  reconnect, so the overlay reads "Loading…" through the restart
  and hides at the next first frame.

New tests: `PlayerLoadingTest` gains the HLS stall rule's
boundaries (below/at/past the threshold, no-start, backwards
clock, disabled and custom thresholds) and the retry budget;
`LiveLinksTest` gains the proactive-refresh truth table (fresh
and published Angelcam links at/past/before 100 minutes,
non-Angelcam HLS, MJPEG, YouTube, backwards clock).

Verification (Dec 31, 2026): local Gradle remains non-viable in
the sandbox (the daemon's loopback channel is intercepted by the
egress layer — re-confirmed today with a raw Java socket test:
loopback data never arrives for JVM processes, Python unaffected;
see the harness incident archive, 2026-10-20). The unit suite
therefore ran two ways: (1) the local kotlinc pure-JVM harness
(the route documented in build-logs/SPEC-UPDATE-vc9.md, extended
to the pure files added since — PlayerLoading, YoutubeLive,
CastMedia, PlayerOrientation): **145/145 tests OK, exit 0**,
including the 13 new vc18 tests (7 PlayerLoadingTest HLS-stall
cases, 6 LiveLinksTest proactive-refresh cases). One pre-existing
StreamsTest case (`labelFormats_inFernieZone`) fails only under
the sandbox JDK 17's stale tzdata (it expects Edmonton's
permanent UTC-6; that JDK still applies the old DST rules) and
passes under JDK 21's current tzdata — environmental, untouched
by vc18, and green in CI. (2) CI release run **52966162914**
green — `gradle testDebugUnitTest assembleRelease bundleRelease`
**BUILD SUCCESSFUL**, `gh run watch` exit 0 (the Gradle test task
fails the build on any failure). Test-first was honoured: the new
tests were written before the logic and failed compilation
against vc17's API (unresolved vc18 symbols) before going green.
Per Sean's instruction for this fix, the CI run staged the signed
APK/AAB as a workflow artifact (7-day retention) instead of
publishing a GitHub prerelease; both were downloaded and verified
locally: `aapt2 dump badging` → `ca.seansarrasin.ferniecam`
**versionCode='18' versionName='1.16'**, minSdk 26 / targetSdk
36; `apksigner verify` exit 0, signer SHA-256
`d9e31a194760a8b445bc3dd3abdf7c224d77f8a02756a9ad59f408a3f36f`
— identical to vc5–vc17, so vc18 installs as an update. APK
12,553,046 bytes (sha256
`3ab730bb5859dcc2fb24f83346f6826d4e21e005d305a2055e11b8abf51a7771`);
AAB 11,652,329 bytes (sha256
`3191fc450a48c713d6d0b60a53d57f0772585dce7e4e5ea9b2d6879e9064588f`;
1,600 entries, base manifest + dex present, CRC clean). Copies
in `build-logs/` and in `play-packet-vc18/`. **Nothing was
uploaded to Play Console and no GitHub release was published.**
On-device confirmation (a >2 h Fox viewing crossing the token
expiry, the 25 s stall threshold against the real feeds, the
proactive swap's feel at the 100-minute mark) completes when Sean
installs vc18 — same sandbox emulator limitation as vc1–vc17.

## vc19 (1.17) — live thumbnails in the picker + tap enlarges into the hero (Jan 1, 2027)

Sean's request: "Could we have the thumbnails be a livestream of
the webcam and when you click on it, it just gets bigger?" Sean
approved the build explicitly ("Proceed — tap enlarges to the top
viewer"), clearing the execution-risk block on the design pass.

What shipped (design: `docs/live-thumbnails-spec.md`):
- The five directly playable cameras — Fernie Fox Hotel (HLS via
  Angelcam), Fernie Golf Club (MJPEG), Pass Powderkeg, Lethbridge
  Water Tower, Whoop-Up Drive (HLS) — play muted live thumbnails
  in the picker list. New pure-logic `ThumbPreviews` owns the
  policy: at most 3 concurrent, visible rows only, first-eligible
  in list order, active camera excluded (the hero plays it), HLS
  capped at 320×180 via a track selector with the lowest bitrate
  forced, muted with no audio-focus request, snapshot as poster
  until the first frame.
- No retries in the list: a thumbnail that errors or hits
  PlayerLoading's 25 s HLS stall rule (`isHlsStalled`, read-only
  reuse — the vc18 watchdog itself untouched) is released, its
  cached resolved link evicted, and the row falls back to its
  snapshot until the next full reload clears the failure set.
- YouTube cameras (Griz, Lizard Bowl, White Pass, St. Eugene)
  keep their snapshot thumbnails — vc12's no-inline-embeds ruling
  stands, and their snapshots are YouTube's current live frames.
  Still-photo cameras and user-added streams are unchanged.
- Tapping a playable camera's row enlarges it into the hero
  viewer (it becomes the widget/wallpaper camera; the hero plays
  the same vc13 resolved link the thumbnail was playing — no
  re-resolve), superseding vc14's immediate fullscreen for those
  rows. YouTube rows keep opening the player; fullscreen stays
  available from the hero (picture, ⛶ button, LIVE badge).
  Badges, favourite stars, the widget/wallpaper checkmark and
  the hero refresh/fullscreen controls are untouched.
- The picker list is not a RecyclerView, so the players live in
  a stream-id-keyed pool in MainActivity that survives
  renderRows' wholesale rebuilds (re-attached to re-inflated
  rows, never restarted), with visibility passes on scroll, tab
  switches and row attach/detach.

Verification. (1) Local pure-JVM harness (kotlinc + JUnit, the
route documented in build-logs/SPEC-UPDATE-vc9.md, extended to
the pure files added since): **161/161 tests OK, exit 0** — the
145 pre-existing tests untouched and green, plus 16 new
ThumbPreviewsTest cases (eligibility matrix, playable-kind
mapping, cap/order/active-exclusion selection, failure policy),
written test-first. (Under the sandbox JDK 17 one pre-existing
StreamsTest timezone case fails on that JDK's stale tzdata —
same environmental note as vc18; the full suite passes under
JDK 25 and in CI.) (2) CI release run **53215277080** green —
`gradle testDebugUnitTest assembleRelease bundleRelease`
**BUILD SUCCESSFUL**, `gh run watch` exit 0. (The first vc19 CI
run, 53215149851, failed at mergeDebugResources: item_stream.xml
used the `app:` namespace without declaring it; fixed in commit
242718e.) The CI run staged the signed APK/AAB as a workflow
artifact (7-day retention), no GitHub prerelease; both were
downloaded and verified locally: `aapt2 dump badging` →
`ca.seansarrasin.ferniecam` **versionCode='19'
versionName='1.17'**, minSdk 26 / targetSdk 36; `apksigner
verify` signer SHA-256
`d9e31a194760a8b445bc3dd3abdf7c224d77f8a02756a9ad59f408a3fda3f36f`
— the project's release key, so vc19 installs as an update.
APK 12,569,746 bytes (sha256
`b910ed5838a9a979e74799d802be79d07d99ea47fc2550a56d11be53ca368e3d`);
AAB 11,659,335 bytes (sha256
`795226da759c95f97360cb6abbd098f90496e5a5af3c363f8169976fcf4a2113`).
Copies in `build-logs/` and in `play-packet-vc19/`. **Nothing
was uploaded to Play Console and no GitHub release was
published.** On-device confirmation (five moving thumbnails,
off-screen rows stopping, tap-to-hero enlarge, the Fox thumbnail
surviving an aged Angelcam token via the stall fallback)
completes when Sean installs vc19 — same sandbox emulator
limitation as vc1–vc18.

## Signing
Fresh release keystore generated for this app only, stored at
`build-logs/ci-keystore/fernie-cam-release.jks` (chmod 600, gitignored) with its
credentials in the repo's GitHub Actions secrets (same pattern as Peakswell).
Secrets are never printed in logs or reports.
