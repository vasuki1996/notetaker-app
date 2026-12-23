# Offline Notetaker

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
- **More:** the roadmap, shown as "Coming soon" cards (web lookup, sync, dashboard, reminders, glasses capture...).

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
Audio is never written to disk and never leaves the device. Transcripts and minutes are stored in app-private storage.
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
