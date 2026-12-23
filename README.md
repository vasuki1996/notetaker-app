# Rekaton (offline notetaker)

A private notetaker for people who wear Lenskart smart glasses and talk to people all day: doctors, landlords,
classes, family plans and work meetings, often in Hinglish. It records, transcribes, says who spoke,
writes minutes and action points, and answers questions about past meetings.
**Everything runs on the phone. After a one-time model download it works in airplane mode.**

Built for the Lenskart x GrowthX VisionHack, AI + Hardware track, problem 3 (meeting notes, fully offline).
The phone microphone stands in for the glasses microphone.

## What it does
- **Record:** live transcript while you talk. Recording continues with the screen off (foreground service).
- **Who said what:** speakers are separated after you stop and can be renamed ("Speaker 1" to "Dr Rao").
- **Minutes and action points:** summary, key points, decisions, action items. The prompt forbids inventing owners or dates and writes "not stated".
- **Meetings:** every recording is saved on the phone only.
- **Ask:** chat about one meeting or all meetings. Answers use only your saved notes.
- **Assistant:** chat with voice input, general questions, and phone actions (alarm, timer, calendar) behind a confirm card. Optional web lookup with cited sources.
- **Follow-ups:** review reminders found in a meeting, add them to your calendar, export an .ics file, or share a recap to WhatsApp (nothing is sent until you tap send in WhatsApp). The phone can also read the minutes aloud.
- **Privacy lock:** optional fingerprint or screen lock when the app opens. It hides the screens; it does not encrypt the stored data.
- **Settings:** privacy lock, model switch (fast Qwen or quality Phi), recordings and data management, and the roadmap, shown as "Coming soon" cards (sync, dashboard, play the moment, voices I know, glasses capture...).

## Web lookup (optional)
It turns on when the phone has working internet and can be switched off. It is for live facts: weather (Open-Meteo), news (Google News), crypto, exchange rates and index quotes (CoinGecko, open.er-api.com, Yahoo Finance), and general search (DuckDuckGo, then the result pages are read). What leaves the phone is the question you typed, or the search text you approved when a search draws on a meeting. Audio and notes are never sent.

## Storage
Meetings and chats live in a SQLite database in the app's private storage. Updates keep it, and old data is migrated, never dropped. Always update with `adb install -r`, and sign every build with the same key, or Android makes you uninstall and the data is lost. Cloud backup is off.

## Build
`gradle assembleDebug` (JDK 17, Android SDK 35). The sherpa-onnx native libraries are included under `app/src/main/jniLibs`.

## On-device stack (no cloud calls)
| Step | Model | Runtime |
|---|---|---|
| Speech detection | Silero VAD | sherpa-onnx |
| Speech to text (Hindi, English, mixed) | Qwen3-ASR 0.6B int8 | sherpa-onnx 2.0.4 |
| Who spoke | pyannote segmentation 3.0 + NeMo TitaNet-small embeddings, clustering | sherpa-onnx |
| Minutes and chat | Phi-4-mini (quality) or Qwen2.5-1.5B (fast), q8 | MediaPipe LLM Inference |

Models are not in this repo. The app downloads them once (about 3 GB fast, 5 GB quality) in a background service
with resume, then never needs the network. Target device: Nothing Phone (4a) Pro, 12 GB, Snapdragon 7 Gen 4.

## Flow
mic -> VAD -> Qwen3-ASR (live lines) -> stop -> diarization -> speaker-labelled transcript -> LLM minutes -> saved JSON in app storage -> chat retrieves notes and answers with the LLM.

## Build
JDK 17+, Android SDK 35. `ANDROID_HOME=<sdk> gradle assembleDebug`. Unit tests: `gradle testDebugUnitTest`.
The native sherpa-onnx libraries and Kotlin API under `app/src/main/` come from sherpa-onnx v2.0.4 (Apache-2.0).

## Privacy
Audio never leaves the device. By default each recording is also saved as a .wav in Downloads/Rekaton so you can open it in a file manager (Settings can switch this off and delete recordings). Files in that shared folder can be read by other apps with file access, and the privacy lock does not cover them. Transcripts and minutes are stored in app-private storage.
The INTERNET permission is used for the one-time model download and for the optional **Web** switch in the assistant (on automatically while the phone has working internet, can be turned off, and never used offline). With Web on, the question you type, or a search text you approve first is sent, to DuckDuckGo's instant-answer API and Wikipedia; meeting notes and audio are never sent.

## Known limits (honest)
- Hinglish accuracy has not been measured yet on a labelled set; see EVAL.md for the plan and results.
- Speaker separation needs a quiet room and turns of a few seconds; overlapping speech is merged.
- The 3.8B model needs about 4 GB of free RAM; use the fast model on busy phones.
- Hour-long meetings are summarised in chunks, which loses detail.

## Roadmap
Google sign-in with encrypted sync and a web dashboard, reminders and calendar, WhatsApp recap,
tap-to-hear the source moment, voice memory with consent, smart-glasses capture, spoken recap, privacy lock,
Kannada/Tamil/Telugu and mixed speech.
