# Blood Browser for Android (personal build)

A minimal Android app (package `com.hark.bloodbrowser`, arm64-v8a, Android 9+/API 28+)
that runs the **Blood Browser** engine from
https://github.com/context-dot-dev/blood-browser (tag v0.1.14) on the phone as a
loopback-only HTTP server and shows what it renders. The app never renders a site
with WebView: the screenshots and the Reader text come from the engine.

## What's inside

| Path | What it is |
| --- | --- |
| `app/AndroidManifest.xml` | INTERNET is the only permission; `extractNativeLibs=true` |
| `app/src/com/hark/bloodbrowser/EngineServer.java` | starts `libbloodbrowser.so serve --host 127.0.0.1 --port <random> --token-file … -j 1 --memory-mb 768 --block-private-networks`, waits for `/health` |
| `app/src/com/hark/bloodbrowser/MainActivity.java` | address bar (non-URLs go to `https://html.duckduckgo.com/html/?q=`), Go, back history, Page/Reader tabs, loading and error states |
| `app/src/com/hark/bloodbrowser/Markdown.java` | small Markdown renderer for the Reader tab; links are tappable and navigate in-app |
| `app/shim/bbcompat.c` | our own 60-line LD_PRELOAD shim: maps `/etc/resolv.conf` (missing on Android) to a file the app writes with the active network's DNS servers |
| `app/jniLibs/arm64-v8a/libbloodbrowser.so` | the engine executable, built from official source for `aarch64-unknown-linux-android28` |
| `app/res/…` | red drop adaptive icon (vector) |
| `build-apk.sh` | aapt2 → javac → d8 → zip → zipalign → apksigner (no Gradle) |
| `keystore/` | freshly generated signing key and its password (keep private; needed to ship updates) |
| `upstream/` | the official release files (binary .gz, SHA256SUMS, install.sh) and the v0.1.14 source checkout |

## How a page loads

One request per navigation: `POST /v1/render` with
`outputs: ["screenshot","markdown","data"]`, `full_page: true`, the phone's width in
CSS px, device scale (≤2), JPEG q80, and a small script that returns every link's
box. The Page tab shows the full-page screenshot in 1024-px strips (so no bitmap
exceeds GPU texture limits); tapping a link area on the screenshot follows it. The
Reader tab shows the engine's Markdown. DuckDuckGo `/l/?uddg=` redirect links are
unwrapped to their destination.

Engine environment: `HOME`/`XDG_*` → app storage, `TMPDIR` → cache,
`FONTCONFIG_FILE` → a generated fonts.conf listing `/system/fonts` (the engine reads
`<dir>` entries), `LD_PRELOAD` → libbbcompat.so, `BLOOD_ANDROID_RESOLV_CONF` → DNS file.

## Rebuilding

```sh
./build-apk.sh        # needs JDK, Android build-tools 34 (+ 35.0.1 d8.jar), platform 34
```

See the final report for what was and wasn't tested.

## Build status

See `STATUS.md`. The engine compile needs about 17 GB of RAM and has not been done yet,
so there is no release APK. `build/pipeline-test/BloodBrowser-PLACEHOLDER-engine.apk`
only tests the pipeline. Its engine is a hello-world stub. Do not install it.

## Building the engine with GitHub Actions

The engine compile needs about 17 GB (memory + swap ≥ 20 GB), so it runs in
`.github/workflows/engine.yml` on a GitHub-hosted `ubuntu-24.04` runner with a large
swapfile. The workflow clones the official `context-dot-dev/blood-browser` tag
`v0.1.14` (commit `f0302b6f…` checked), installs the pinned Blood 0.0.21 toolchain with
upstream's own `install.sh toolchain` (installer SHA-256 pinned), downloads NDK r27c from
dl.google.com (SHA-1 + size checked), builds `libbbcompat.so` and
`blood build app.main --target android-arm64` (release, `--dev` fallback), and uploads
`libbloodbrowser.so`, `libbbcompat.so`, `SHA256SUMS`, and `inspect.txt` (file/readelf).
Run it from the Actions tab → engine → Run workflow. Put both `.so` files in
`app/jniLibs/arm64-v8a/` and run `./build-apk.sh` with your own keystore.

The signing keystore is never committed.
