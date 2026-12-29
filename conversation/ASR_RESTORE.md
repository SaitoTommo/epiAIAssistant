# Restoring built-in voice input

Built-in microphone speech recognition was intentionally removed from the app package. Manual text-to-speech playback remains enabled.

## Model files to download again

Restore the directory `src/main/assets/sherpa-onnx-x-asr-480ms-streaming-zipformer-transducer-zh-en-int8-2026-06-05/` from [Gilgamesh-J/X-ASR](https://github.com/Gilgamesh-J/X-ASR/tree/main) with these files:

- `encoder.int8.onnx`
- `decoder.onnx`
- `joiner.int8.onnx`
- `tokens.txt`
- `bpe.model`

If the encoder must remain split for Git hosting, place all `encoder.int8.onnx.part001` through `encoder.int8.onnx.part008` files under the matching `src/main/assets-split/` directory and restore the `assembleSherpaAssets` task previously used in `build.gradle.kts`.

## Native arm64 runtime to restore

Restore these files under `src/main/jniLibs/arm64-v8a/` from the same compatible sherpa-onnx/ONNX Runtime build used by X-ASR:

- `libonnxruntime.so`
- `libsherpa-onnx-c-api.so`
- `libsherpa-onnx-cxx-api.so`
- `libsherpa-onnx-jni.so`

All four libraries must come from one compatible release and ABI. Do not mix versions.

## Code and permission wiring

The reference implementations remain in:

- `voice/SherpaAsrController.kt`
- `voice/AsrController.kt`
- `ui/VoiceInputButton.kt`
- `com/k2fsa/sherpa/onnx/`

To restore the feature:

1. Add `android.permission.RECORD_AUDIO` back to `AndroidManifest.xml` and the startup/runtime permission flow.
2. Restore `Listening`, `Transcribing`, and `Thinking` in `VoiceMode.kt`.
3. Reconnect `SherpaAsrController` and `VoiceInputButton` in `MainActivity.kt`, `FloatingAssistPanel.kt`, and `PhoneAiVoiceInteractionSession.kt`.
4. Restore lifecycle cancellation/destruction so microphone capture cannot survive screen or session teardown.
5. Run a clean APK build and verify partial text, final text, cancel, permission denial, and main/floating-window handoff on a physical arm64 device.
