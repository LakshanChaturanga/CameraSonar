<p align="center"><img src="docs/logo.png" width="180" alt="CameraSonar"/></p>

# CameraSonar

Point your phone at the world. CameraSonar **tracks objects**, estimates **how far they are and how fast they move**, and **reads + translates text** — all on-device, with online help only where it's genuinely needed.
Grey + neon-blue minimalist UI, Tektur / JetBrains Mono / Outfit typography, and sound effects on every action.

## Start menu
The app opens on a menu (animated sonar background): **Track objects**, **Translate text**, **Settings** (sound effects, radar beep, phone height) and **About**. The footer reads *CameraSonar Created by Lakshan Chaturanga*. The **MENU** button in the camera view goes back.

## Two pages

**TRACK**
- Real-time detection of 80 object classes (MediaPipe EfficientDet-Lite0, fully offline) with persistent IDs
- Per object: label, confidence, **distance**, **speed (km/h)**, **motion** (approaching / receding / left / right), **time-to-contact**, estimated **size**, **colour**, bearing
- Mini **sonar radar** (top-right) showing every tracked object by bearing and range
- **ANALYZE OBJECT**: 2.4 s deep scan that averages samples into a refined report
- Tap any box (or chip) to lock an object

**TRANSLATE**
- Live OCR boxes on text in view — Latin, Chinese, Devanagari, Japanese, Korean (all bundled, offline); AUTO mode cycles scripts
- Pick *from* (auto-detect) and *to* language — **Sinhala (සිංහල)** included, plus ~60 more
- Offline translation with ML Kit language packs (downloaded once, ~30 MB each, then no network needed)
- **LIVE** mode translates automatically when the text in view settles; copy and speak buttons

## Sound effects
The 5 effects were cut from your supplied mp3 (`app/src/main/res/raw`):

| File | Used for |
|---|---|
| `sfx_scan_ping` | App start, switching to TRACK |
| `sfx_lock_on` | You tap to lock an object |
| `sfx_select` | Taps, selecting objects, toggles |
| `sfx_analyzer` | ANALYZE OBJECT (6 s, from `Analyzer.mp4`; the scan lasts exactly as long) |
| `sfx_radar_beep` | Radar beep (tuned from your sample): two rising chirps for a new object, then a continuous beep while objects are in view — **more objects = longer burst (up to 4), closer = higher pitch + faster rhythm** |
| `sfx_translate` | Translation finished |

Turn sound effects and the radar beep on/off in **Menu → Settings**.

## Build

> **Browser upload skipped the hidden `.github` folder?** GitHub's drag-and-drop uploader ignores folders that start with a dot. Either use *Add file → Create new file*, type `.github/workflows/android.yml` as the name and paste the contents of `github-workflow/android.yml`, or push with git (below).


**GitHub Actions (easiest):** push to GitHub → *Actions* → *Build CameraSonar APK* → download the `CameraSonar-debug-apk` artifact. The workflow downloads the detection model automatically.

**Android Studio:** run `bash scripts/fetch_model.sh` once (downloads `efficientdet_lite0.tflite` into `app/src/main/assets/`), then open the folder and press Run. Android Studio creates the Gradle wrapper for you.

Requires Android 8.0+ (API 26).

## Smart recognition (accurate names) + screen stays on
The on-device detector knows 80 everyday classes and sometimes names things wrongly, so the selected object is double-checked once automatically and again on every **ANALYZE** (`OnlineVision.kt`). Three levels, best available is used, **no key required**:
1. **Your own Anthropic API key** (optional, Menu → Settings): most accurate — exact name, description and real-world size (the size also corrects the distance).
2. **Free keyless online AI** (Pollinations, best effort): a free community service that can be slow, rate-limited or change; the app falls back silently if it fails.
3. **Google ML Kit image labeling** — free, no key, runs on the phone, works offline: compares 400+ everyday labels with the detector's guess and corrects it when it is confident.

Checked objects show **✓ CHECKED** and a one-line note. In levels 1–2 a small crop of the selected object (not the whole camera view) is sent over the internet; turn **SMART RECOGNITION** off in Settings to keep everything on the phone. The screen stays on while the app is open.

## Sensor fusion (stability + accuracy)
CameraSonar reads every motion/environment sensor your phone has (`SensorHub.kt`) and uses them like this:

| Sensor | What it does in the app |
|---|---|
| Game rotation vector (gyro + accelerometer fusion) | Object positions are tracked in a **gravity-aligned world frame**, so turning the phone never looks like the object moving. Boxes are pre-shifted by the camera rotation before matching (tracking survives fast pans) and the overlay is shifted every frame to stay glued to the live preview (no lag/jitter). Each camera frame is matched to the rotation at its own timestamp. |
| Gyroscope | Motion-blur gate: detection/OCR frames are skipped during fast pans, and OCR waits until you hold steady. |
| Accelerometer | Detects the phone itself moving (walking); speed then shows as `~` and the note says it is relative to you. Also feeds the STEADY % meter. |
| Pitch (from rotation) + camera height | **Ground-plane distance** for things standing on the floor, fused with the size-based estimate. Also rescues distance when an object is cut off by the frame. Long-press the sensor strip to set how high you hold the phone. |
| Rotation vector + magnetometer | Compass heading of the camera and of each tracked object. MAG ⚠ warns about magnetic interference. |
| Light sensor | Low-light warning and a TORCH ? hint on the torch button. |
| Proximity | Pauses analysis when the phone is covered / in a pocket. |
| Barometer | Relative altitude change (ΔALT) since launch. |

Optical/electronic stabilisation of the camera is deliberately switched off: it moves the image without the gyro knowing, which would corrupt the geometry. Stabilisation is done in software from the sensor data instead. Step counter/detector sensors are not used because they need an extra permission.

## Honest limits
- **Distance/speed are monocular estimates.** Distance uses the pinhole model with typical real-world sizes per class and your camera's real focal length; expect roughly ±15–25 % when the object is fully visible and upright (the ground-plane cue helps for things on the floor, if the camera-height setting is right), worse when partly out of frame (the app says so). Speed is *relative to the phone* — if you move, still objects appear to move.
- **Sinhala as a target language works online only** (no offline pack exists in ML Kit). The online path uses the unofficial public Google Translate web endpoint; for a production app swap it for the official Cloud Translation API (`TranslateEngine.googleOnline`).
- **OCR cannot read Sinhala/Tamil/Arabic script yet** (ML Kit has no model for them) — those can be translated *into*, not scanned *from*. Adding Tesseract with `sin.traineddata` is the natural next step.
- Offline translation needs each language pack downloaded once while online (it starts automatically when you pick a language).

## Project layout
```
app/src/main/java/com/camerasonar/app/
  MainActivity.kt      camera, pages, UI logic
  TrackerEngine.kt     IDs, distance, velocity, time-to-contact
  ObjectSizes.kt       real-world size table (80 classes)
  SonarOverlayView.kt  boxes + radar + OCR overlays
  TextEngine.kt        on-device OCR   |  TranslateEngine.kt  offline/online translation
  SensorHub.kt         all sensors -> rotation, blur gate, compass, light, baro
  Geo.kt               device/world geometry, pan compensation
  SoundFx.kt  Fonts.kt  Languages.kt  ColorNamer.kt
```

## Credits & licenses
Fonts: Tektur, JetBrains Mono, Outfit — SIL Open Font License 1.1 (`/licenses`). Detection model: EfficientDet-Lite0 (Apache-2.0, Google MediaPipe). ML Kit and MediaPipe are subject to Google's terms.
