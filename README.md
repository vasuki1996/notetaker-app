# Offline Notetaker (Android)
Fully on-device meeting notetaker: live transcript (Whisper small via sherpa-onnx), speaker labels
(pyannote segmentation + TitaNet embeddings), minutes and action points (Qwen2.5-1.5B via MediaPipe LLM).
Models download once in-app (about 2 GB), then it works in airplane mode. No models or keys in this repo.

Build: `ANDROID_HOME=<sdk> gradle assembleDebug` (JDK 17+). Native sherpa-onnx libs and Kotlin API
are from sherpa-onnx v1.12.20 (Apache-2.0).
