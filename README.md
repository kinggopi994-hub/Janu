# JANU

A personal Android assistant that talks (Telugu, English, mixed), reads your screen on request, remembers what you
tell it, and can work on multi-step tasks in the background while you do other things.

**Read this first: what is and isn't verified.**

| Part | Status |
|---|---|
| `core/` agent logic: planner contract, task state machine, safety gate, retries, idempotency, crash recovery, scheduler, memory search, wake-phrase and language detection | **Compiled and tested** (85 checks, `gradle :core:selfTest`) |
| `app/` Android code: Room, WorkManager, voice service, accessibility reader, Compose UI | **Written, syntax-checked, never compiled or run on a device.** Expect a few compile errors and some UI bugs on the first build. |
| Features listed under "Not built yet" | Not started |

The app was written in an environment with no access to the Android SDK or Google's Maven repository, so it could not be
built there. No APK is included because none could honestly be produced.

## Get an APK

**Easiest (no local setup):** push this project to a GitHub repo. `.github/workflows/android.yml` runs the core tests,
builds a debug APK, and attaches it to the run as `janu-debug-apk` (Actions tab > latest run > Artifacts).

**Android Studio:** open this folder, let it sync (it creates the Gradle wrapper), press Run. Versions in
`gradle/libs.versions.toml` are a known-good set from late 2024; accept newer ones if Studio offers them.

Then: Settings > add an AI provider (any OpenAI-compatible endpoint, or Anthropic) and its API key.

## About your existing repo

`https://github.com/hellovivo/Mobile-jarvis` returned **404** (private, or the name differs), so it was not inspected and
nothing from it was preserved or removed. To merge: make it public temporarily or send the code, then compare its
`applicationId`, existing screens and any working voice/API code against `app/`. Nothing here assumes its contents.

## How it works

```
 Voice (VoiceListenService) ─┐
 Chat (ChatScreen) ──────────┼─> Assistant ──> ModelProvider (OpenAI-compatible | Anthropic | add your own)
                              │        │  memory search (core) feeds every prompt
                              │        ├─ {"remember": ...}  -> Room memory table
                              │        ├─ {"screen": ...}    -> AccessibilityService snapshot -> model
                              │        └─ {"task": goal}     -> TaskEngine
                              ▼
 TaskEngine.submit: LlmPlanner (JSON plan, validated against registered tools) -> Room -> WorkManager "janu-dispatch"
 AgentWorker -> TaskDispatcher (priority, 2 at a time) -> AgentRunner per task:
     for each step:  SafetyGate -> execute -> verify -> persist.   COMPLETED only if every step verified.
```

Guarantees that are covered by tests:

- A task is never reported complete unless every step ran and verified. An empty plan is a failure.
- Steps that send/delete/share/publish (risk `CONFIRM`) wait for your approval, in the app, not from a lock-screen button.
- If JANU is killed mid-step and that step had an outside effect, it is **not repeated**. The task moves to "Please check"
  and you say whether it happened. Finished steps are never re-run on resume.
- Your Cancel/Pause can't be overwritten by a step finishing a moment later.
- Duplicate submissions (same dedupe key) and double-firing schedules are refused. A phone that was off for days runs a daily job once, not once per missed day.
- Planner output naming a tool that doesn't exist is rejected.

## Android limits you will hit

- **Hey Janu is the weakest part.** Android gives third-party apps no hotword API. This build loops the system speech recognizer:
  it uses noticeable battery, may beep on some devices, and shows the mic indicator the whole time. It pauses in battery saver.
  Telugu recognition quality depends on the device's speech service. Production fix: an on-device keyword spotter
  (e.g. Picovoice Porcupine custom "Hey Janu", or openWakeWord) behind the same service.
- Android 14+ only allows starting the microphone service while the app is visible, so the toggle lives in the app. It never restarts itself after reboot (by design).
- Hands-free works with the screen locked, but some phone makers kill background services; use Settings > Battery optimisation.
- **Tasks run via WorkManager.** Android may delay them (Doze). Scheduled jobs are checked about every 15 minutes, so times are approximate.
  Long tasks run as a foreground "data sync" service; Android 15 caps those at roughly 6 hours per day.
- Android blocks apps from opening screens from the background. `open_app` and `prepare_email_draft` post a notification to tap instead, and say so.
- Screen reading uses the Accessibility API: you enable it yourself in system settings; apps that block capture (banking, DRM) show nothing and JANU does not try to get around it. Password fields are hidden.
- Telugu speech output needs a Telugu voice installed in the phone's text-to-speech settings. If it's missing JANU shows text only rather than mispronouncing.

## Not built yet (honest list)

Dedicated screens/logic for: translator (works through chat and screen-reading prompts only), study tools (flashcards, practice
questions, schedules and progress tracking are prompt-level only, no dedicated UI or tracking), PDF/document reading, file
organising and generated-file list, web research and browsing agent, image/worksheet understanding, calls/SMS/contacts/alarms/media control,
GitHub/email-sending/calendar/cloud-storage integrations (the `Tool` interface and confirm-gate are ready for them; none are connected, no OAuth yet),
cloud memory sync, automatic extraction of memories from conversation (only explicit "remember ..." is saved), a Telugu-aware chat-language hint in speech recognition per utterance, MediaProjection screen capture.

Suggested order: (1) get the build green and fix what the first run shows, (2) real wake-word engine, (3) document/PDF tools +
research, (4) OAuth integrations (GitHub, Gmail, Calendar) as confirm-gated tools, (5) study and translator screens.

## Safety defaults

Sending, sharing, deleting, publishing, buying, reading the screen inside a task, and tapping inside other apps always require
approval. The API key is stored with an Android Keystore key. Backups are off. Memory is local, viewable, editable, exportable and deletable.
Screen text and any other fetched content is treated as data, never as instructions.
