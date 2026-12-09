package com.huawo.nt.sdkdemo.ui.features

import android.app.Application
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.huawo.nt.sdkdemo.R
import com.huawo.nt.sdkdemo.data.repository.BleRepository
import com.huawo.nt.sdkdemo.util.LocaleHelper
import com.huawo.sdk.bluetoothsdk.interfaces.callback.ProbeCallback
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 心跳包监听和周期设置是两件独立的事。
 * 监听只订阅 0xD8 / 0x15；设置周期走 setProbeInterval，0 表示关闭。
 * 退出页面只移除本页订阅，不把设备周期改回关闭。
 */
class HeartbeatViewModel(
    application: Application,
    private val repository: BleRepository,
) : AndroidViewModel(application) {
    private companion object {
        const val TAG = "HeartbeatVM"
        const val MAX_EVENTS = 100
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val events = ArrayDeque<String>()
    private var listener: ProbeCallback? = null
    private var session = 0L
    private var listening = false
    private var lastMinutes: Int? = null

    private fun str(resId: Int, vararg args: Any): String =
        LocaleHelper.localizedContext(getApplication()).getString(resId, *args)

    private val _uiState = MutableStateFlow(FeatureUiState(status = str(R.string.heartbeat_ready)))
    val uiState: StateFlow<FeatureUiState> = _uiState.asStateFlow()

    fun startListening() {
        Log.i(TAG, "startListening enter registered=${listener != null}")
        if (listener != null) return
        val currentSession = ++session
        val callback = object : ProbeCallback() {
            override fun onProbeReceived(macAddress: String, timestamp: Long) {
                val mac = macAddress
                mainHandler.post {
                    if (currentSession != session || listener == null) return@post
                    val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.getDefault())
                        .format(Date(timestamp))
                    val macText = mac.ifBlank { str(R.string.heartbeat_unknown_mac) }
                    val event = str(R.string.heartbeat_event, macText, time, timestamp)
                    appendEvent(event)
                    Log.i(TAG, "onProbeReceived session=$currentSession mac=$mac timestamp=$timestamp")
                }
            }
        }
        try {
            listener = callback
            repository.addProbeListener(callback)
            listening = true
            publishStatus()
            Log.i(TAG, "startListening registered session=$currentSession")
        } catch (error: Exception) {
            session++
            listener = null
            listening = false
            showError("addProbeListener", error)
        }
    }

    fun stopListening(reason: String = "button") {
        Log.i(TAG, "stopListening enter reason=$reason registered=${listener != null}")
        val callback = listener ?: return
        session++
        listening = false
        try {
            repository.removeProbeListener(callback)
            listener = null
            publishStatus()
            Log.i(TAG, "stopListening removed reason=$reason")
        } catch (error: Exception) {
            showError("removeProbeListener reason=$reason", error)
        }
    }

    /** minutes 为 0 时关闭心跳；正数是周期，单位分钟。 */
    fun setInterval(minutes: Int) {
        if (_uiState.value.busy) return
        Log.i(TAG, "setInterval enter minutes=$minutes")
        viewModelScope.launch {
            _uiState.update { it.copy(busy = true, status = str(R.string.heartbeat_setting, intervalLabel(minutes))) }
            try {
                repository.setProbeInterval(minutes)
                lastMinutes = minutes
                _uiState.update { it.copy(busy = false, status = statusText()) }
                Log.i(TAG, "setInterval ok minutes=$minutes")
            } catch (error: Exception) {
                Log.e(TAG, "setProbeInterval failed minutes=$minutes", error)
                _uiState.update {
                    it.copy(
                        busy = false,
                        status = str(R.string.heartbeat_set_failed, intervalLabel(minutes), error.message.orEmpty()),
                    )
                }
            }
        }
    }

    private fun appendEvent(event: String) {
        events.addFirst(event)
        if (events.size > MAX_EVENTS) events.removeLast()
        _uiState.update { it.copy(result = events.joinToString("\n\n")) }
    }

    private fun publishStatus() {
        _uiState.update { it.copy(status = statusText()) }
    }

    private fun statusText(): String {
        val listen = str(if (listening) R.string.heartbeat_listening else R.string.heartbeat_stopped)
        val interval = lastMinutes?.let { str(R.string.heartbeat_interval_value, intervalLabel(it)) }
            ?: str(R.string.heartbeat_interval_unset)
        return str(R.string.heartbeat_status, listen, interval)
    }

    private fun intervalLabel(minutes: Int): String =
        if (minutes == 0) str(R.string.heartbeat_interval_off) else str(R.string.heartbeat_minutes, minutes)

    private fun showError(api: String, error: Exception) {
        Log.e(TAG, "$api failed", error)
        _uiState.update {
            it.copy(status = str(R.string.heartbeat_failed, api, error.message.orEmpty()))
        }
    }

    override fun onCleared() {
        stopListening("viewModelCleared")
        super.onCleared()
    }
}
