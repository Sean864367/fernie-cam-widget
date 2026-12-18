#!/usr/bin/env python3
"""Grab one live frame per configured stream (see streams.json).

Stream kinds:
  angelcam — the provider page embeds an Angelcam player. Angelcam has no
             public snapshot endpoint, and its HLS playlist URL carries a
             ~2 h JWT, so: fetch the iframe page -> extract fresh playlist
             URL -> fetch playlist -> download the newest real "video"
             MPEG-TS segments (the window also contains a black "loading"
             slate segment, and in-playlist seeking is unreliable because
             discontinuities reset timestamps) -> extract one frame.
  image    — the source URL is a JPEG/PNG snapshot the camera/provider
             republishes; download, validate, and republish it normalized.
  mjpeg    — the camera serves a motion-JPEG stream directly; ffmpeg reads
             the first frame off the wire.
  youtube  — the camera is a YouTube live stream (vc12). YouTube serves a
             live thumbnail (i.ytimg.com/vi/<id>/hqdefault_live.jpg) only
             while the stream is actually live — a dead/offline stream
             404s (verified Dec 17, 2026 against a removed stream id) —
             so that thumbnail is both the frame source and the liveness
             signal: 200 -> download + normalize it like an image frame
             and publish "youtube_live": true; 404 -> publish
             "youtube_live": false via the failure path (previous frame
             kept) so the app can show an honest offline state.
  hls      — a live HLS stream. A per-provider "resolver" turns the
             stream's public page/token into a fresh playlist URL:
               hdontap — playlist URL embedded in the HDOnTap stream page
               hdrelay — streamUrl from the HDRelay player-profile API
               nest    — live_stream_host + uuid from the Nest public-share
                         API (video.nest.com cameras.get_by_public_token);
                         the playlist needs "?public=<share token>"
             With no resolver, "playlist_url" is used as-is.
             ffmpeg then extracts one frame from the live edge.

Most sources are genuine live video feeds. The "image" kind is the one
exception: still-photo cameras Sean explicitly approved keeping in vc7
(Dec 7, 2026) on the condition that the app labels them honestly as
still photos, never as live video — the "kind" published in each
stream's meta JSON and in index.json is what the app labels from.
A stream may set "min_luma" to
override the near-black rejection floor (dark night scenes on unlit
roads/slopes measure below the default 40; a true black slate is ~16).

Every frame is validated (decodable, mean luma >= threshold — the Angelcam
black slate measures ~16, real frames ~97 at night, more in daylight) and
downscaled to 960 px wide. A stream that fails keeps its previously
published frame: this script only overwrites on success.

Outputs in the output dir, per stream <id>: <id>.jpg, <id>.json
({"captured_at_utc": ...}), plus index.json listing all streams that have
a frame, and snapshot.jpg/snapshot.json as an alias of the first stream.

vc3: <id>.json also carries the stream's current live-playback URL for the
app's in-app player — "hls_url" + "hls_fetched_at_utc" for HLS streams
(the Angelcam URL carries a ~2 h JWT and the HDOnTap URL is signed, so the
app re-reads this JSON when the player opens and once more on a playback
error), or "mjpeg_url" for the direct-MJPEG camera. vc12: a YouTube
stream's <id>.json carries "youtube_id" + "youtube_live" (see the youtube
kind above). A failed grab still
refreshes the live-URL fields of the previously published <id>.json when a
fresh URL was resolved before the failure, so the player is not stuck with
an expired URL just because frame extraction hiccuped.

Usage: grab_snapshots.py [streams.json] [out_dir]
Exit: 0 if at least one stream updated (or all were already fresh-failed
but a previous frame exists), 1 if nothing could be published at all.
"""
import http.client
import json
import re
import subprocess
import sys
import urllib.error
import urllib.parse
import urllib.request
from datetime import datetime, timedelta, timezone
from pathlib import Path

UA = {"User-Agent": "Mozilla/5.0 (X11; Linux x86_64) FernieCamSnapshot/1.0"}
OUT_WIDTH = 960
SEGMENT_SECONDS = 6
FRAME_OFFSET_IN_NEWEST = 2
MIN_MEAN_LUMA = 40.0


def _fetch_bytes_retry(url: str) -> bytes:
    # One retry: some provider pages/CDNs occasionally close the connection
    # mid-body (http.client.IncompleteRead) on the first attempt.
    last_exc: Exception | None = None
    for attempt in range(2):
        try:
            req = urllib.request.Request(url, headers=UA)
            with urllib.request.urlopen(req, timeout=30) as resp:
                return resp.read()
        except Exception as exc:
            last_exc = exc
            if attempt == 0:
                import time
                time.sleep(3)
    assert last_exc is not None
    raise last_exc


def fetch_text(url: str) -> str:
    return _fetch_bytes_retry(url).decode("utf-8", "ignore")


def fetch_bytes(url: str) -> bytes:
    return _fetch_bytes_retry(url)


# ---------------------------------------------------------------- angelcam

def angelcam_playlist_url(iframe_url: str) -> str:
    html = fetch_text(iframe_url)
    # The URL is JS-escaped in the page (\/ and \uXXXX sequences).
    html = html.replace("\\/", "/")
    html = re.sub(r"\\u([0-9a-fA-F]{4})", lambda m: chr(int(m.group(1), 16)), html)
    m = re.search(r"https://[^\"'\s]+?playlist\.m3u8\?token=[^\"'\s]+", html)
    if not m:
        raise RuntimeError("no HLS playlist URL found in Angelcam iframe page")
    return m.group(0)


def parse_video_segments(playlist: str) -> list[tuple[datetime, str]]:
    lines = [line.strip() for line in playlist.splitlines() if line.strip()]
    segments: list[tuple[datetime, str]] = []
    for i, line in enumerate(lines):
        if not line.startswith("#EXTINF") or i + 1 >= len(lines):
            continue
        title = line.split(",", 1)[1] if "," in line else ""
        if not title.startswith("video"):
            continue  # "loading" slate segment
        ts = title.split(";", 2)[-1]
        start = datetime.fromisoformat(ts.replace("Z", "+00:00"))
        segments.append((start, lines[i + 1]))
    if not segments:
        raise RuntimeError("playlist contains no video segments (camera offline?)")
    return segments


def grab_angelcam(stream: dict, tmp_jpg: Path, live: dict) -> datetime:
    playlist_url = angelcam_playlist_url(stream["iframe_url"])
    live["hls_url"] = playlist_url
    live["hls_fetched_at_utc"] = datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
    # vc4: the app resolves a fresh playlist from this page itself when
    # the published hls_url has gone stale (token ~2 h, runs ~6-8 h apart).
    live["iframe_url"] = stream["iframe_url"]
    # Right after a stream (re)start the ~18 s window can hold only "loading"
    # slate segments for a few seconds; poll briefly for a real video segment.
    segments: list[tuple[datetime, str]] = []
    for attempt in range(5):
        playlist = fetch_text(playlist_url)
        try:
            segments = parse_video_segments(playlist)
            break
        except RuntimeError:
            if attempt == 4:
                raise
            import time
            time.sleep(7)
    base = playlist_url.rsplit("/", 1)[0] + "/"
    newest_start, _ = segments[-1]
    chosen = segments[-2:]  # previous + newest, so the decoder has context
    ts_bytes = b"".join(fetch_bytes(base + path) for _, path in chosen)
    seek = SEGMENT_SECONDS * (len(chosen) - 1) + FRAME_OFFSET_IN_NEWEST
    extract_frame_from_ts(ts_bytes, seek, tmp_jpg)
    return newest_start + timedelta(seconds=FRAME_OFFSET_IN_NEWEST)


# ------------------------------------------------------------------- image

def normalize_still(raw: bytes, tmp_jpg: Path) -> None:
    """Normalize downloaded still-image bytes to a validated JPEG frame."""
    tmp_src = tmp_jpg.with_suffix(".src")
    tmp_src.write_bytes(raw)
    try:
        cmd = [
            "ffmpeg", "-y", "-loglevel", "error", "-i", str(tmp_src),
            "-frames:v", "1", "-vf", f"scale={OUT_WIDTH}:-2", "-q:v", "4",
            str(tmp_jpg),
        ]
        subprocess.run(cmd, check=True, timeout=60)
    finally:
        tmp_src.unlink(missing_ok=True)


def grab_image(stream: dict, tmp_jpg: Path, live: dict) -> datetime:
    # Some providers (Alberta 511) 403 non-browser clients / hotlinkers:
    # present a browser UA and the stream's own page as Referer.
    headers = {
        "User-Agent": "Mozilla/5.0 (X11; Linux x86_64; rv:128.0) Gecko/20100101 Firefox/128.0",
        "Referer": stream.get("page_url", stream["source_url"]),
    }
    req = urllib.request.Request(stream["source_url"], headers=headers)
    with urllib.request.urlopen(req, timeout=30) as resp:
        raw = resp.read()
    normalize_still(raw, tmp_jpg)
    return datetime.now(timezone.utc)


# ----------------------------------------------------------------- youtube

def grab_youtube(stream: dict, tmp_jpg: Path, live: dict) -> datetime:
    video_id = stream["youtube_id"]
    live["youtube_id"] = video_id
    # vc12: the app plays the stream in an embedded YouTube player; this
    # grabber only supplies the picker's/widget's frame and the liveness
    # flag. YouTube serves hqdefault_live.jpg ONLY while the stream is
    # live (a removed/offline stream 404s — verified Dec 17, 2026), so
    # the thumbnail doubles as the liveness probe.
    thumb_url = f"https://i.ytimg.com/vi/{video_id}/hqdefault_live.jpg"
    headers = {
        "User-Agent": "Mozilla/5.0 (X11; Linux x86_64; rv:128.0) Gecko/20100101 Firefox/128.0",
        "Referer": stream.get("page_url", ""),
    }
    req = urllib.request.Request(thumb_url, headers=headers)
    try:
        with urllib.request.urlopen(req, timeout=30) as resp:
            raw = resp.read()
    except urllib.error.HTTPError as exc:
        if exc.code == 404:
            # Offline: main() merges `live` into the previously published
            # meta on the failure path, so the app learns the stream is
            # down (and keeps showing the last frame in the picker)
            # instead of embedding a dead player.
            live["youtube_live"] = False
            raise RuntimeError(
                "YouTube live stream offline (no live thumbnail)") from exc
        raise
    live["youtube_live"] = True
    normalize_still(raw, tmp_jpg)
    return datetime.now(timezone.utc)


# ------------------------------------------------------------------- mjpeg

def grab_mjpeg(stream: dict, tmp_jpg: Path, live: dict) -> datetime:
    live["mjpeg_url"] = stream["source_url"]
    started = datetime.now(timezone.utc)
    extract_frame_from_url(stream["source_url"], tmp_jpg, timeout=90)
    return started


# --------------------------------------------------------------------- hls

def fetch_json(url: str) -> dict:
    last_exc: Exception | None = None
    for attempt in range(4):
        try:
            return json.loads(_fetch_bytes_retry(url).decode("utf-8", "ignore"))
        except http.client.IncompleteRead as exc:
            # Some provider APIs (HDRelay) lose the final chunk terminator
            # through proxies; if the partial body is already a complete
            # JSON document, it is safe to use.
            try:
                return json.loads(exc.partial.decode("utf-8", "ignore"))
            except Exception:
                last_exc = exc
        except Exception as exc:  # noqa: BLE001 - retried below
            last_exc = exc
        if attempt < 3:
            import time
            time.sleep(3)
    assert last_exc is not None
    raise last_exc


def resolve_hdontap(stream: dict) -> str:
    html = fetch_text(stream["page_url"]).replace("\\u0026", "&")
    m = re.search(
        r"https://live\.hdontap\.com/hls/[^\s\"'\\<>]+?/playlist\.m3u8\?[^\s\"'\\<>]+",
        html)
    if not m:
        raise RuntimeError("no HLS playlist URL found in HDOnTap page")
    return m.group(0)


def resolve_hdrelay(stream: dict) -> str:
    html = fetch_text(stream["page_url"])
    m = re.search(r"https://watch\.hdrelay\.io/player\.html\?([^\s\"'<>]+)", html)
    if not m:
        raise RuntimeError("no HDRelay player iframe found on page")
    query = m.group(1).replace("&#038;", "&").replace("&amp;", "&")
    params = urllib.parse.parse_qs(query)
    cam = params["cam"][0]
    profile = params["profile"][0]
    parent = urllib.parse.quote(stream["page_url"], safe="")
    data = fetch_json(
        f"https://watch.hdrelay.io/api/player-profile/{cam}/{profile}"
        f"?parent={parent}")
    if data.get("camOffline"):
        raise RuntimeError("HDRelay reports the camera is offline")
    url = data.get("streamUrl")
    if not url:
        raise RuntimeError("HDRelay profile response has no streamUrl")
    return url


def resolve_nest(stream: dict) -> str:
    token = stream["share_token"]
    data = fetch_json(
        "https://video.nest.com/api/dropcam/cameras.get_by_public_token"
        f"?token={token}")
    items = data.get("items") or []
    if not items:
        raise RuntimeError("Nest public-token lookup returned no camera")
    cam = items[0]
    if not cam.get("is_online") or not cam.get("is_streaming"):
        raise RuntimeError("Nest camera reports offline / not streaming")
    return (f"https://{cam['live_stream_host']}/nexus_aac/{cam['uuid']}"
            f"/playlist.m3u8?public={token}")


HLS_RESOLVERS = {
    "hdontap": resolve_hdontap,
    "hdrelay": resolve_hdrelay,
    "nest": resolve_nest,
}


def grab_hls(stream: dict, tmp_jpg: Path, live: dict) -> datetime:
    resolver = stream.get("resolver")
    if resolver:
        playlist_url = HLS_RESOLVERS[resolver](stream)
    else:
        playlist_url = stream["playlist_url"]
    live["hls_url"] = playlist_url
    live["hls_fetched_at_utc"] = datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
    started = datetime.now(timezone.utc)
    extract_frame_from_url(playlist_url, tmp_jpg, timeout=150)
    return started


# ------------------------------------------------------------------ shared

def extract_frame_from_url(url: str, out_jpg: Path, timeout: int = 120) -> None:
    cmd = [
        "ffmpeg", "-y", "-loglevel", "error",
        "-rw_timeout", "20000000",
        "-i", url,
        "-frames:v", "1",
        "-vf", f"scale={OUT_WIDTH}:-2",
        "-q:v", "4",
        str(out_jpg),
    ]
    subprocess.run(cmd, check=True, timeout=timeout)


def extract_frame_from_ts(ts_bytes: bytes, seek_seconds: int, out_jpg: Path) -> None:
    tmp_ts = out_jpg.with_suffix(".tmp.ts")
    tmp_ts.write_bytes(ts_bytes)
    try:
        cmd = [
            "ffmpeg", "-y", "-loglevel", "error",
            "-i", str(tmp_ts),
            "-ss", str(seek_seconds),
            "-frames:v", "1",
            "-vf", f"scale={OUT_WIDTH}:-2",
            "-q:v", "4",
            str(out_jpg),
        ]
        subprocess.run(cmd, check=True, timeout=120)
    finally:
        tmp_ts.unlink(missing_ok=True)


def mean_luma(jpg: Path) -> float:
    cmd = [
        "ffmpeg", "-loglevel", "error", "-i", str(jpg),
        "-vf", "format=gray", "-f", "rawvideo", "-",
    ]
    raw = subprocess.run(cmd, check=True, capture_output=True, timeout=60).stdout
    if not raw:
        raise RuntimeError("could not decode extracted frame")
    return sum(raw) / len(raw)


GRABBERS = {
    "angelcam": grab_angelcam,
    "image": grab_image,
    "mjpeg": grab_mjpeg,
    "hls": grab_hls,
    "youtube": grab_youtube,
}


def main() -> int:
    config_path = Path(sys.argv[1] if len(sys.argv) > 1 else "streams.json")
    out_dir = Path(sys.argv[2] if len(sys.argv) > 2 else "out")
    out_dir.mkdir(parents=True, exist_ok=True)
    config = json.loads(config_path.read_text())
    streams = config["streams"]

    updated = 0
    for stream in streams:
        sid = stream["id"]
        tmp_jpg = out_dir / f"{sid}.tmp.jpg"
        live: dict = {}
        try:
            captured = GRABBERS[stream["kind"]](stream, tmp_jpg, live)
            luma = mean_luma(tmp_jpg)
            min_luma = float(stream.get("min_luma", MIN_MEAN_LUMA))
            if luma < min_luma:
                raise RuntimeError(f"near-black frame rejected (mean luma {luma:.1f})")
            tmp_jpg.replace(out_dir / f"{sid}.jpg")
            meta = {
                "captured_at_utc": captured.astimezone(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
                "mean_luma": round(luma, 1),
                "kind": stream["kind"],
            }
            meta.update(live)
            (out_dir / f"{sid}.json").write_text(json.dumps(meta, indent=2) + "\n")
            updated += 1
            print(f"OK   {sid} captured {meta['captured_at_utc']} (mean luma {luma:.1f})")
        except Exception as exc:  # per-stream failure must not kill the run
            tmp_jpg.unlink(missing_ok=True)
            print(f"FAIL {sid}: {exc} — keeping previous frame if any")
            # The live URL may still have been freshly resolved before the
            # failure — refresh it in the published meta so the app's player
            # is not stuck with an expired URL until the next success.
            meta_file = out_dir / f"{sid}.json"
            if live and meta_file.exists():
                try:
                    meta = json.loads(meta_file.read_text())
                    meta.update(live)
                    meta_file.write_text(json.dumps(meta, indent=2) + "\n")
                    print(f"     {sid}: live URL refreshed in published meta")
                except Exception:
                    pass

    # Index of every configured stream that currently has a frame + metadata.
    index_streams = []
    for stream in streams:
        sid = stream["id"]
        meta_file = out_dir / f"{sid}.json"
        if (out_dir / f"{sid}.jpg").exists() and meta_file.exists():
            meta = json.loads(meta_file.read_text())
            index_streams.append({
                "id": sid,
                "name": stream["name"],
                "page_url": stream["page_url"],
                "kind": stream["kind"],
                "captured_at_utc": meta.get("captured_at_utc"),
            })
    (out_dir / "index.json").write_text(
        json.dumps({"streams": index_streams}, indent=2) + "\n")

    # Back-compat alias: snapshot.jpg/json = first stream's frame.
    if index_streams:
        first = index_streams[0]["id"]
        (out_dir / "snapshot.jpg").write_bytes((out_dir / f"{first}.jpg").read_bytes())
        (out_dir / "snapshot.json").write_bytes((out_dir / f"{first}.json").read_bytes())

    print(f"{updated}/{len(streams)} streams updated; {len(index_streams)} publishable")
    return 0 if index_streams else 1


if __name__ == "__main__":
    sys.exit(main())
