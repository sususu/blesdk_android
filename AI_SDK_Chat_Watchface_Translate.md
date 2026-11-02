# AI SDK Guide: AI Chat (Q&A), AI Watchface, and AI Translate

> Applies to: `ai-1.5.1.x.aar` (entry `com.huawo.ai.AiCenter`) + `BluetoothSDK` + AFlash (`QW_release_*.aar`)  
> Reference implementations: this repo’s `AiWatchfaceFragment` / `SdkDemoApp`, and the production app (HaWoFit) `MainActivity.initAIWatchFace`  
> This document covers only the three **watch-driven** interactive features. For screenless health / insight / sleep reports, see [`SDK_android.md`](./SDK_android.md) §23.  
> Chinese version: [`AI_SDK_聊天_表盘_翻译.md`](./AI_SDK_聊天_表盘_翻译.md)

---

## Table of contents

1. [Feature overview](#1-feature-overview)
2. [Dependencies and permissions](#2-dependencies-and-permissions)
3. [Architecture and responsibilities](#3-architecture-and-responsibilities)
4. [Initialization (two stages)](#4-initialization-two-stages)
5. [Initialization notes (required reading)](#5-initialization-notes-required-reading)
6. [Recording paths (shared by all three)](#6-recording-paths-shared-by-all-three)
7. [AI Chat (Q&A)](#7-ai-chat-qa)
8. [AI Watchface](#8-ai-watchface)
9. [AI Translate](#9-ai-translate)
10. [AiEvent callback reference](#10-aievent-callback-reference)
11. [Recommended App usage](#11-recommended-app-usage)
12. [Common error codes](#12-common-error-codes)
13. [Integration checklist](#13-integration-checklist)
14. [Demo entry map](#14-demo-entry-map)

---

## 1. Feature overview

All three features share one **`AiCenter` singleton**. After the App initializes and registers listeners, the **user operates on the watch**. Firmware sends BLE requests; the SDK runs **record → ASR → cloud → write results back to the watch**.

| Feature | `AiType` | Value | What the user does on the watch | What the SDK does | What the App usually does |
|---------|----------|-------|----------------------------------|-------------------|---------------------------|
| AI Watchface | `Watchface` | `0x00` | Enter AI watchface → speak a scene → pick image / install | ASR → text-to-image → preview → package → OTA | Configure geometry / `DeviceId`; listen for images & install progress; request mic if needed |
| AI Chat (Q&A) | `QnI` | `0x01` | Enter AI Q&A → ask by voice → read text / hear TTS | ASR → text answer → (optional) TTS | Listen for enter/exit, answer text, voice path; keep `startWorking` alive |
| AI Translate | `Translate` | `0x02` | Enter AI translate → pick languages → speak → read translation | ASR → AFlash translate agent → return text | Listen for language updates & results; results also go through `deviceShowingAiAnswer` |

> **Important:** In a product integration, the App **normally does not** call business APIs such as “start chat / start translate / start generating a watchface”. Those flows are triggered by watch firmware. `AiCenter.startWorking()` registers the BLE listeners that drive them. The App’s job is: **initialize, set device info, set recording path, hold `AiEvent`, and handle permissions / foreground state**.

Related types not covered here: `Command(0x03)` voice commands, `Meeting(0x04)`, `HealthAnalysis(0x05)`, `Agent(0xbb)`.

---

## 2. Dependencies and permissions

### 2.1 AARs / libraries

Typical local `app/libs` list (this Demo; use the versions in your delivery package):

| Package | Role |
|---------|------|
| `BluetoothSDK-*.aar` | BLE protocol; AI-related listeners and result write-back |
| `ai-*.aar` | `AiCenter`, recorder service, Q&A / watchface / translate handlers |
| `QW_release_*.aar` | AFlash cloud SDK (auth, ASR, Q&A, translate, image generation, …) |
| `qjs-watchface-*.aar` / `BmpConvert_*.aar` / `jl_pack_resource_*.aar` | AI watchface packaging (Sifli QJS / JieLi, etc.) |
| Sifli AARs | Watchface push / file channel (product-dependent) |

Extra Gradle deps (the AI AAR does not ship Maven transitive metadata):

```groovy
implementation fileTree(dir: 'libs', include: ['*.aar'])
implementation 'com.adf:oa-oas:2.5.0'          // AFlash / OmniAgent related
implementation 'com.squareup.okhttp3:okhttp:5.1.0'
implementation 'com.squareup.okhttp3:okhttp-sse:5.1.0'
implementation 'com.google.code.gson:gson:2.13.1'
implementation 'androidx.lifecycle:lifecycle-process:2.9.2'
```

The repo must include the vendor Maven (see `maven.hanshuang.ltd` in `settings.gradle`). **Do not** mix local AAR and Maven copies of the same artifact.

### 2.2 Manifest permissions and service

Merged from the AI AAR:

- `RECORD_AUDIO`
- `MODIFY_AUDIO_SETTINGS`
- `FOREGROUND_SERVICE`
- `FOREGROUND_SERVICE_MICROPHONE`
- Service: `com.huawo.ai.recorder.VoiceRecorderService` (`foregroundServiceType="microphone"`)

Also declare in the App:

- `INTERNET` (required for cloud)
- `POST_NOTIFICATIONS` (Android 13+, FGS notification)
- BLE permissions (Android 12+: `BLUETOOTH_SCAN` / `BLUETOOTH_CONNECT`, etc.)

### 2.3 Runtime permission policy

| Recording path | Need `RECORD_AUDIO`? | Need `startRecordService()`? |
|----------------|----------------------|------------------------------|
| Watch mic (`setRecordFromDevice(true)`) | Usually **no** phone mic permission | **Do not** rely on the phone mic FGS |
| Phone mic / watch SCO (`setRecordFromDevice(false)`) | **Yes** | Call `AiCenter.startRecordService()` after grant |
| Android 14+ App path | Also need `FOREGROUND_SERVICE_MICROPHONE` usable | Checked inside `startRecordService()` |

HaWoFit / this Demo: on the App path, request permissions first, then `startRecordService()`. Without permission, firmware may receive `80301` (mic not granted).

---

## 3. Architecture and responsibilities

```text
┌────────────┐   BLE events  ┌─────────────┐   cloud API  ┌──────────┐
│ Watch FW   │ ───────────► │ BluetoothSDK │              │  AFlash  │
│ AI pages   │ ◄─────────── │ + AiCenter   │ ───────────► │  cloud   │
└────────────┘  result write └──────┬──────┘              └──────────┘
                                   │
                                   │ AiEvent (optional UI)
                                   ▼
                            ┌─────────────┐
                            │  Your App   │
                            │ init / perms│
                            │ device info │
                            └─────────────┘
```

- **BluetoothSDK:** enter/exit AI pages, start/stop recording, request answer / translate / preview / watchface; `setXxxResult` write-back.
- **AiCenter:** turns those events into state machines (`AiAnswerState` / `AiWatchfaceState` / `AiTranslateState`).
- **AFlash:** auth, speech-to-text, Q&A, translate agent, text-to-image, etc.
- **App:** process bind, `AiDeviceInfo`, recording path, permissions, foreground, `AiEvent` UI.

Recording type (`deviceStartRecording`):

| type | Meaning |
|------|---------|
| `0` | AI watchface |
| `1` | AI Q&A |
| `2` | AI translate |
| `3` | Voice command |

---

## 4. Initialization (two stages)

Split init into **process-level prep** and **feature-level start**. Both are required; roles differ.

### 4.1 Process level (`Application`)

In `Application.onCreate` (this Demo: `SdkDemoApp`):

```kotlin
SpUtils.init(this)
AiCenter.getInstance().setApplication(this)

ProcessLifecycleOwner.get().lifecycle.addObserver(
    object : DefaultLifecycleObserver {
        override fun onStart(owner: LifecycleOwner) {
            AiCenter.getInstance().isAppInForeground = true
        }
        override fun onStop(owner: LifecycleOwner) {
            AiCenter.getInstance().isAppInForeground = false
        }
    },
)
```

Effects:

- Bind `Application` and init AI `SpUtils`
- Call `stopRecordService()` when mic permission is missing (avoid dirty state)
- Use `isAppInForeground` to decide whether to start the mic FGS on the App path (same idea as HaWoFit)

> This alone **does not** make AI ready. A BLE connection alone also does **not** mean AI is ready.

### 4.2 Feature level (after the device is connected)

Recommended order (aligned with Demo / HaWoFit):

```text
1. Confirm BLE is connected (and bound, if the product requires it)
2. BluetoothSDK.setAppStatus(AppStatus.Foreground)   // optional but recommended
3. AiCenter.init(applicationContext, false)         // false: do not auto-start recorder yet
4. setAiEvent / setErrorMessageProvider / setLog / setCallback
5. setKeyAndSecret(key, secret)                     // vendor channel credentials
6. setRecordFromDevice(...) from firmware capability
7. If App recording path: request permissions → startRecordService()
8. setDeviceInfo(AiDeviceInfo)                      // required; missing → 80051
9. startWorking()                                   // register BLE AI listeners; start working
```

Minimal Kotlin sample:

```kotlin
val center = AiCenter.getInstance()
center.init(appContext, /* startRecordService = */ false)
center.setAiEvent(aiEventImpl)
center.setErrorMessageProvider(errorProvider)
center.setLog(myLog)
center.setCallback(object : AiCenter.Callback {
    override fun authorizeCompleted() { /* AFlash auth OK */ }
    override fun authorizeError(code: Int, msg: String?) { /* auth failed */ }
})
center.setKeyAndSecret(KEY, SECRET)

// Recording path — see §6
center.setRecordFromDevice(recordFromDevice)
if (!recordFromDevice) {
    // Call only after RECORD_AUDIO (and API 34+ FGS mic) is granted
    center.startRecordService()
}

center.setDeviceInfo(buildAiDeviceInfo())
center.startWorking()
```

### 4.3 Required `AiDeviceInfo` fields

| Field | Notes |
|-------|-------|
| `id` | **AFlash DeviceId** (channel identity), not an arbitrary display name; missing/wrong → auth failures |
| `mac` | Device MAC |
| `type` | Product / model string (must match firmware / channel) |
| `width` / `height` / `cornerRadius` | **Real panel geometry**; AI watchface packaging depends on them |
| `thumbnailWidth` / `thumbnailHeight` / `thumbnailCornerRadius` | Preview thumbnail geometry |
| `currentLocale` | App/device language; affects cloud + error strings |
| `platformType` | Explicitly set `HwPlatformType.SIFLI` / `JIELI` / `REALTEK` (recommended); legacy `protocolVersion >= 100 → JIELI` is deprecated |

`setDeviceInfo()` triggers AFlash init (`AFlashInitSDK`). **Do not treat the method return as “authorized”.** Watch `Callback.authorizeCompleted` / `authorizeError` and later business error codes.

Demo DeviceId convention: connected MAC without separators, lowercased (e.g. `DC:D9:61:4C:89:94` → `dcd9614c8994`). That is a Demo default only — **production must use the vendor-issued DeviceId / channel config**.

### 4.4 Stop and destroy

| API | When to use |
|-----|-------------|
| `stopWorking()` | Temporarily stop BLE AI listeners (`mWorking=false`, remove listeners) |
| `destroy()` | Process exit or fully tear down AI (HaWoFit `MainActivity.onDestroy`) |
| `setAiEvent(null)`, etc. | Avoid leaks when a page dies; other modules may still need global `AiCenter` |

When leaving one feature page, **do not casually `destroy()` the global singleton**, or you will break Q&A / watchface / translate / meeting still in use. This Demo’s AI analysis pages cancel only page-local work and do not destroy global `AiCenter`.

---

## 5. Initialization notes (required reading)

1. **`setApplication` must run before `init` / `startWorking`**, once per process.
2. **`init(ctx, false)` is safer:** wait until `recordFromDevice` and mic permission are known before `startRecordService()`, so FGS does not fail without permission.
3. **`startWorking()` is idempotent:** a second call while already working returns immediately (`Already working`). After switching devices, decide whether to `stopWorking()` then restart, and always refresh `setDeviceInfo`.
4. **`setDeviceInfo` is mandatory:** missing → `80051 AiDeviceInfoIsNull`. Call again after reconnect, locale change, or geometry change.
5. **Set `platformType` explicitly:** it selects watchface install handlers (QJS vs JieLi WL, etc.); do not rely only on deprecated `setProtocolVersion`.
6. **Key/Secret and DeviceId must be the same channel:** mixing them often yields `40002` / `80401`.
7. **Foreground:** when `isAppInForeground=false`, products usually do not force-start the App-path recorder; watchface install dialogs should also check foreground.
8. **Classic Bluetooth / HFP:** the “watch via SCO” path needs more than BLE GATT — the watch must have an HFP audio link to the phone.
9. **Concurrency:** AI watchface OTA vs music / album / other large transfers should be mutually exclusive at the product layer (HaWoFit uses `isAiWatchfaceWorking()`, etc.).
10. **UI thread:** post UI updates from `AiEvent` to the main thread.
11. **Network:** all three features need reachable AFlash; weak networks → `1101` / `1102`, etc.
12. **Daily limits:** Q&A `10416`, watchface `10516`, etc. — show user-friendly messages.

---

## 6. Recording paths (shared by all three)

Firmware `DeviceInfo.isRecordFromDevice` (readable after bind/connect) drives the product default. The App writes it with:

```kotlin
AiCenter.getInstance().setRecordFromDevice(fromDevice)
```

### 6.1 Watch mic (`recordFromDevice = true`)

```text
Watch records locally → BLE pulls PCM (getAiRecordData / JieLi V2, …) → ASR → business flow
```

- The App **must not** depend on `startRecordService()` for watch-triggered capture.
- Phone `RECORD_AUDIO` is usually unnecessary for watch-triggered flows.

### 6.2 Phone mic / SCO (`recordFromDevice = false`)

```text
VoiceRecorderService (FGS) + AudioRecord
  ├─ speakOnWatch=false → phone built-in mic
  └─ speakOnWatch=true  → Bluetooth SCO; watch HFP mic as Android input
```

For watch-triggered App-path flows in production, AiCenter handlers may open SCO by platform/flags. The Demo debug Record button can force the App path and choose SCO.

### 6.3 Auto policy (HaWoFit / Demo)

```text
If platform is JIELI OR firmware.recordFromDevice == true → watch mic
Else → App path + startRecordService() when foreground and permitted
```

### 6.4 When to request permissions (App path)

On Apply / start AI / switch to phone mic or SCO:

1. Request `RECORD_AUDIO`
2. API 33+: `POST_NOTIFICATIONS`
3. API 34+: ensure `FOREGROUND_SERVICE_MICROPHONE` is usable
4. Then call `AiCenter.startRecordService()`

See `AiWatchfaceFragment.ensureMicThen(...)` in this Demo.

---

## 7. AI Chat (Q&A)

### 7.1 End-to-end flow

```text
Watch enters AI Q&A
  → BluetoothSDK AiAnswerEnterOrExit.onEnter
  → AiCenter.deviceEnteredAiQA() → AiEvent.deviceEnteredAiQA()

User starts recording
  → StartRecordingRequest(type=1, language, …)
  → AiCenter.deviceStartRecording(1, …)
  → prepare / check permission / start ASR recording
  → on success setStartRecordingResult(0)

User stops recording (or timeout)
  → EndRecordingRequest
  → stopRecording → ASR text
  → setRecordToTextResult(text)
  → AFlashTextToAnswerTextHandler.convert(text)
  → setAiAnswerResult(answer)
  → AiEvent.deviceShowingAiAnswer(text, code, msg)

(Optional) watch requests playback
  → TTS → setAiAnswerToVoiceResult
  → AiEvent.playingAnswerVoice(path, code, msg)

Exit Q&A
  → onExit → deviceExitedAiQA() → cancelAll()
```

### 7.2 Does the App need to call APIs actively?

**On the normal product path: no.**  
Once `startWorking()` has registered listeners, the whole Q&A flow is firmware-driven.

App focus:

- Keep connection + valid `AiDeviceInfo` / key
- On App path: permissions + FGS ready
- Implement `AiEvent` for UI (bubbles, loading, errors)
- Do not destroy global AI when leaving a page

### 7.3 Key callbacks

```kotlin
override fun deviceEnteredAiQA() { /* show “in Q&A” */ }
override fun deviceExitedAiQA() { /* dismiss UI */ }
override fun deviceStartRecording(type: Int) { /* type==1 */ }
override fun deviceStopRecording(type: Int) { }
override fun deviceRequestAiAnswer() { /* firmware asks for answer */ }
override fun deviceRequestAiAnswer(state: AiAnswerState?) { /* intermediate state */ }
override fun deviceShowingAiAnswer(text: String?, code: Int, msg: String?) {
    // code==0 show answer; else show getErrorMessageForCode(code) / msg
}
override fun playingAnswerVoice(voiceFilePath: String?, code: Int, msg: String?) { }
```

### 7.4 Q&A notes

- Default record timeout is about **12s** (`AiCenter.setRecordTimeout`); too short → empty ASR.
- App path without mic → firmware gets `80301` at start.
- On disconnect the SDK stops progressing; firmware usually shows its own error.
- Daily limit: `10416`.
- Content / unsupported language codes — see §12.
- `deviceShowingAiAnswer` is **also reused for translate results** (see §9); if one UI handles both, track the current business type.

---

## 8. AI Watchface

### 8.1 End-to-end flow

```text
Watch enters AI watchface
  → AiWatchfaceEnterOrExit.onEnter
  → deviceEnteredAiWatchface(); aiWatchfaceWorking=true

Start recording type=0
  → ASR text → setRecordToTextResult
  → text-to-image (AFlashTextToImageHandler)
  → deviceAiImageCallback(bitmap, code, msg)          // full image
  → preview → devicePerviewImageCallback(...)         // thumbnail / preview
  → watch requests preview / final watchface
  → Image → QJS/WL package → OTA install
  → deviceStartedOtaWatchface()
  → deviceOtaWatchfaceProgressUpdated(progress)
  → deviceOtaWatchfaceDone(watchface, code, errorMsg)

Exit AI watchface
  → deviceExitedAiWatchface(); aiWatchfaceWorking=false
```

Preview / final requests are firmware-driven:

- `GenerateAiWatchfacePreviewRequest` → `deviceRequestWathfacePreview(type)`
- `GenerateAiWatchfaceRequest` → `deviceRequestWatchface(type)`

### 8.2 Does the App need to call APIs actively?

For watch-driven install: **usually no** extra “generate watchface” App API.  
The App **must** ensure:

1. `AiDeviceInfo` geometry matches the real panel  
2. Correct `platformType` (Sifli vs JieLi install handlers differ)  
3. Required watchface AARs are integrated  
4. Install progress is observed; show a foreground progress UI if needed (HaWoFit OTA dialog)  
5. Use `isAiWatchfaceWorking()` to mutex other file transfers  

### 8.3 Key callbacks

```kotlin
override fun deviceEnteredAiWatchface() { }
override fun deviceExitedAiWatchface() { }
override fun deviceAiImageCallback(image: Bitmap?, code: Int, message: String?) { }
override fun devicePerviewImageCallback(bitmap: Bitmap?, code: Int, msg: String?) { }
override fun deviceRequestWathfacePreview(type: Int) { }
override fun deviceRequestWatchface(type: Int) { }
override fun deviceStartedOtaWatchface() { }
override fun deviceOtaWatchfaceProgressUpdated(progress: Float) { }
override fun deviceOtaWatchfaceDone(
    watchface: SifliCustomWatchface?,
    code: Int,
    errorMsg: String?,
) { }
```

### 8.4 Watchface notes

- **Wrong resolution is the #1 pitfall:** width/height/corner must match the panel, or preview/package/OTA fails (`80023` / `80024` / `80027`, …).
- Image failures: e.g. `80021` download failed.
- Daily limit: `10516`.
- JieLi vs Sifli package names / push channels differ — wrong `platformType` installs on the wrong path.
- Avoid music / album / AGPS large transfers during install.
- Demo “phone record” helps App-path debugging, but **acceptance must use the watch AI watchface entry**.

---

## 9. AI Translate

### 9.1 End-to-end flow

```text
Watch enters translate (AiEvent.onEnter AiType.Translate)
  → create/reuse AFlashTranslateHandler
  → setInputLanguage(param1) / setOutputLanguage(param2)

(User may change languages on the page)
  → AiSettingUpdate(Translate, in, out, …) updates handler languages

Start recording type=2
  → ASR source text
  → setRecordToTextResult(text)
  → translateHandler.convert(text)
       └─ AFlash.chat(..., translate agent code, inputLang, outputLang)
  → on success: cache translation txt (CRC-named)
  → AiCenter.translateCompleted(text, 0, null)
       ├─ BluetoothSDK.setAiTranslateResult(text, code, msg)  // to firmware
       └─ AiEvent.deviceShowingAiAnswer(text, code, msg)       // to App

Firmware may also send GenerateAiTranslateRequest
  → deviceRequestAiTranslate()
  → AiEvent.deviceRequestAiTranslateResult()
  → state machine next()
```

The translate handler uses a fixed AFlash `aiCode` (channel “translate” role). Languages come from firmware `param1/param2`, mapped via `LanguageUtils` / `LocaleUtils` to cloud locales.

### 9.2 Does the App need to call APIs actively?

**On the normal product path: no.**  
Do not call `AFlash.chat` again for the same watch-driven translation unless you are building a pure App-side feature outside the watch protocol.

### 9.3 Key callbacks

```kotlin
override fun deviceStartRecording(type: Int) {
    // type == 2 → translate recording started
}
override fun deviceRequestAiTranslateResult() {
    // firmware explicitly requests translate result
}
override fun deviceShowingAiAnswer(text: String?, code: Int, msg: String?) {
    // translate success/failure also lands here (shared with Q&A)
}
```

> Current `AiEvent` has **no** separate `deviceShowingAiTranslate`. Translate reuses `deviceShowingAiAnswer`. To distinguish Q&A vs translate in one UI, track the latest `deviceStartRecording(type)` / enter events yourself.

### 9.4 Translate notes

- **Languages follow the watch:** `onEnter` / `onSettingUpdate` refresh input/output; the App usually displays only.
- A second `convert` while the handler is `busy` fails (`80031` / busy).
- Successful text is cached under the voice dir as `{crc32}.txt` for later playback/verify.
- Same recording-path and network rules as Q&A.
- `setAiTranslateResult` is written by the SDK — the App must not write the same result again.

---

## 10. AiEvent callback reference

Interface: `com.huawo.ai.event.AiEvent` (all `default`; implement what you need).

| Method | Typical use |
|--------|-------------|
| `initFailed(code)` | Init failure |
| `deviceEnteredAiQA` / `deviceExitedAiQA` | Enter / exit Q&A |
| `deviceEnteredAiWatchface` / `deviceExitedAiWatchface` | Enter / exit watchface |
| `deviceStartRecording(type)` / `deviceStopRecording(type)` | Start/stop recording (0 watchface / 1 Q&A / 2 translate / 3 command) |
| `deviceRequestAiAnswer()` / `(AiAnswerState)` | Request / advance Q&A |
| `deviceRequestAiTranslateResult()` | Request translate result |
| `deviceRequestAiAgentResult()` | Agent |
| `deviceShowingAiAnswer(text, code, msg)` | Show Q&A **or translate** text result |
| `deviceShowingAiAgentResult(...)` | Agent result |
| `playingAnswerVoice(path, code, msg)` | TTS file ready |
| `deviceAiImageCallback` / `devicePerviewImageCallback` | Watchface full / preview image |
| `deviceRequestWathfacePreview` / `deviceRequestWatchface` | Firmware requests preview / final face |
| `deviceStartedOtaWatchface` / `ProgressUpdated` / `Done` | Watchface install lifecycle |
| `meetingResultCompleted(...)` | Meeting |
| `healthDataAnalysisCompleted(...)` | Health analysis |
| `cancelAll()` | Cancel in-flight work |

HaWoFit implements this on `MainActivity` for logging, meeting persistence, watchface OTA UI, etc.

---

## 11. Recommended App usage

### 11.1 Production App (HaWoFit style)

1. **Application:** `setApplication` + foreground sync.  
2. **Main / after bind:** if the product has AI → `init(false)` → event/log/key → set path from firmware `recordFromDevice` → if foreground and App path, `startRecordService()` → `setDeviceInfo` → `startWorking()`.  
3. **Users mostly operate on the watch;** the phone keeps listeners alive, permissions, progress UI, and storage.  
4. **Process death:** `destroy()` and clear listeners to avoid leaks.  
5. **Locale change:** update `AiDeviceInfo.currentLocale` then `setDeviceInfo`.  
6. **AI watchface editor pages:** ensure AiCenter is already `init`’d so `VoiceRecorderService` is not missing a context.

### 11.2 SDK Demo mode

- Home → **AI** → **AI DEMO** (or Watchface tab → AI): `AiWatchfaceFragment`  
- Manually pick record mode / platform / size for dual-path debugging  
- Guide copy lives on the AI Center “Usage guide” cards  

### 11.3 Do not

- Let users open watch AI before `setDeviceInfo`  
- Expect App-path recording without mic permission  
- Call `destroy()` on global AiCenter from a random feature page  
- Test AI watchface with wrong geometry and blame the SDK  
- Merge Q&A and translate into one bubble without type tracking (if the product needs a distinction)  
- Log Key/Secret in public docs or logcat  

### 11.4 Coexistence with other modules

| Scenario | Guidance |
|----------|----------|
| AI watchface installing | Reject mutually exclusive OTA / music / album transfers |
| Screenless health reports only | May skip `startRecordService`, but do not conflict with watch AI listeners; see §23 |
| Multiple pages need `AiEvent` | Bridge / chain (Demo health analysis wraps previous in `HealthAiEvent`); avoid stomping `setAiEvent` |

---

## 12. Common error codes

From `com.huawo.ai.Error` (selected):

| Code | Meaning | Typical cause |
|------|---------|---------------|
| `0` | Success | — |
| `80051` | DeviceInfo null | Missing `setDeviceInfo` |
| `80301` | Record permission not granted | App path without `RECORD_AUDIO` |
| `80041` | No microphone permission | Same |
| `80002` | Empty recording file | Record failed / too short |
| `80321` / `4` | Empty ASR | Noise, silence, empty model result |
| `80421` | Q&A failed | Cloud / model |
| `80021` | Image download failed | Network / URL |
| `80023` | Scale/crop failed | Geometry / image |
| `80024` | Bin convert failed | Packager / params |
| `80027` | QJS build failed | Watchface assets / platform |
| `80031` | Model error | AFlash business error; translate busy, etc. |
| `80401` | Auth failed | key/secret/DeviceId/network |
| `40002` | Invalid Key/Secret | Bad credentials |
| `10416` | Q&A daily limit | Quota |
| `10516` | Watchface daily limit | Quota |
| `1101`/`1102` | AFlash timeout / unreachable | Network |
| `8`/`9`/`10` | Insufficient times | Subscription / free quota |
| `12` | Content restriction | Safety policy |
| `13` | Unsupported language | Not in supported list |

Prefer display strings from `AiCenter.getErrorMessageForCode(code)` (customizable via `IErrorMessageProvider`).

---

## 13. Integration checklist

**Before start**

- [ ] BLE connected (and bound if required)  
- [ ] `setApplication` called  
- [ ] `setKeyAndSecret` and DeviceId are the same channel  
- [ ] `setDeviceInfo` set with correct geometry and `platformType`  
- [ ] `startWorking()` called; logs look healthy  
- [ ] App path: mic + (API 34) FGS mic + `startRecordService`  
- [ ] Watch-mic path: firmware `recordFromDevice` matches `setRecordFromDevice(true)`  
- [ ] Network can reach AFlash  

**Q&A**

- [ ] Enter watch Q&A → `deviceEnteredAiQA`  
- [ ] Start/stop logs with type=1  
- [ ] Answer visible on phone/watch; failures have a clear code  

**Watchface**

- [ ] Enter → enter callback  
- [ ] Image callback has Bitmap; preview size looks right  
- [ ] Install progress + Done; new face appears on watch  

**Translate**

- [ ] Language params logged after enter  
- [ ] Recording type=2; translation returns to watch  
- [ ] App UI can handle `deviceShowingAiAnswer` if needed  

**Regression**

- [ ] Background → foreground App-path service policy OK  
- [ ] After reconnect: refresh `setDeviceInfo` + confirm working  
- [ ] Mutex with OTA / push OK  

---

## 14. Demo entry map

| Doc / code | Content |
|------------|---------|
| `SdkDemoApp.kt` | Process-level `setApplication` + foreground |
| `ui/watchface/AiWatchfaceFragment.kt` | AI watchface + dual recording paths + full `AiEvent` demo |
| `ui/features/AiGuideFragment.kt` / AI Center guide cards | Integration summary |
| `ui/features/AiAnalysisFragment.kt` | Screenless reports (not the three features above) |
| [`SDK_android.md`](./SDK_android.md) §23 | Health / insight / sleep report fields |
| HaWoFit `MainActivity.initAIWatchFace` | Production init + `AiEvent` hub |
| [`AI_SDK_聊天_表盘_翻译.md`](./AI_SDK_聊天_表盘_翻译.md) | Chinese version of this guide |

---

## Appendix A: Minimal shared bootstrap (all three features)

```kotlin
class MyApp : Application() {
    override fun onCreate() {
        super.onCreate()
        SpUtils.init(this)
        AiCenter.getInstance().setApplication(this)
        // sync isAppInForeground …
    }
}

fun startDeviceAiAfterBleConnected(activity: Activity, info: AiDeviceInfo, recordFromDevice: Boolean) {
    val ai = AiCenter.getInstance()
    ai.init(activity.applicationContext, false)
    ai.setAiEvent(activity as AiEvent) // or a dedicated impl
    ai.setErrorMessageProvider(activity as IErrorMessageProvider)
    ai.setKeyAndSecret(BuildConfig.AI_KEY, BuildConfig.AI_SECRET)
    ai.setRecordFromDevice(recordFromDevice)
    if (!recordFromDevice) {
        // Ensure RECORD_AUDIO (and API 34 FGS) first
        ai.startRecordService()
    }
    ai.setDeviceInfo(info)
    ai.startWorking()
}
```

After that: **users use AI Chat / AI Watchface / AI Translate on the watch**; the App observes via `AiEvent`.

---

## Appendix B: Document map

| Document | Scope |
|----------|-------|
| **This guide (EN)** | Watch-driven AI Chat, AI Watchface, AI Translate: init, recording paths, event flows, notes |
| [`AI_SDK_聊天_表盘_翻译.md`](./AI_SDK_聊天_表盘_翻译.md) | Same content in Chinese |
| `SDK_android.md` §23 | Screenless AI analysis request / response |
| `README.md` | Demo project map and entry points |

AI AAR / BluetoothSDK versions follow this repo’s `README.md` and delivery notes. After upgrading AARs, re-check `AiEvent` and `AiType` for new fields.
