# Samendra AI Agent

Android app + FastAPI backend starter project.

## Features
- Bengali/English voice input (Android SpeechRecognizer) and spoken replies (TextToSpeech)
- Local conversation memory (SharedPreferences)
- Web search through OpenAI Responses API `web_search` tool
- Document analysis through Responses API file inputs (PDF, DOCX, XLSX, PPTX, TXT, CSV, etc.)
- Land calculator: Heron's formula, rectangle, triangle area, unit conversion (sq ft, decimal, satak, acre, kani)

## Important
This is a source project, not a prebuilt APK. Build it with Android Studio / Gradle and an Android SDK.
The OpenAI API key belongs ONLY on the backend. Never put it in the Android app.
Use HTTPS for the backend in production.

## 1. Backend setup
```bash
cd backend
python -m venv .venv
# Windows: .venv\Scripts\activate
# macOS/Linux:
source .venv/bin/activate
pip install -r requirements.txt
export OPENAI_API_KEY="YOUR_KEY"
export OPENAI_MODEL="gpt-6.3-astra"
uvicorn main:app --host 0.0.0.0 --port 8000
```
Set a secure `APP_API_TOKEN` and pass the same token from the Android app:
```bash
export APP_API_TOKEN="choose-a-long-random-secret"
```
For local emulator use `http://10.0.2.2:8000`. For a physical phone, use your computer's LAN IP for local testing, or deploy backend behind HTTPS.

## 2. Android setup
Open `android/` in Android Studio. Let Gradle sync.
In `android/app/build.gradle.kts`, change `BuildConfig.BACKEND_URL` to your backend URL and `BuildConfig.APP_API_TOKEN` to the same app token.
For a local emulator, backend URL can be `http://10.0.2.2:8000/`.
For production use HTTPS and do not hardcode a shared secret in a publicly distributed APK. Prefer user login/token issuance.

## 3. Build APK
Android Studio: Build > Build Bundle(s) / APK(s) > Build APK(s).
Or:
```bash
cd android
./gradlew assembleDebug
```
Output: `android/app/build/outputs/apk/debug/app-debug.apk`

For a release APK, configure signing in Android Studio and build a signed APK.

## API
- `GET /health`
- `POST /chat` JSON: `{ "message": "...", "previous_response_id": null, "use_web": true }`
- `POST /analyze` multipart: `file`, `question`
- `POST /reset` optional helper for client-side conversation reset

The server stores no conversation history. The app stores chat locally. The Responses API response ID is retained locally to continue a thread.
