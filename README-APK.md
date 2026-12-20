# SURI (👻) — native Android shell (Phase 2)

The parts the Termux assistant physically cannot do, as a zero-dependency
Android app: system-wide feedback chip over every app, global
back/home/recents + clipboard paste via accessibility, torch and volume
natively, and the RUN_COMMAND bridge into the Termux brain.

Zero external libraries — plain `android.*` + Kotlin stdlib — so the
GitHub Actions build needs nothing beyond Gradle + the Android Gradle
Plugin, and nothing here can break because of a dependency update.

## Build the APK (GitHub Actions — 3 steps)

1. Create an empty repository on GitHub (name it e.g. `suri-assistant`).
2. Upload this folder's contents to it (`git push`, or drag-and-drop the
   files in the web UI — keep the folder structure, including
   `.github/workflows/`).
3. Open the repo → **Actions** → wait ~2 min → click the run →
   **Artifacts** → download `SURI-debug-apk` → it contains
   `app-debug.apk` (app name **SURI**, icon 👻). Move it to the phone and install (allow
   "install unknown apps" for your browser/file manager once).

Or build locally with Android Studio / `./gradlew assembleDebug` →
`app/build/outputs/apk/debug/app-debug.apk`.

The debug APK is self-signed — perfect for personal use. A signed
release build needs your own keystore; ask when you want it.

## Install checklist (open the app, top to bottom)

1. **Grant microphone** — the wake listening needs it.
2. **Allow draw-over-apps** — the "SURI listening…" chip over YouTube.
3. **Allow Write Settings** — brightness control.
4. **Enable accessibility** (Settings → Accessibility → SURI)
   — back/home/recents + clipboard paste.
5. **Enroll my voice** — 4 sentences, ~30 s. The print is stored in the
   app AND pushed into the Termux kit (`voice_lock.json`) — both sides
   get voice-locked at once. Say it whenever you want to update; your
   Termux voice-print is overwritten with the newer one.
6. **Start listening** — notification appears; the chip follows.

## Notes after the bug-fix pass

- Termux side: set `allow-external-apps = true` in
  `~/.termux/termux.properties` (then restart Termux), or the
  RUN_COMMAND bridge is refused. Step 1 in the app now also asks for the
  Termux RUN_COMMAND permission and notifications.
- The voice check needs its own spoken clip (Android's recognizer can't
  share audio), so: say "hey suri" → wait for *"voice check"* → say
  anything for ~2.6 s → wait for *"Verified ✓"* → say the command.
- "clipboard kya hai" can come back empty: Android 10+ stops
  background apps from reading the clipboard. "paste" still works.
- Voice prints enrolled with the pre-fix build are incompatible
  (the feature math was corrected) — enroll again once.

## How listening works (and its honest limits)

```
SpeechRecognizer hears "hey suri"   ← text wake; ANY voice can trigger
  → chime + vibrate
  → 2.6 s raw capture of the command utterance
  → voice-print verify — only YOUR voice passes
  → SpeechRecognizer transcribes the command
  → DeviceActions routes it; reply = toast + native TTS (pitch-matched)
```

- The voice-lock is real (same MFCC math as the kit's `voice_lock.py`),
  applied to the command utterance — an impostor's "hey suri" chimes,
  then fails verification and nothing runs.
- Android's SpeechRecognizer exposes no audio, so the wake utterance
  itself can't be voice-checked — that's an Android platform limit, and
  the same reason the Termux STT-fallback mode has no voice-lock. The
  whisper.cpp path in the kit checks the wake utterance itself.
- Ordinary speech near the phone can trigger the chime (no wake-word
  gate on the trigger side yet); say "sleep" or tap the notification
  to stop. The Termux assistant (wake word + voice-lock on the same
  clip) is the stricter option.

## What the APK can do

| Say | What happens |
|---|---|
| "torch on / off" | flashlight (native CameraManager) |
| "volume up / down / mute" | native AudioManager |
| "brightness up / down / full" | Write Settings |
| "battery kaisa hai" | battery % + charging state |
| "clipboard kya hai" | clipboard → toast + `clipboard-in.txt` in the kit |
| "paste" | clipboard pasted into the focused text field |
| "go back" / "home screen" / "recent apps" | accessibility global actions |
| "app drawer" | home screen (the swipe itself is Android-blocked) |
| "open youtube / whatsapp / instagram / termux …" | native launch |
| "youtube search lofi beats" / "google <q>" | app/browser search |
| "call 98765…" | dialer opens prefilled (you confirm — no CALL_PHONE permission) |
| anything else | → `suri_ask.py` in Termux (v0.4.0 kit): brain answers via toast + voice in 3–10 s |

## Files

| File | What it is |
|---|---|
| `app/src/main/java/app/suri/assistant/AssistantService.kt` | the listening loop (foreground, mic type) |
| `app/src/main/java/app/suri/assistant/VoicePrint.kt` | Kotlin port of voice_lock.py (FFT, MFCC, enroll/verify, pitch) |
| `app/src/main/java/app/suri/assistant/DeviceActions.kt` | torch/volume/battery/apps/search/dial/paste router |
| `app/src/main/java/app/suri/assistant/Bridge.kt` | RUN_COMMAND bridge: print import, ask-Suri, clipboard |
| `app/src/main/java/app/suri/assistant/AssistantAccessibilityService.kt` | global actions + paste |
| `app/src/main/java/app/suri/assistant/OverlayChip.kt` | the over-everything chip |
| `app/src/main/java/app/suri/assistant/MainActivity.kt` | grants, enrollment, start/stop |
| `.github/workflows/build-apk.yml` | the Actions build |

## Requirements on the phone

- Android 9+ (panel intents on 10+, everything else on 8+).
- The **v0.4.0 kit installed in Termux** for the brain bridge
  (`suri_ask.py` ships with it). Device actions work without Termux.
- Termux + Termux:API installed (RUN_COMMAND target; the permission
  dialog appears on first use).
