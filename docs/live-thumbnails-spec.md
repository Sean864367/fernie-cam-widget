# Peak Cams vc19 (1.17) — Live thumbnails in the camera list

Sean's request (Jan 1, 2027): "Could we have the thumbnails be a
livestream of the webcam and when you click on it, it just gets
bigger?" Sean's explicit choices when approving the build:
- Proceed with editing/building/testing in this project.
- Tap on a row enlarges the camera into the top hero viewer
  (supersedes the vc14 row-tap-opens-fullscreen behaviour;
  fullscreen stays one more tap away via the hero picture, the ⛶
  button, and the LIVE badge).

## Design

The picker list is NOT a RecyclerView: rows are inflated into
LinearLayouts inside ScrollViews and rebuilt wholesale by
`renderRows()` on every state change. Live thumbnails therefore
need a stream-id-keyed player pool owned by MainActivity that
survives re-renders, plus explicit visibility passes (there are no
recycling callbacks to hook).

### Eligibility (pure logic — `ThumbPreviews`)

A row gets a live thumbnail when ALL of these hold:
- it is a server stream (carries a meta URL — user-added local
  streams stay snapshot-only, select-only);
- it is not a still-photo camera (kind "image");
- it is not a YouTube camera (vc12 ruled out inline YouTube embeds
  in the picker; their snapshots ARE YouTube's current live frames,
  grabbed server-side, so they stay current without a player).

That yields exactly 5 of the 12 bundled cameras:
- Fernie Fox Hotel — Angelcam; resolves to a plain HLS playlist
  (the hero already plays it in ExoPlayer the same way);
- Fernie Golf Club — MJPEG via the existing `MjpegStreamer`;
- Pass Powderkeg, Lethbridge Water Tower, Whoop-Up Drive — HLS.

Not live: Griz, Lizard Bowl, White Pass, St. Eugene (YouTube);
Cedar Bowl, Turtle Mountain ×2 (still photos); user-added streams.

The playable kind for an eligible row comes from the vc13
resolved-link cache: HLS/MJPEG play; a cached YOUTUBE link (never
expected for the eligible set) degrades to snapshot-only.

### Pool, cap, visibility

- At most **3 concurrent live thumbnails**, chosen as the first
  eligible rows in list order among the rows currently on screen.
- The active camera is excluded (the hero already plays it live).
- Only visible rows play: a scroll/visibility pass runs on scroll,
  on tab switches, and after every render; rows that leave the
  screen release their player/streamer and return to the snapshot.
- HLS thumbs: ExoPlayer from `PlayerFactory.tunedPlayer`, muted,
  no audio focus request, video size capped at **320×180** via a
  track selector (`setMaxVideoSize(320, 180)`, which also forces
  the lowest HLS variant at or above that size — i.e. the lowest
  bitrate these cameras publish).
- The snapshot stays as poster until the first frame renders.
- MJPEG thumbs reuse `MjpegStreamer` into the row's ImageView,
  snapshot poster until the first frame.

### Failure policy — no retries in the list

A thumbnail that errors (player error, MJPEG stream error) or
hits PlayerLoading's HLS stall rule (25 s, `isHlsStalled` —
read-only reuse; the vc18 watchdog logic itself is untouched)
is released, its cached resolved link is evicted (so it is never
replayed blind), and the row falls back to its snapshot until the
next full reload. No retry loop in the list: the hero and the
fullscreen player keep owning recovery, exactly as the design
pass specified.

### Tap behaviour (vc19 change)

`Streams.rowTapAction` is unchanged (it classifies cameras, not
destinations). MainActivity's row tap now:
- live server camera (HLS/MJPEG kinds) → make it the
  widget/wallpaper camera and enlarge it into the hero: the hero
  preview starts it (reusing the same pre-resolved link the
  thumbnail was playing — no re-resolve) and the list scrolls to
  the top so the hero is on screen;
- YouTube camera → unchanged vc14 behaviour (opens the player —
  its live video cannot be embedded in the picker, so "bigger"
  for these cameras is the player, as since vc12);
- still-photo and user-added rows → select-only, unchanged.

Fullscreen remains available from the hero (picture tap, ⛶
button) and from every row's LIVE badge.

### Untouched

Badges, favourite stars, the widget/wallpaper checkmark, the hero
refresh and fullscreen controls, the vc18 hero stall watchdog,
`PlayerLoading` (including `isHlsStalled`), `PlayerFactory`,
`LiveLinks`, the resolved-link cache semantics.

## Tests

New pure-logic `ThumbPreviews` object + `ThumbPreviewsTest`
(test-first): eligibility (kind matrix, local/still/YouTube
exclusions), playable-kind mapping, cap/order/active-exclusion
selection, and the failure policy (`onFailure` releases + marks
failed; failed rows stay snapshot-only until the failure set is
cleared on reload). All 145 existing tests stay untouched.

## Verification

`gradle testDebugUnitTest` and a full assemble, per the Coding
Verification Protocol. NOTE (environment): this sandbox denies
Java loopback TCP, so the Gradle daemon cannot run locally
(documented since Oct 2026 in the harness incident archive; the
probe in this run confirmed it) — verification runs through the
repo's own GitHub Actions workflow, the route every version
vc9–vc18 used. The workflow stages artifacts only: no GitHub
release, no Play upload (Sean gates deployment).
