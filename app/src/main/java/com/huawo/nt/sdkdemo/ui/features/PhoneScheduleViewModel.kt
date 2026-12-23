package com.huawo.nt.sdkdemo.ui.features

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.huawo.nt.sdkdemo.R
import com.huawo.nt.sdkdemo.data.repository.BleRepository
import com.huawo.nt.sdkdemo.util.LocaleHelper
import com.huawo.sdk.bluetoothsdk.interfaces.ops.models.PhoneScheduleEvent2
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 日程同步 2 使用 0x75。覆盖会替换设备上的全部日程；增量删除只提交 id。
 * 设置成功后回读列表，避免把应答当成设备当前内容。
 */
class PhoneScheduleViewModel(
    application: Application,
    private val repository: BleRepository,
) : AndroidViewModel(application) {
    private fun str(resId: Int, vararg args: Any): String =
        LocaleHelper.localizedContext(getApplication()).getString(resId, *args)

    private val _uiState = MutableStateFlow(FeatureUiState(status = str(R.string.phone_schedule_ready)))
    val uiState: StateFlow<FeatureUiState> = _uiState.asStateFlow()

    fun load() = runAction(R.string.phone_schedule_loading) {
        format(repository.getPhoneSchedules())
    }

    fun overwriteDemo() = runAction(R.string.phone_schedule_syncing) {
        repository.syncPhoneSchedules2(
            repository.overwritePhoneScheduleSync(listOf(repository.createDemoPhoneSchedule())),
        )
        str(R.string.phone_schedule_overwrite_ok) + "\n" + format(repository.getPhoneSchedules())
    }

    fun deleteDemo() = runAction(R.string.phone_schedule_syncing) {
        repository.syncPhoneSchedules2(repository.incrementalDeletePhoneScheduleSync(listOf(1L)))
        str(R.string.phone_schedule_delete_ok) + "\n" + format(repository.getPhoneSchedules())
    }

    fun clearAll() = runAction(R.string.phone_schedule_syncing) {
        repository.syncPhoneSchedules2(repository.overwritePhoneScheduleSync(emptyList()))
        str(R.string.phone_schedule_clear_ok) + "\n" + format(repository.getPhoneSchedules())
    }

    private fun format(events: List<PhoneScheduleEvent2>): String {
        if (events.isEmpty()) return str(R.string.phone_schedule_empty)
        return events.joinToString("\n\n") { event ->
            str(
                R.string.phone_schedule_item,
                event.id,
                event.title.orEmpty(),
                "%04d-%02d-%02d %02d:%02d".format(
                    event.startYear,
                    event.startMonth,
                    event.startDay,
                    event.startHour,
                    event.startMinute,
                ),
                "%04d-%02d-%02d %02d:%02d".format(
                    event.endYear,
                    event.endMonth,
                    event.endDay,
                    event.endHour,
                    event.endMinute,
                ),
                event.repeatType?.name ?: "None",
            )
        }
    }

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
