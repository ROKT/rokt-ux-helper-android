# roktux Size Report

Measures how much `roktux` adds to an app's size by comparing a bare Compose app
against the same app with the dependency integrated. The number is indicative for
partners deciding to adopt the SDK.

## How it works

1. `measure_size.sh` builds two release flavors of one app in this standalone Gradle build:
    - **baseline** — a Compose activity showing a `Text`, with no Rokt dependency.
    - **withHelper** — the same app plus `roktux`, calling `RoktLayout` so R8 keeps
      the rendering pipeline. `roktux` comes from the checkout passed as `--root`
      through a composite build, so local source changes are measured directly.
2. Both apps are minified and resource-shrunk by R8. The script reports the APK size
   delta and the uncompressed DEX delta between them. Because the baseline already
   has Compose, the delta is `roktux` plus the dependencies it adds on top.

## Usage

```bash
./measure_size.sh                          # Human-readable output
./measure_size.sh --json                   # Single-line JSON
./measure_size.sh --json --root ../other   # Measure another checkout's roktux
python3 report.py base.json pr.json        # Render the comparison report
```
