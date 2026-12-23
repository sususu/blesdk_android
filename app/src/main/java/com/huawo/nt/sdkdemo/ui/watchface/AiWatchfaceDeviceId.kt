package com.huawo.nt.sdkdemo.ui.watchface

import android.util.Log
import android.view.View
import android.widget.EditText
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.huawo.nt.sdkdemo.R
import com.huawo.nt.sdkdemo.data.model.SdkException
import com.huawo.nt.sdkdemo.util.awaitStringValue
import com.huawo.sdk.bluetoothsdk.BluetoothSDK
import com.huawo.sdk.bluetoothsdk.error.ErrorCode
import com.huawo.sdk.bluetoothsdk.interfaces.callback.DeviceInfoCallback
import com.huawo.sdk.bluetoothsdk.interfaces.ops.models.DeviceInfo
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine

internal fun String?.validAiDeviceId(): String? =
    this?.trim()?.takeUnless { it.isEmpty() || it.equals("null", ignoreCase = true) }

/** Both AI watchface pages use the firmware ID verbatim and wait for the current device. */
internal fun Fragment.fetchAiDeviceId(
    field: EditText,
    applyButton: View,
    status: TextView,
    onReady: (DeviceInfo?) -> Unit,
) {
    field.isSaveEnabled = false
    field.setText("")
    val mac = BluetoothSDK.getConnectedDevice()?.mac
    if (mac.isNullOrBlank()) {
        status.setText(R.string.ai_wf_need_connect)
        return
    }
    fun checkDevice() {
        check(mac.equals(BluetoothSDK.getConnectedDevice()?.mac, ignoreCase = true)) {
            getString(R.string.ai_wf_need_connect)
        }
    }
    viewLifecycleOwner.lifecycleScope.launch {
        applyButton.isEnabled = false
        field.isEnabled = false
        status.setText(R.string.ai_wf_fetching_id)
        val info: DeviceInfo?
        var usingLegacyId = false
        try {
            info = suspendCancellableCoroutine<DeviceInfo?> { cont ->
                BluetoothSDK.getDeviceInfo(object : DeviceInfoCallback() {
                    override fun onSuccess(value: DeviceInfo?) {
                        if (cont.isActive) cont.resume(value)
                    }

                    override fun onFail(code: Int) {
                        if (!cont.isActive) return
                        if (code == ErrorCode.DATA_PARSE_ERROR) {
                            Log.w("AiWatchfaceId", "getDeviceInfo parse failed code=$code")
                            cont.resume(null)
                        } else cont.resumeWithException(SdkException(code, "getDeviceInfo failed"))
                    }
                })
            }
            checkDevice()
            val id = info?.id.validAiDeviceId() ?: run {
                usingLegacyId = true
                Log.i("AiWatchfaceId", "DeviceInfo ID unavailable, falling back to getDeviceID")
                val legacy = awaitStringValue("getDeviceID failed") { BluetoothSDK.getDeviceID(it) }
                legacy.validAiDeviceId() ?: throw SdkException(ErrorCode.INVALID_DATA, "getDeviceID returned empty ID")
            }
            checkDevice()
            field.setText(id)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.e("AiWatchfaceId", "Device ID lookup failed", error)
            status.text = if (usingLegacyId && error is SdkException) {
                getString(R.string.ai_wf_fetch_id_fail, error.code)
            } else getString(R.string.feature_failed, error.message.orEmpty())
            return@launch
        } finally {
            applyButton.isEnabled = true
            field.isEnabled = true
        }
        onReady(info)
    }
}
