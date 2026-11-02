# PiMaps Offline Map REST API

This document describes the **native PiMaps HTTP APIs** used by the Demo offline-map feature (implementation: [`OfflineMapApi.kt`](./app/src/main/java/com/huawo/nt/sdkdemo/data/remote/OfflineMapApi.kt)).

Chinese version: [`PiMaps_OfflineMap_API.md`](./PiMaps_OfflineMap_API.md).

These endpoints call the PiMaps cloud directly — **not** the HaWoFit proxy path `api/v1/devices/pimap/...`.

---

## Overview

| Item | Value |
|------|--------|
| Base URL | `https://map-global.iipii.net/` |
| Protocol | HTTPS |
| Payload | JSON (`Content-Type: application/json; charset=utf-8`) |
| Success | Root field `code == 0` (numeric `0` or string `"0"`) |
| Demo wrapper | `com.huawo.nt.sdkdemo.data.remote.OfflineMapApi` |

### Flow

```text
1. POST user/login                 → obtain userId + token (cache locally; skip next time)
2. POST auth/getAuthInfo           → obtain authCode; write to watch for map authorization
3. POST optionalMap/generateFile   → generate offline package for lat/lon box; get downloadUrl / md5
4. GET  downloadUrl                → download zip, verify MD5, push to watch via SPP/BLE
```

### Common response envelope

```json
{
  "code": "0",
  "msg": "成功",
  "data": { }
}
```

| Field | Type | Description |
|-------|------|-------------|
| `code` | number / string | `0` / `"0"` means success |
| `msg` | string | Message text |
| `data` | object / null | Business payload; may be null on failure |

### Auth headers

Except login, business APIs require these HTTP headers:

| Header | Description |
|--------|-------------|
| `token` | Session token from login |
| `userId` | User ID from login |
| `Content-Type` | `application/json; charset=utf-8` |

The Demo caches `userId` / `token` in SharedPreferences (`offline_map_api`) and skips login when a cache hit exists.

---

## 1. User login

Obtain `userId` and `token` for subsequent APIs.

| Item | Value |
|------|--------|
| Method | `POST` |
| Path | `/user/login` |
| Full URL | `https://map-global.iipii.net/user/login` |
| Auth headers | **Not required** |

### Request body

```json
{
  "phone": "919654481080",
  "pwd": "<RSA-encrypted password ciphertext>"
}
```

| Field | Type | Required | Description |
|-------|------|----------|-------------|
| `phone` | string | Yes | Account phone number |
| `pwd` | string | Yes | Password encrypted with the **RSA public key** (Base64 ciphertext), not plaintext |

#### RSA public key (password encryption)

The server expects the password to be RSA-encrypted before submit. Public key used by the Demo (X.509 SubjectPublicKeyInfo, Base64, no PEM headers):

```text
MIGfMA0GCSqGSIb3DQEBAQUAA4GNADCBiQKBgQCntVNj2x3Kw/0EndhE8+zOianIG0TdPtMrAwWPRwHLdNsd02lE4KsmkZW/9Ac1uno54vydj7D6/Bb0UAKJ5LaocX6nZ66DtYVKPS2Vr45F0shSnzJTGInk68EwrdWRWmZuNccVkDfntIKCjcbw5ha1lZ9EG66hBrJEJHR0Ru2/kwIDAQAB
```

### Response example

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

| Field | Type | Description |
|-------|------|-------------|
| `data.userId` | string | Value for Header `userId` |
| `data.token` | string | Value for Header `token` |
| `data.ctime` | string | Created time |
| `data.updateTime` | string | Updated time |

---

## 2. Get map authorization code

Request an `authCode` for the device `mapUuid`, then write it to the watch via the Bluetooth SDK.

| Item | Value |
|------|--------|
| Method | `POST` |
| Path | `/auth/getAuthInfo` |
| Full URL | `https://map-global.iipii.net/auth/getAuthInfo?type=0001&deviceId={mapUuid}` |
| Auth headers | Requires `token`, `userId` |

Both Query and Body carry `type` and `deviceId` (same as the Demo).

### Query

| Parameter | Description |
|-----------|-------------|
| `type` | Fixed `0001` |
| `deviceId` | Device map UUID (`mapUuid`, URL-encoded) |

### Request body

```json
{
  "type": "0001",
  "deviceId": "<mapUuid>"
}
```

| Field | Type | Required | Description |
|-------|------|----------|-------------|
| `type` | string | Yes | Fixed `"0001"` |
| `deviceId` | string | Yes | Device `mapUuid` (from device info) |

### Response (success fields)

```json
{
  "code": 0,
  "msg": "成功",
  "data": {
    "authCode": "<auth code>"
  }
}
```

| Field | Type | Description |
|-------|------|-------------|
| `data.authCode` | string | Map auth code written to the watch; empty means failure |

After obtaining `authCode`, the Demo writes it to the device (see `OfflineMapDownloadViewModel.ensureMapAuthorized()`).

---

## 3. Generate offline map package

Request an offline map zip for a bounding box; returns download URL and checksum metadata.

| Item | Value |
|------|--------|
| Method | `POST` |
| Path | `/optionalMap/generateFile` |
| Full URL | `https://map-global.iipii.net/optionalMap/generateFile` |
| Auth headers | Requires `token`, `userId` |

### Request body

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

| Field | Type | Required | Description |
|-------|------|----------|-------------|
| `type` | number | Yes | Demo fixed value `1` |
| `minLongitude` | number | Yes | Crop box min longitude |
| `minLatitude` | number | Yes | Crop box min latitude |
| `maxLongitude` | number | Yes | Crop box max longitude |
| `maxLatitude` | number | Yes | Crop box max latitude |
| `deviceUuid` | string | Yes | Device `mapUuid` |
| `manufacturer` | string | Yes | Demo fixed `"Huawo"` |
| `model` | string | Yes | Product model / `productCode` (device `type`; default `"unknown"`) |
| `reservedStorage` | number | Yes | Demo fixed `52048` |
| `locationLat` | number | Yes | Crop box center latitude |
| `locationLon` | number | Yes | Crop box center longitude |

### Response example (field names)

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

| Field | Type | Description |
|-------|------|-------------|
| `data.downloadUrl` | string | Download URL; may be a full `http(s)` URL or a relative path |
| `data.md5` | string | Zip MD5 (lowercase hex); verify after download |
| `data.compressedSize` | number | See “field swap” below |
| `data.uncompressedSize` | number | See “field swap” below |

#### Relative path resolution

If `downloadUrl` does not start with `http`, the Demo builds:

```text
https://map-global.iipii.net/{downloadUrl without leading /}
```

#### Field swap (important)

Per the historical server `PiMapService` convention, the size field names from the API are **inverted**. The Demo swaps them:

| API field | Demo / business meaning |
|-----------|-------------------------|
| `compressedSize` | Treated as **uncompressed size** (`PiMapInfo.uncompressedSize`) |
| `uncompressedSize` | Treated as **compressed package size** (`PiMapInfo.compressedSize`) |

Insufficient-storage checks compare the swapped “uncompressed size” against the watch free space (KB).

### Local model

```kotlin
data class PiMapInfo(
    val downloadUrl: String,
    val md5: String,
    val uncompressedSize: Long? = null,
    val compressedSize: Long? = null,
)
```

---

## 4. Download map file

| Item | Value |
|------|--------|
| Method | `GET` |
| URL | Resolved `downloadUrl` from `generateFile` |
| Auth headers | Usually not required (direct file URL) |
| Follow redirects | Yes |

### Client handling (Demo)

1. Download to `context.cacheDir/device/offlinemap/map.zip`
2. Compute file MD5 and compare with API `md5`
3. On match, push to the watch via SPP or BLE (`SifliWatchSDK.setMapData`)

This step is a plain file GET, not a JSON API. Suggested timeouts: connect 30s, read 120s.

---

## Error handling tips

| Case | Suggestion |
|------|------------|
| `code != 0` | Fail or show `msg` |
| `data` null | Treat as failure |
| Empty `authCode` / `downloadUrl` / `md5` | Treat as failure |
| Login token expired | Clear local cache and call `/user/login` again (Demo: `OfflineMapApi.clearSession`) |
| Download MD5 mismatch | Delete local zip; retry download or re-run `generateFile` |

---

## Mapping to Demo code

| Step | API | Code entry |
|------|-----|------------|
| Login / cached session | `POST user/login` | `OfflineMapApi.ensureSession` / `loginAndCache` |
| Map authorization | `POST auth/getAuthInfo` | `OfflineMapApi.fetchAuthCode` → `OfflineMapDownloadViewModel.ensureMapAuthorized` |
| Request offline package | `POST optionalMap/generateFile` | `OfflineMapApi.requestOfflinePackage` |
| Download zip | `GET downloadUrl` | `OfflineMapApi.downloadToCache` |
| Push to watch | (Bluetooth SDK, not HTTP) | `BleRepository.pushOfflineMap` |

UI entry: `OfflineMapDownloadFragment` / `OfflineMapDownloadViewModel.install()`.
