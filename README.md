# Ishara

A live voice assistant that works an Android phone, in Punjabi, Hindi or English. Tap the blue button and keep talking. Ishara listens, watches the screen as video, talks back and does the work, until you tap the button again. It uses your own Gemini API key.

- `LiveSession.java`: the open line to Gemini Live. `Ears`, `Mouth` and `Eyes` stream the microphone, the voice and the screen.
- `Hands.java`: everything it can do on the phone. `Screen.java` reads the apps' own text, so taps go by name.
- `Guard.java`: the rules that run on the phone. Anything that spends money needs a Yes, and private apps and fields are never seen.
- Every push to the `ishara` branch builds and tests the app on Android 14 and 16. Put `[release]` in the commit message to publish an APK.
