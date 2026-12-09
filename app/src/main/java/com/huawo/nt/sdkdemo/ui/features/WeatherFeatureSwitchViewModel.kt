package com.huawo.nt.sdkdemo.ui.features

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.huawo.nt.sdkdemo.R
import com.huawo.nt.sdkdemo.data.repository.BleRepository
import com.huawo.nt.sdkdemo.util.LocaleHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 天气功能开关是设备设置：读取返回当前值，写入只等待应答。
 * 设置成功后不自动回读，避免把应答当成设备当前状态。
 */
class WeatherFeatureSwitchViewModel(
    application: Application,
    private val repository: BleRepository,
) : AndroidViewModel(application) {
    private fun str(resId: Int, vararg args: Any): String =
        LocaleHelper.localizedContext(getApplication()).getString(resId, *args)

    private val _uiState = MutableStateFlow(FeatureUiState(status = str(R.string.weather_switch_ready)))
    val uiState: StateFlow<FeatureUiState> = _uiState.asStateFlow()

    fun read() = runAction(R.string.weather_switch_reading) {
        val on = repository.getWeatherFeatureSwitch()
        str(R.string.weather_switch_value, switchLabel(on))
    }

    fun setEnabled(on: Boolean) = runAction(R.string.weather_switch_setting) {
        repository.setWeatherFeatureSwitch(on)
        str(R.string.weather_switch_set_ok, switchLabel(on))
    }

    private fun switchLabel(on: Boolean): String = str(if (on) R.string.reminders_on else R.string.reminders_off)

    private fun runAction(statusRes: Int, block: suspend () -> String) {
        if (_uiState.value.busy) return
        viewModelScope.launch {
            _uiState.update { it.copy(busy = true, status = str(statusRes)) }
            try {
                val result = block()
                _uiState.update { it.copy(busy = false, status = str(R.string.feature_success), result = result) }
            } catch (error: Exception) {
                _uiState.update {
                    it.copy(
                        busy = false,
                        status = str(R.string.feature_failed, error.message.orEmpty()),
                        result = error.message.orEmpty(),
                    )
                }
            }
        }
    }
}
