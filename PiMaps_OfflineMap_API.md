# PiMaps 离线地图 REST API

本文档描述 Demo 中离线地图功能所使用的 **PiMaps 原生 HTTP 接口**（实现见 [`OfflineMapApi.kt`](./app/src/main/java/com/huawo/nt/sdkdemo/data/remote/OfflineMapApi.kt)）。

English version: [`PiMaps_OfflineMap_API_en.md`](./PiMaps_OfflineMap_API_en.md).

这些接口直接请求 PiMaps 云端，**不是** HaWoFit 代理路径 `api/v1/devices/pimap/...`。

---

## 概述

| 项 | 值 |
|----|-----|
| Base URL | `https://map-global.iipii.net/` |
| 协议 | HTTPS |
| 数据格式 | JSON（`Content-Type: application/json; charset=utf-8`） |
| 成功判定 | 响应根字段 `code == 0`（可能是数字 `0` 或字符串 `"0"`） |
| Demo 封装 | `com.huawo.nt.sdkdemo.data.remote.OfflineMapApi` |

### 业务流程

```text
1. POST user/login          → 拿到 userId + token（本地缓存，下次可跳过）
2. POST auth/getAuthInfo    → 拿到 authCode，写入手表完成地图授权
3. POST optionalMap/generateFile → 按经纬度框生成离线包，拿到 downloadUrl / md5
4. GET  downloadUrl         → 下载 zip，校验 MD5 后通过 SPP/BLE 推送到手表
```

### 通用响应结构

```json
{
  "code": "0",
  "msg": "成功",
  "data": { }
}
```

| 字段 | 类型 | 说明 |
|------|------|------|
| `code` | number / string | `0` / `"0"` 表示成功 |
| `msg` | string | 提示信息 |
| `data` | object / null | 业务数据；失败时可能为空 |

### 鉴权 Header

除登录接口外，业务接口需在 HTTP Header 中携带：

| Header | 说明 |
|--------|------|
| `token` | 登录返回的会话 token |
| `userId` | 登录返回的用户 ID |
| `Content-Type` | `application/json; charset=utf-8` |

Demo 会把 `userId` / `token` 缓存在 SharedPreferences（`offline_map_api`），有缓存则不再登录。

---

## 1. 用户登录

获取后续接口所需的 `userId` 与 `token`。

| 项 | 值 |
|----|-----|
| Method | `POST` |
| Path | `/user/login` |
| 完整 URL | `https://map-global.iipii.net/user/login` |
| 鉴权 Header | **不需要** |

### Request Body

```json
{
  "phone": "919654481080",
  "pwd": "<RSA 加密后的密码密文>"
}
```

| 字段 | 类型 | 必填 | 说明 |
|------|------|------|------|
| `phone` | string | 是 | 账号手机号 |
| `pwd` | string | 是 | 密码的 **RSA 公钥加密** 密文（Base64），不是明文 |

#### RSA 公钥（密码加密用）

服务端要求密码先用 RSA 公钥加密再提交。Demo 使用的公钥（PKCS#8 / X.509 SubjectPublicKeyInfo，Base64，无 PEM 头尾）：

```text
MIGfMA0GCSqGSIb3DQEBAQUAA4GNADCBiQKBgQCntVNj2x3Kw/0EndhE8+zOianIG0TdPtMrAwWPRwHLdNsd02lE4KsmkZW/9Ac1uno54vydj7D6/Bb0UAKJ5LaocX6nZ66DtYVKPS2Vr45F0shSnzJTGInk68EwrdWRWmZuNccVkDfntIKCjcbw5ha1lZ9EG66hBrJEJHR0Ru2/kwIDAQAB
```

### Response 示例

```json
{
  "code": "0",
  "msg": "成功",
  "data": {
    "id": null,
    "userId": "e7b791b8804c41a687ef299e65e4ef55",
    "token": "v8ifd4ye78p4ra62q1tkavf5n0n9uiujhgksu8h9qcfiprgyhkx87972abktlatm9esycjrx1x5e9eg12xus29y7zgt11ulnuf9s2433y02oomoui96pvmazilybi0v4",
    "ctime": "2026-10-12 09:32:00",
    "updateTime": "2026-10-12 09:32:00"
  }
}
```

| 字段 | 类型 | 说明 |
|------|------|------|
| `data.userId` | string | 后续请求 Header `userId` |
| `data.token` | string | 后续请求 Header `token` |
| `data.ctime` | string | 创建时间 |
| `data.updateTime` | string | 更新时间 |

---

## 2. 获取地图授权码

按设备 `mapUuid` 向云端申请 `authCode`，再通过蓝牙 SDK 写入手表完成地图授权。

| 项 | 值 |
|----|-----|
| Method | `POST` |
| Path | `/auth/getAuthInfo` |
| 完整 URL | `https://map-global.iipii.net/auth/getAuthInfo?type=0001&deviceId={mapUuid}` |
| 鉴权 Header | 需要 `token`、`userId` |

Query 与 Body 均带 `type`、`deviceId`（与 Demo 实现一致）。

### Query

| 参数 | 说明 |
|------|------|
| `type` | 固定 `0001` |
| `deviceId` | 设备地图 UUID（`mapUuid`，需 URL Encode） |

### Request Body

```json
{
  "type": "0001",
  "deviceId": "<mapUuid>"
}
```

| 字段 | 类型 | 必填 | 说明 |
|------|------|------|------|
| `type` | string | 是 | 固定 `"0001"` |
| `deviceId` | string | 是 | 设备 `mapUuid`（来自设备信息） |

### Response（成功时关注）

```json
{
  "code": 0,
  "msg": "成功",
  "data": {
    "authCode": "<授权码>"
  }
}
```

| 字段 | 类型 | 说明 |
|------|------|------|
| `data.authCode` | string | 写入手表的地图授权码；为空则视为失败 |

Demo 拿到 `authCode` 后调用 SDK 写入设备（见 `OfflineMapDownloadViewModel.ensureMapAuthorized()`）。

---

## 3. 生成离线地图包

按经纬度范围请求生成离线地图 zip，返回下载地址与校验信息。

| 项 | 值 |
|----|-----|
| Method | `POST` |
| Path | `/optionalMap/generateFile` |
| 完整 URL | `https://map-global.iipii.net/optionalMap/generateFile` |
| 鉴权 Header | 需要 `token`、`userId` |

### Request Body

```json
{
  "type": 1,
  "minLongitude": 116.30,
  "minLatitude": 39.90,
  "maxLongitude": 116.45,
  "maxLatitude": 40.00,
  "deviceUuid": "<mapUuid>",
  "manufacturer": "Huawo",
  "model": "<productCode>",
  "reservedStorage": 52048,
  "locationLat": 39.95,
  "locationLon": 116.375
}
```

| 字段 | 类型 | 必填 | 说明 |
|------|------|------|------|
| `type` | number | 是 | Demo 固定为 `1` |
| `minLongitude` | number | 是 | 裁剪框最小经度 |
| `minLatitude` | number | 是 | 裁剪框最小纬度 |
| `maxLongitude` | number | 是 | 裁剪框最大经度 |
| `maxLatitude` | number | 是 | 裁剪框最大纬度 |
| `deviceUuid` | string | 是 | 设备 `mapUuid` |
| `manufacturer` | string | 是 | Demo 固定 `"Huawo"` |
| `model` | string | 是 | 产品型号 / `productCode`（设备 `type`，缺省 `"unknown"`） |
| `reservedStorage` | number | 是 | Demo 固定 `52048` |
| `locationLat` | number | 是 | 裁剪框中心纬度 |
| `locationLon` | number | 是 | 裁剪框中心经度 |

### Response 示例（字段名）

```json
{
  "code": 0,
  "msg": "成功",
  "data": {
    "downloadUrl": "/path/or/https://.../map.zip",
    "md5": "abcdef0123456789...",
    "compressedSize": 12345678,
    "uncompressedSize": 9876543
  }
}
```

| 字段 | 类型 | 说明 |
|------|------|------|
| `data.downloadUrl` | string | 下载地址；可能是完整 `http(s)` URL，也可能是相对路径 |
| `data.md5` | string | zip 文件 MD5（小写 hex），下载后需校验 |
| `data.compressedSize` | number | 见下方「字段互换」说明 |
| `data.uncompressedSize` | number | 见下方「字段互换」说明 |

#### 相对路径解析

若 `downloadUrl` 不以 `http` 开头，Demo 拼成：

```text
https://map-global.iipii.net/{downloadUrl 去掉前导 /}
```

#### 字段互换（重要）

与服务端 `PiMapService` 历史约定一致：接口返回的尺寸字段名是**反的**，Demo 做了互换：

| 接口字段 | Demo / 业务含义 |
|----------|-----------------|
| `compressedSize` | 当作 **未压缩大小**（`PiMapInfo.uncompressedSize`） |
| `uncompressedSize` | 当作 **压缩包大小**（`PiMapInfo.compressedSize`） |

空间不足判断使用互换后的「未压缩大小」与手表剩余空间（KB）比较。

### 对应本地模型

```kotlin
data class PiMapInfo(
    val downloadUrl: String,
    val md5: String,
    val uncompressedSize: Long? = null,
    val compressedSize: Long? = null,
)
```

---

## 4. 下载地图文件

| 项 | 值 |
|----|-----|
| Method | `GET` |
| URL | `generateFile` 返回并解析后的 `downloadUrl` |
| 鉴权 Header | 通常不需要（直链下载） |
| 跟随重定向 | 是 |

### 客户端处理（Demo）

1. 下载到 `context.cacheDir/device/offlinemap/map.zip`
2. 计算文件 MD5，与接口返回的 `md5` 比对
3. 校验通过后经 SPP 或 BLE（`SifliWatchSDK.setMapData`）推送到手表

下载本身不是 JSON API，而是普通文件 GET；超时建议：连接 30s、读取 120s。

---

## 错误处理建议

| 情况 | 建议 |
|------|------|
| `code != 0` | 抛错或提示 `msg` |
| `data` 为空 | 视为失败 |
| `authCode` / `downloadUrl` / `md5` 为空 | 视为失败 |
| 登录 token 失效 | 清除本地缓存后重新调用 `/user/login`（Demo：`OfflineMapApi.clearSession`） |
| 下载 MD5 不一致 | 删除本地 zip 并重试下载或重新 `generateFile` |

---

## 与 Demo 代码对照

| 步骤 | API | 代码入口 |
|------|-----|----------|
| 登录 / 缓存会话 | `POST user/login` | `OfflineMapApi.ensureSession` / `loginAndCache` |
| 地图授权 | `POST auth/getAuthInfo` | `OfflineMapApi.fetchAuthCode` → `OfflineMapDownloadViewModel.ensureMapAuthorized` |
| 申请离线包 | `POST optionalMap/generateFile` | `OfflineMapApi.requestOfflinePackage` |
| 下载 zip | `GET downloadUrl` | `OfflineMapApi.downloadToCache` |
| 推送到手表 | （蓝牙 SDK，非 HTTP） | `BleRepository.pushOfflineMap` |

UI 流程入口：`OfflineMapDownloadFragment` / `OfflineMapDownloadViewModel.install()`。
