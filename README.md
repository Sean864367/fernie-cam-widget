# Fernie Cam Widget

A tiny Android app + home-screen widget that keeps a live webcam frame on
Sean's home screen. Multi-stream: the Fernie Fox Hotel cam (Fernie, BC) is
preloaded; more streams can be added in the app or in `streams.json`.

## How it works

Angelcam (the hotel cam's provider) has no snapshot endpoint and its HLS
playlist URL carries a ~2-hour token, so frames are extracted server-side:

1. `.github/workflows/snapshot.yml` runs every 15 min:
   `scripts/grab_snapshots.py` reads `streams.json`, pulls one current frame
   per stream (Angelcam HLS segment extraction, or a direct snapshot image),
   rejects near-black frames, and force-pushes the results to the `snapshot`
   branch as `<id>.jpg` + `<id>.json` + `index.json`.
2. The widget downloads the active stream's JPEG (30-min widget period),
   caches the last good frame on-device, and shows the stream name +
   capture time. Tapping the widget opens the in-app stream picker.

## Install (Pixel)

Download `fernie-cam-vc2.apk` from the latest release, open it, allow the
install when prompted. Then long-press the home screen → **Widgets** →
**Fernie Cam** → drag it onto the home screen.

**Live wallpaper (vc2):** open the app → **Set as wallpaper** → **Set
wallpaper**. Your background becomes the active stream's latest frame,
refreshed about every 30 minutes; switch streams in the app and the
wallpaper follows.

## Adding a server-side stream

Add an entry to `streams.json` (`kind: "angelcam"` with an `iframe_url`, or
`kind: "image"` with a `source_url`) and the next snapshot run picks it up.
Streams added inside the app are stored on the phone; snapshot-image URLs
work immediately, webpage URLs are tap-through until added here.

## Build

`.github/workflows/android-release.yml` (manual dispatch) runs the unit
tests and publishes a signed release APK as a prerelease asset. Signing uses
a dedicated keystore whose credentials live only in this repo's Actions
secrets (local backup: `build-logs/ci-keystore/`, gitignored).

See `SPEC.md` for the full spec, edge-case matrix, and verification record.
