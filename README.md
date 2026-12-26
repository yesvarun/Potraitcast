# Ishara

Voice control for an Android phone, in Punjabi, Hindi or English. Tap the floating button, say the task, and Ishara opens apps, taps, scrolls and types. It uses your own Gemini API key.

- `Guard.java` holds the safety rules that run on the phone: what needs a Yes, and which apps and fields are never touched.
- `Agent.java` is the task loop. `Prompt.java` has the instructions and the list of actions.
- Every push to the `ishara` branch builds and tests the app on Android 14 and 16. Put `[release]` in the commit message to publish an APK.
