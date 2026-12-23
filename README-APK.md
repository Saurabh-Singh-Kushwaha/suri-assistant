# SURI 👻 — Android assistant

A chat assistant for your phone: type or talk, see what it heard and what it
answers. No Termux, no other app, no API key.

## What it does
| Say / type | Result |
|---|---|
| "torch on / off" | flashlight |
| "volume up / down / mute / max", "brightness up / down / full" | device controls |
| "battery", "what time is it", "what is today's date" | phone info |
| "weather in Delhi" | live weather (open-meteo) |
| "12 times 7", "what is 100 divided by 4" | calculator |
| "search black holes" (or say "yes" when SURI offers) | top web results (DuckDuckGo) — only when you ask |
| "remember that …", "my name is …", "what do you remember", "forget …" | memory (kept on the phone) |
| "when I say party mode, torch on" | your own custom commands |
| "google best phones" | opens Google in your browser |
| "open YouTube / WhatsApp / <any installed app>" | launches the app |
| "play despacito on youtube" | YouTube search |
| "call 98765 43210" | opens the dialer prefilled |
| "go back / home / recent apps / paste" | needs the Accessibility setting |
| "click send", "tap the blue button bottom right", "swipe left", "scroll down", "type hello", "what's on the screen" (also Hinglish: "send ko dabao", "neeche scroll karo") | needs the Accessibility setting; sensitive taps ask yes/no first |

## Use
* **Chat:** type and press send, or tap 🎙, speak, and watch your words appear
  live. Replies are spoken (🔊 toggles). Voice recognition uses the Google
  speech service on your phone, so it needs internet.
* **Hands-free:** ⚙ → Hands-free switch, then say "Hey SURI, torch on".
  Everything shows up in the chat.
* ⚙ Setup lists the optional permissions (overlay chip, brightness,
  accessibility). Only the microphone is needed for voice chat.

## Build (GitHub Actions)
Push to `main`. The workflow runs unit tests, builds `app-debug.apk`
(artifact **SURI-debug-apk**), then installs it on an Android 13 emulator
and chats with it (`ci/smoke.py`): maths, time, battery, volume, torch,
opening apps, a Wikipedia answer and live weather.

## Honest limits
* No AI model yet (planned): unknown questions get an offer to search the web.
* Voice-lock (speaker verification) was removed: Android's speech
  recogniser can't share its audio, so it made commands unreliable.
* The emulator test can't test the real microphone, speaker, flash LED or
  Hindi speech; those depend on your phone.


## AI brain
Online: Groq, then Cerebras, then Gemini, whichever has a key. Keys are GitHub secrets `SURI_GROQ_KEY`, `SURI_CEREBRAS_KEY`, `SURI_GEMINI_KEY` compiled in by the release build (no key box in the app). Offline or on any error, SURI quietly uses its built-in rules. Model names can be overridden in prefs if a provider renames them.
