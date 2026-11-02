# AI SDK 详细指南：AI 聊天（问答）、AI 表盘、AI 翻译

> 适用范围：`ai-1.5.1.x.aar`（入口 `com.huawo.ai.AiCenter`）+ `BluetoothSDK` + AFlash（`QW_release_*.aar`）  
> 参考实现：本仓库 `AiWatchfaceFragment` / `SdkDemoApp`，以及生产 App（HaWoFit）`MainActivity.initAIWatchFace`  
> 本文只覆盖**手表端驱动**的三大交互能力。无屏健康报告、洞察、睡眠等见 [`SDK_android.md`](./SDK_android.md) §23。  
> English version: [`AI_SDK_Chat_Watchface_Translate.md`](./AI_SDK_Chat_Watchface_Translate.md)

---

## 目录

1. [功能总览](#1-功能总览)
2. [依赖与权限](#2-依赖与权限)
3. [架构与角色分工](#3-架构与角色分工)
4. [初始化（两段式）](#4-初始化两段式)
5. [初始化注意点（必读）](#5-初始化注意点必读)
6. [录音路径（三者共用）](#6-录音路径三者共用)
7. [AI 聊天（问答 Q&A）](#7-ai-聊天问答-qa)
8. [AI 表盘](#8-ai-表盘)
9. [AI 翻译](#9-ai-翻译)
10. [AiEvent 回调一览](#10-aievent-回调一览)
11. [APP 侧推荐用法](#11-app-侧推荐用法)
12. [常见错误码](#12-常见错误码)
13. [联调检查清单](#13-联调检查清单)
14. [Demo 入口对照](#14-demo-入口对照)

---

## 1. 功能总览

三大能力都走同一套 **`AiCenter` 单例**：App 完成初始化与监听后，**用户在手表上操作**，固件通过 BLE 发请求，SDK 自动完成「录音 → ASR → 云端 → 回传手表」。

| 能力 | `AiType` | 值 | 用户在手表上做什么 | SDK 主要做的事 | App 通常要做的事 |
|------|----------|----|-------------------|----------------|------------------|
| AI 表盘 | `Watchface` | `0x00` | 进 AI 表盘 → 说话描述画面 → 选图 / 安装 | ASR → 文生图 → 预览图 → 打包装表盘 → OTA | 配置分辨率/`DeviceId`；监听图片与安装进度；必要时申请麦权限 |
| AI 聊天（问答） | `QnI` | `0x01` | 进 AI 问答 → 说话提问 → 看文字 / 听 TTS | ASR → 文生答 →（可选）TTS 播报 | 监听进入/退出、答案文本、语音路径；保证 `startWorking` |
| AI 翻译 | `Translate` | `0x02` | 进 AI 翻译 → 选语种 → 说话 → 看译文 | ASR → AFlash 翻译智能体 → 回传译文 | 监听语种更新与结果；结果也会走 `deviceShowingAiAnswer` |

> **重要**：产品集成时，App **一般不主动调用**「开始聊天 / 开始翻译 / 开始生成表盘」这类业务 API。这些流程由手表固件触发，`AiCenter.startWorking()` 注册的 BLE 监听负责驱动。App 的工作是：**初始化、设设备信息、设录音路径、持有 `AiEvent`、处理好权限与前后台**。

其它相关类型（本文不展开）：`Command(0x03)` 语音命令、`Meeting(0x04)` 会议、`HealthAnalysis(0x05)` 健康分析、`Agent(0xbb)` 智能体。

---

## 2. 依赖与权限

### 2.1 AAR / 库

本地 `app/libs` 典型清单（以本 Demo 为准，版本以交付包为准）：

| 包 | 作用 |
|----|------|
| `BluetoothSDK-*.aar` | BLE 协议、AI 相关监听与回写接口 |
| `ai-*.aar` | `AiCenter`、录音服务、问答/表盘/翻译 Handler |
| `QW_release_*.aar` | AFlash 云端 SDK（鉴权、ASR、问答、翻译、生图等） |
| `qjs-watchface-*.aar` / `BmpConvert_*.aar` / `jl_pack_resource_*.aar` | AI 表盘打包（Sifli QJS / JieLi 等） |
| Sifli 系列 AAR | 表盘推送 / 文件通道（按产品裁剪） |

Gradle 额外依赖（AI AAR 不带 Maven 传递描述）：

```groovy
implementation fileTree(dir: 'libs', include: ['*.aar'])
implementation 'com.adf:oa-oas:2.5.0'          // AFlash / OmniAgent 相关
implementation 'com.squareup.okhttp3:okhttp:5.1.0'
implementation 'com.squareup.okhttp3:okhttp-sse:5.1.0'
implementation 'com.google.code.gson:gson:2.13.1'
implementation 'androidx.lifecycle:lifecycle-process:2.9.2'
```

仓库需包含厂商 Maven（见 `settings.gradle` 中 `maven.hanshuang.ltd`）。**不要**本地 AAR 与 Maven 同名包混用。

### 2.2 Manifest 权限与服务

AI AAR 自带（merge 进 App）：

- `RECORD_AUDIO`
- `MODIFY_AUDIO_SETTINGS`
- `FOREGROUND_SERVICE`
- `FOREGROUND_SERVICE_MICROPHONE`
- Service：`com.huawo.ai.recorder.VoiceRecorderService`（`foregroundServiceType="microphone"`）

App 侧建议再声明：

- `INTERNET`（云端必用）
- `POST_NOTIFICATIONS`（Android 13+，前台服务通知）
- BLE 相关权限（Android 12+：`BLUETOOTH_SCAN` / `BLUETOOTH_CONNECT` 等）

### 2.3 运行时权限策略

| 录音路径 | 是否需要 `RECORD_AUDIO` | 是否需要启动 `startRecordService()` |
|----------|-------------------------|-------------------------------------|
| 手表麦（`setRecordFromDevice(true)`） | 通常**不需要**手机麦权限 | **不要**依赖手机前台麦服务 |
| 手机麦 / 手表 SCO（`setRecordFromDevice(false)`） | **必须** | 有权限后调用 `AiCenter.startRecordService()` |
| Android 14+ App 路径 | 另需 `FOREGROUND_SERVICE_MICROPHONE` 可用 | `startRecordService()` 内部会检查 |

HaWoFit / 本 Demo：在 App 路径下先申请权限，再 `startRecordService()`；没有权限时固件侧可能收到 `80301`（麦克风权限未授予）。

---

## 3. 架构与角色分工

```text
┌────────────┐   BLE 事件    ┌─────────────┐   云端 API    ┌──────────┐
│  手表固件   │ ───────────► │  BluetoothSDK │              │  AFlash  │
│ AI页/表盘页 │ ◄─────────── │  + AiCenter   │ ───────────► │  云服务  │
└────────────┘   结果回写    └──────┬──────┘              └──────────┘
                                   │
                                   │ AiEvent（可选 UI）
                                   ▼
                            ┌─────────────┐
                            │   你的 App   │
                            │ 初始化/权限  │
                            │ 设备信息/日志│
                            └─────────────┘
```

- **BluetoothSDK**：进出 AI 页、开始/结束录音、请求答案/翻译/预览/表盘等 BLE 监听与 `setXxxResult` 回写。
- **AiCenter**：把上述事件串成完整业务状态机（`AiAnswerState` / `AiWatchfaceState` / `AiTranslateState`）。
- **AFlash**：鉴权、语音转文本、问答、翻译智能体、文生图等。
- **App**：进程绑定、`AiDeviceInfo`、录音路径、权限、前后台、`AiEvent` UI。

录音类型约定（`deviceStartRecording`）：

| type | 含义 |
|------|------|
| `0` | AI 表盘 |
| `1` | AI 问答 |
| `2` | AI 翻译 |
| `3` | 语音命令 |

---

## 4. 初始化（两段式）

产品里请把初始化分成 **进程级准备** 与 **业务级启动**。二者缺一不可，但职责不同。

### 4.1 进程级（Application）

在 `Application.onCreate`（本 Demo：`SdkDemoApp`）：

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

作用：

- 绑定 `Application`，初始化 AI 内部 `SpUtils`
- 无麦权限时主动 `stopRecordService()`，避免脏状态
- 用 `isAppInForeground` 控制是否在 App 路径下拉起录音前台服务（与 HaWoFit 一致）

> 仅做这一步 **不等于** AI 可用。BLE 已连接也不等于 AI 就绪。

### 4.2 业务级（已连接设备后）

推荐顺序（与 Demo / HaWoFit 对齐）：

```text
1. 确认 BLE 已连接（且产品要求时已绑定）
2. BluetoothSDK.setAppStatus(AppStatus.Foreground)   // 可选但建议
3. AiCenter.init(applicationContext, false)         // false：先别自动开录音服务
4. setAiEvent / setErrorMessageProvider / setLog / setCallback
5. setKeyAndSecret(key, secret)                     // 厂商下发渠道凭据
6. 根据固件能力 setRecordFromDevice(...)
7. 若 App 录音路径：申请权限 → startRecordService()
8. setDeviceInfo(AiDeviceInfo)                      // 必做；缺则 80051
9. startWorking()                                   // 注册 BLE AI 监听，真正开始“干活”
```

Kotlin 示例（精简）：

```kotlin
val center = AiCenter.getInstance()
center.init(appContext, /* startRecordService = */ false)
center.setAiEvent(aiEventImpl)
center.setErrorMessageProvider(errorProvider)
center.setLog(myLog)
center.setCallback(object : AiCenter.Callback {
    override fun authorizeCompleted() { /* AFlash 侧授权成功 */ }
    override fun authorizeError(code: Int, msg: String?) { /* 鉴权失败 */ }
})
center.setKeyAndSecret(KEY, SECRET)

// 录音路径：见第 6 节
center.setRecordFromDevice(recordFromDevice)
if (!recordFromDevice) {
    // 已获 RECORD_AUDIO（及 API 34+ FGS mic）后再调用
    center.startRecordService()
}

center.setDeviceInfo(buildAiDeviceInfo())
center.startWorking()
```

### 4.3 `AiDeviceInfo` 必填项

| 字段 | 说明 |
|------|------|
| `id` | **AFlash DeviceId**（渠道授权身份），不是随便填的展示名；缺失/错误会导致鉴权失败 |
| `mac` | 设备 MAC |
| `type` | 设备型号 / 产品类型字符串（与固件/渠道约定一致） |
| `width` / `height` / `cornerRadius` | **真实表盘分辨率与圆角**；AI 表盘打包依赖它们，错了会裁剪/安装异常 |
| `thumbnailWidth` / `thumbnailHeight` / `thumbnailCornerRadius` | 预览缩略图几何 |
| `currentLocale` | App/设备语言，影响云端与错误文案 |
| `platformType` | 显式设置 `HwPlatformType.SIFLI` / `JIELI` / `REALTEK` 等（推荐）；旧代码用 `protocolVersion >= 100 → JIELI` 已废弃 |

`setDeviceInfo()` 内部会触发 AFlash 初始化（`AFlashInitSDK`）。**不要把方法返回当成“授权完成”**；授权结果看 `Callback.authorizeCompleted` / `authorizeError`，以及后续业务错误码。

Demo 中 DeviceId 常用约定：连接 MAC 去分隔符并小写（如 `DC:D9:61:4C:89:94` → `dcd9614c8994`）。这只是 Demo 默认，**真实产品以厂商发放的 DeviceId / 渠道配置为准**。

### 4.4 退出与销毁

| API | 何时用 |
|-----|--------|
| `stopWorking()` | 临时停止 BLE AI 监听（`mWorking=false`，移除 listeners） |
| `destroy()` | 进程退出或彻底关闭 AI（HaWoFit `MainActivity.onDestroy`） |
| `setAiEvent(null)` 等 | 页面销毁时避免泄漏；注意其它模块可能仍依赖全局 `AiCenter` |

注意：某个功能页退出时，**不要轻易 `destroy()` 全局单例**，否则会打断问答/表盘/翻译/会议等其它仍在进行的能力。本 Demo 的 AI 分析页也明确：页面退出只取消本页任务，不销毁全局 `AiCenter`。

---

## 5. 初始化注意点（必读）

1. **`setApplication` 必须在 `init` / `startWorking` 之前**，且只做一次进程绑定。
2. **`init(ctx, false)` 更安全**：等确认 `recordFromDevice` 与麦克风权限后再 `startRecordService()`，避免无权限启动 FGS 失败。
3. **`startWorking()` 幂等**：已在 working 时再次调用会直接 return（日志 `Already working`）。换设备后要确认是否需要 `stopWorking()` 再开，并重新 `setDeviceInfo`。
4. **`setDeviceInfo` 必做**：未设置会出现 `80051 AiDeviceInfoIsNull`。换表 / 换语言 / 改分辨率后请再次设置。
5. **`setPlatformType` 要显式**：决定表盘安装 Handler（QJS vs JieLi WL 等），不要只靠废弃的 `setProtocolVersion`。
6. **Key/Secret 与 DeviceId 必须同一渠道**：混用常见 `40002` / `80401`。
7. **前后台**：`isAppInForeground=false` 时，产品逻辑通常不再为 App 路径强行拉起录音服务；表盘安装弹窗等也应判断前台。
8. **经典蓝牙 / HFP**：走「手表 SCO」路径时，仅有 BLE GATT 不够，需要手表与手机已建立经典蓝牙通话音频链路。
9. **并发**：同时进行 AI 表盘 OTA、音乐/相册推送等大文件传输时，产品层应互斥（HaWoFit 用 `isAiWatchfaceWorking()` 等做拦截）。
10. **UI 回调线程**：`AiEvent` 内更新 UI 请切主线程。
11. **网络**：三大能力均依赖可访问 AFlash；弱网会出现 `1101`/`1102` 等。
12. **日限额**：问答 `10416`、表盘 `10516` 等为云端配额错误，App 应友好提示。

---

## 6. 录音路径（三者共用）

固件字段 `DeviceInfo.isRecordFromDevice`（绑定/连接后可读）决定产品默认策略。App 通过：

```kotlin
AiCenter.getInstance().setRecordFromDevice(fromDevice)
```

写入 SDK。

### 6.1 手表麦（`recordFromDevice = true`）

```text
手表本地录音 → BLE 拉 PCM（getAiRecordData / JieLi V2 等）→ ASR → 后续业务
```

- App **不要**依赖 `startRecordService()` 才能完成手表触发的录音。
- 手机侧通常无需 `RECORD_AUDIO`（手表触发场景）。

### 6.2 手机麦 / SCO（`recordFromDevice = false`）

```text
VoiceRecorderService（前台）+ AudioRecord
  ├─ speakOnWatch=false → 手机内置麦
  └─ speakOnWatch=true  → Bluetooth SCO，手表 HFP 麦作为 Android 输入
```

生产里手表触发的 App 路径，AiCenter 内部 Handler 会按平台/标志打开 SCO（表盘/问答等）。Demo 调试按钮可强制 App 路径并选择是否 SCO。

### 6.3 Auto 策略（HaWoFit / Demo）

```text
若平台为 JIELI 或 固件 recordFromDevice=true → 手表麦
否则 → App 路径 +（前台且有权限时）startRecordService()
```

### 6.4 权限申请时机（App 路径）

推荐在 Apply / 启动 AI / 切到手机麦·SCO 时：

1. 申请 `RECORD_AUDIO`
2. API 33+：`POST_NOTIFICATIONS`
3. API 34+：确保 `FOREGROUND_SERVICE_MICROPHONE` 可用
4. 成功后再 `AiCenter.startRecordService()`

本 Demo 实现见 `AiWatchfaceFragment.ensureMicThen(...)`。

---

## 7. AI 聊天（问答 Q&A）

### 7.1 端到端流程

```text
手表进入 AI 问答页
  → BluetoothSDK AiAnswerEnterOrExit.onEnter
  → AiCenter.deviceEnteredAiQA() → AiEvent.deviceEnteredAiQA()

用户点开始录音
  → StartRecordingRequest(type=1, language, …)
  → AiCenter.deviceStartRecording(1, …)
  → 准备录音 / 检查权限 / 启动 ASR 录音
  → 成功后 setStartRecordingResult(0)

用户点结束录音（或超时）
  → EndRecordingRequest
  → stopRecording → ASR 文本
  → setRecordToTextResult(text)
  → AFlashTextToAnswerTextHandler.convert(text)
  → setAiAnswerResult(answer)
  → AiEvent.deviceShowingAiAnswer(text, code, msg)

（可选）手表请求播报
  → TTS → setAiAnswerToVoiceResult
  → AiEvent.playingAnswerVoice(path, code, msg)

退出问答页
  → onExit → deviceExitedAiQA() → cancelAll()
```

### 7.2 App 需要主动调用的 API？

**正常产品路径：不需要。**  
只要 `startWorking()` 已注册监听，问答全流程由固件事件驱动。

App 侧重点：

- 保持连接与 `AiDeviceInfo` / key 有效
- App 录音路径下权限与前台服务就绪
- 实现 `AiEvent` 做 UI（对话气泡、加载态、错误提示）
- 退出页时不要误杀全局 AI

### 7.3 关键回调

```kotlin
override fun deviceEnteredAiQA() { /* 显示“问答中” */ }
override fun deviceExitedAiQA() { /* 收起 UI */ }
override fun deviceStartRecording(type: Int) { /* type==1 */ }
override fun deviceStopRecording(type: Int) { }
override fun deviceRequestAiAnswer() { /* 固件主动要答案 */ }
override fun deviceRequestAiAnswer(state: AiAnswerState?) { /* 状态机推进时的中间态 */ }
override fun deviceShowingAiAnswer(text: String?, code: Int, msg: String?) {
    // code==0 展示答案；否则展示 getErrorMessageForCode(code) / msg
}
override fun playingAnswerVoice(voiceFilePath: String?, code: Int, msg: String?) { }
```

### 7.4 问答注意点

- 录音超时默认约 **12s**（`AiCenter.setRecordTimeout`），过短易空识别。
- App 路径无麦权限：开始录音即向固件回 `80301`。
- 断链时 SDK 停止往下走；固件通常自行提示。
- 日限额：`10416`。
- 内容安全 / 语言不支持等见第 12 节云端码。
- `deviceShowingAiAnswer` **也会被翻译成功回调复用**（见翻译节），UI 若共用需结合当前业务类型区分。

---

## 8. AI 表盘

### 8.1 端到端流程

```text
手表进入 AI 表盘
  → AiWatchfaceEnterOrExit.onEnter
  → deviceEnteredAiWatchface()，aiWatchfaceWorking=true

开始录音 type=0
  → ASR 文本 → setRecordToTextResult
  → 文生图（AFlashTextToImageHandler）
  → deviceAiImageCallback(bitmap, code, msg)          // 大图
  → 生成预览 → devicePerviewImageCallback(...)        // 缩略/预览
  → 手表请求预览 / 正式表盘
  → Image → QJS/WL 打包 → OTA 安装
  → deviceStartedOtaWatchface()
  → deviceOtaWatchfaceProgressUpdated(progress)
  → deviceOtaWatchfaceDone(watchface, code, errorMsg)

退出 AI 表盘
  → deviceExitedAiWatchface()，aiWatchfaceWorking=false
```

预览请求 / 正式表盘请求由固件触发：

- `GenerateAiWatchfacePreviewRequest` → `deviceRequestWathfacePreview(type)`
- `GenerateAiWatchfaceRequest` → `deviceRequestWatchface(type)`

### 8.2 App 需要主动调用的 API？

手表驱动安装：**通常不需要** App 再调「生成表盘」。  
App 必须保证：

1. `AiDeviceInfo` 几何尺寸与真机一致  
2. `platformType` 正确（Sifli / JieLi 安装 Handler 不同）  
3. 相关表盘 AAR 已集成  
4. 监听安装进度，必要时在前台弹进度 UI（HaWoFit 有 OTA 弹窗）  
5. 用 `isAiWatchfaceWorking()` 与其它文件传输互斥  

### 8.3 关键回调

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

### 8.4 表盘注意点

- **分辨率错误是第一大坑**：宽高圆角必须与面板一致，否则预览/打包/OTA 异常（`80023`/`80024`/`80027` 等）。
- 生图失败：`80021` 下载失败等。
- 日限额：`10516`。
- JieLi 与 Sifli 的安装包名/推送通道不同，`setPlatformType` 错了会装错路径。
- 安装进行中避免再开音乐/相册/AGPS 大文件推送。
- Demo 可用「手机录音」按钮做 App 路径联调，但**真机验收以手表进入 AI 表盘为准**。

---

## 9. AI 翻译

### 9.1 端到端流程

```text
手表进入翻译（AiEvent.onEnter AiType.Translate）
  → 创建/复用 AFlashTranslateHandler
  → setInputLanguage(param1) / setOutputLanguage(param2)

（可在页内改语种）
  → AiSettingUpdate(Translate, in, out, …) 更新 Handler 语种

开始录音 type=2
  → ASR 得到源文本
  → setRecordToTextResult(text)
  → translateHandler.convert(text)
       └─ AFlash.chat(..., role=translate 智能体码, inputLang, outputLang)
  → 成功：缓存译文 txt（按 CRC 命名）
  → AiCenter.translateCompleted(text, 0, null)
       ├─ BluetoothSDK.setAiTranslateResult(text, code, msg)  // 回固件
       └─ AiEvent.deviceShowingAiAnswer(text, code, msg)       // 通知 App

固件也可再发 GenerateAiTranslateRequest
  → deviceRequestAiTranslate()
  → AiEvent.deviceRequestAiTranslateResult()
  → 状态机 next() 推进
```

翻译智能体在 Handler 内使用固定 AFlash `aiCode`（渠道侧「翻译」角色）。语种来自固件 `param1/param2`，经 `LanguageUtils` / `LocaleUtils` 映射为云端 locale。

### 9.2 App 需要主动调用的 API？

**正常产品路径：不需要。**  
不要在 App 里自己再调一遍 `AFlash.chat` 做同一笔翻译，除非你在做纯 App 侧能力且脱离手表协议。

### 9.3 关键回调

```kotlin
override fun deviceStartRecording(type: Int) {
    // type == 2 → 翻译录音开始
}
override fun deviceRequestAiTranslateResult() {
    // 固件显式请求翻译结果
}
override fun deviceShowingAiAnswer(text: String?, code: Int, msg: String?) {
    // 翻译成功/失败也会走到这里（与问答共用回调名）
}
```

> 当前 `AiEvent` **没有**单独的 `deviceShowingAiTranslate`。翻译结果复用 `deviceShowingAiAnswer`。若 App 要在同一 UI 区分问答与翻译，请结合最近的 `deviceStartRecording(type)` / 进入事件自行记账。

### 9.4 翻译注意点

- **语种以手表设置为准**：`onEnter` / `onSettingUpdate` 都会刷新 input/output language；App 一般只展示，不覆盖。
- Handler `busy` 时二次 `convert` 会失败（`80031` / busy）。
- 成功译文会落到语音缓存目录下 `{crc32}.txt`，供后续播报/校验。
- 与问答一样依赖录音路径与网络；无权限、空识别、日限额逻辑类似。
- `setAiTranslateResult` 由 SDK 回写固件，App 不要重复回写同一结果。

---

## 10. AiEvent 回调一览

接口：`com.huawo.ai.event.AiEvent`（全部为 `default`，可按需实现）。

| 方法 | 典型场景 |
|------|----------|
| `initFailed(code)` | 初始化失败 |
| `deviceEnteredAiQA` / `deviceExitedAiQA` | 进出问答 |
| `deviceEnteredAiWatchface` / `deviceExitedAiWatchface` | 进出台盘 |
| `deviceStartRecording(type)` / `deviceStopRecording(type)` | 开始/结束录音（0 表盘 / 1 问答 / 2 翻译 / 3 命令） |
| `deviceRequestAiAnswer()` / `(AiAnswerState)` | 请求/推进问答 |
| `deviceRequestAiTranslateResult()` | 请求翻译结果 |
| `deviceRequestAiAgentResult()` | 智能体 |
| `deviceShowingAiAnswer(text, code, msg)` | 展示问答**或翻译**文本结果 |
| `deviceShowingAiAgentResult(...)` | 智能体结果 |
| `playingAnswerVoice(path, code, msg)` | TTS 文件就绪 |
| `deviceAiImageCallback` / `devicePerviewImageCallback` | 表盘大图 / 预览图 |
| `deviceRequestWathfacePreview` / `deviceRequestWatchface` | 固件请求预览/正式表盘 |
| `deviceStartedOtaWatchface` / `ProgressUpdated` / `Done` | 表盘安装生命周期 |
| `meetingResultCompleted(...)` | 会议 |
| `healthDataAnalysisCompleted(...)` | 健康分析 |
| `cancelAll()` | 取消进行中任务 |

HaWoFit 在 `MainActivity` 实现该接口，统一收口日志、会议落库、表盘 OTA 弹窗等。

---

## 11. APP 侧推荐用法

### 11.1 生产 App（HaWoFit 模式）

1. **Application**：`setApplication` + 前后台同步。  
2. **主界面 / 绑定成功后**：若产品带 AI，则 `init(false)` → 设 event/log/key → 按固件 `recordFromDevice` 设路径 → 前台且 App 路径则 `startRecordService()` → `setDeviceInfo` → `startWorking()`。  
3. **用户几乎只在手表操作**；手机负责保活监听、权限、进度 UI、结果存储。  
4. **进程销毁**：`destroy()` 并清空 listener，避免泄漏。  
5. **换语言**：更新 `AiDeviceInfo.currentLocale` 再 `setDeviceInfo`。  
6. **AI 表盘编辑页**：进入前确保 AiCenter 已 init，避免 `VoiceRecorderService` context 为空。

### 11.2 SDK Demo 模式

- Home → **AI** → **AI DEMO**（或表盘 Tab → AI）：`AiWatchfaceFragment`  
- 可手动选录音模式 / 平台 / 分辨率，便于双路径联调  
- 指南页文案见 AI 中心「使用指引」卡片  

### 11.3 不要做的事

- 未 `setDeviceInfo` 就让用户上手表 AI  
- App 路径未授权麦就指望录音成功  
- 在业务页随意 `destroy()` 全局 AiCenter  
- 用错误分辨率测 AI 表盘并当成 SDK Bug  
- 把问答 `deviceShowingAiAnswer` 与翻译结果混在同一气泡且不做 type 区分（若产品需要区分）  
- Key/Secret 打进公开文档或 logcat  

### 11.4 与其它模块共存

| 场景 | 建议 |
|------|------|
| AI 表盘安装中 | 拒绝 OTA / 音乐 / 相册等互斥传输 |
| 仅做无屏健康报告 | 可不 `startRecordService`，但勿与手表 AI 监听需求冲突；见 §23 |
| 多页面都要 AiEvent | 使用桥接/责任链（Demo 健康分析用 `HealthAiEvent` 包一层 previous），避免互相 `setAiEvent` 覆盖 |

---

## 12. 常见错误码

来源：`com.huawo.ai.Error`（节选）。

| 码 | 含义 | 常见原因 |
|----|------|----------|
| `0` | 成功 | — |
| `80051` | DeviceInfo 为空 | 未 `setDeviceInfo` |
| `80301` | 未授予录音权限 | App 路径无 `RECORD_AUDIO` |
| `80041` | 无麦克风权限 | 同上 |
| `80002` | 录音文件为空 | 录音失败/过短 |
| `80321` / `4` | 转写为空 | 环境噪声、未说话、模型空结果 |
| `80421` | 问答失败 | 云端/模型 |
| `80021` | 下图失败 | 网络/URL |
| `80023` | 缩放裁剪失败 | 几何/图片异常 |
| `80024` | 转 bin 失败 | 打包工具/参数 |
| `80027` | QJS 构建失败 | 表盘资源/平台 |
| `80031` | 模型错误 | AFlash 业务错误；翻译 busy 等 |
| `80401` | 鉴权失败 | key/secret/DeviceId/网络 |
| `40002` | Key/Secret 无效 | 凭据错误 |
| `10416` | 问答日限额 | 配额 |
| `10516` | 表盘日限额 | 配额 |
| `1101`/`1102` | AFlash 超时/连不上 | 网络 |
| `8`/`9`/`10` | 次数不足 | 订阅/免费次数 |
| `12` | 内容限制 | 安全策略 |
| `13` | 不支持的语言 | 语种不在列表 |

展示文案优先：`AiCenter.getErrorMessageForCode(code)`（可自定义 `IErrorMessageProvider`）。

---

## 13. 联调检查清单

**启动前**

- [ ] BLE 已连接，产品要求时已绑定  
- [ ] `setApplication` 已调用  
- [ ] `setKeyAndSecret` 与 DeviceId 同渠道  
- [ ] `setDeviceInfo` 已设置且分辨率正确、`platformType` 正确  
- [ ] `startWorking()` 已调用且日志无异常  
- [ ] App 路径：麦权限 +（API 34）FGS mic + 已 `startRecordService`  
- [ ] 手表麦路径：固件 `recordFromDevice` 与 `setRecordFromDevice(true)` 一致  
- [ ] 网络可访问 AFlash  

**问答**

- [ ] 手表进 AI 问答有 `deviceEnteredAiQA`  
- [ ] 录音开始/结束日志 type=1  
- [ ] 手机/手表能看到答案；失败有明确 code  

**表盘**

- [ ] 进 AI 表盘有 enter 回调  
- [ ] 生图回调有 Bitmap；预览尺寸合理  
- [ ] 安装进度与 Done；手表表盘列表出现新表盘  

**翻译**

- [ ] 进翻译后语种 param 打到日志  
- [ ] 录音 type=2；译文回传到手表  
- [ ] App 若展示结果，能处理 `deviceShowingAiAnswer`  

**回归**

- [ ] 切后台再回前台，App 路径服务策略符合预期  
- [ ] 断连重连后重新 `setDeviceInfo` + 确认 working  
- [ ] 与 OTA/推送互斥正常  

---

## 14. Demo 入口对照

| 文档 / 代码 | 内容 |
|-------------|------|
| `SdkDemoApp.kt` | 进程级 `setApplication` + 前后台 |
| `ui/watchface/AiWatchfaceFragment.kt` | AI 表盘 + 双录音路径 + AiEvent 全量演示 |
| `ui/features/AiGuideFragment.kt` / AI 中心指引卡片 | 集成步骤摘要 |
| `ui/features/AiAnalysisFragment.kt` | 无屏报告（非本文三大能力） |
| [`SDK_android.md`](./SDK_android.md) §23 | 健康/洞察/睡眠报告字段 |
| HaWoFit `MainActivity.initAIWatchFace` | 生产级初始化与 AiEvent 收口 |

---

## 附录 A：最小集成伪代码（三大能力共用）

```kotlin
class MyApp : Application() {
    override fun onCreate() {
        super.onCreate()
        SpUtils.init(this)
        AiCenter.getInstance().setApplication(this)
        // 同步 isAppInForeground …
    }
}

fun startDeviceAiAfterBleConnected(activity: Activity, info: AiDeviceInfo, recordFromDevice: Boolean) {
    val ai = AiCenter.getInstance()
    ai.init(activity.applicationContext, false)
    ai.setAiEvent(activity as AiEvent) // 或独立实现类
    ai.setErrorMessageProvider(activity as IErrorMessageProvider)
    ai.setKeyAndSecret(BuildConfig.AI_KEY, BuildConfig.AI_SECRET)
    ai.setRecordFromDevice(recordFromDevice)
    if (!recordFromDevice) {
        // 先确保 RECORD_AUDIO（及 API 34 FGS）已授予
        ai.startRecordService()
    }
    ai.setDeviceInfo(info)
    ai.startWorking()
}
```

之后：**用户只在手表使用 AI 聊天 / AI 表盘 / AI 翻译**；App 通过 `AiEvent` 观察状态即可。

---

## 附录 B：版本与文档关系

| 文档 | 覆盖范围 |
|------|----------|
| **本文（中文）** | 手表驱动的 AI 聊天、AI 表盘、AI 翻译：初始化、录音路径、事件流、注意点 |
| [`AI_SDK_Chat_Watchface_Translate.md`](./AI_SDK_Chat_Watchface_Translate.md) | 同内容英文版 |
| `SDK_android.md` §23 | 无屏 AI 分析报告请求/响应 |
| `README.md` | Demo 工程地图与入口 |

AI AAR / BluetoothSDK 版本以工程 `README.md` 与交付说明为准；升级 AAR 后请重新核对 `AiEvent` 与 `AiType` 是否有新增字段。
