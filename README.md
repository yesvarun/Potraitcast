# Dubhashiya (दुभाषिया)
An Android browser that shows live translated subtitles over any video that plays in it.

- If the video has its own captions, those are translated. If not, the app listens to the video on the phone and translates what is said.
- Languages are downloaded once; hearing, language detection and translation all run on the phone.
- Speech: Omnilingual ASR 300M and SenseVoice through sherpa-onnx. Translation and text language ID: Google ML Kit.

The APK is built, tested on an emulator and released by GitHub Actions. Put `[release]` in the commit message to publish.
