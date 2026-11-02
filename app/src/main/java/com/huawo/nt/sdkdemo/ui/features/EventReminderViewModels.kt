package com.huawo.nt.sdkdemo.ui.features

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.huawo.nt.sdkdemo.R
import com.huawo.nt.sdkdemo.data.repository.BleRepository
import com.huawo.nt.sdkdemo.util.LocaleHelper
import com.huawo.sdk.bluetoothsdk.interfaces.ops.models.Reminder
import com.huawo.sdk.bluetoothsdk.interfaces.ops.models.ReminderType
import com.huawo.sdk.bluetoothsdk.interfaces.ops.models.RepeatPeriodUnit
import com.huawo.sdk.bluetoothsdk.interfaces.ops.models.TimePoint
import java.util.Calendar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Device event reminder. Weekdays use Monday = 0 through Sunday = 6, matching the watch reminder screen. */
data class EventReminder(
    val id: Int,
    val on: Boolean,
    val type: ReminderType,
    val content: String,
    val hour: Int,
    val minute: Int,
    val week: Set<Int>,
)

class EventReminderListViewModel(
    application: Application,
    private val repository: BleRepository,
) : AndroidViewModel(application) {
    data class State(
        val items: List<EventReminder> = emptyList(),
        val busy: Boolean = false,
        val loaded: Boolean = false,
        val message: String = "",
    )

    private val _uiState = MutableStateFlow(State())
    val uiState = _uiState.asStateFlow()
    private var version = 0L

    private fun str(id: Int, vararg args: Any) =
        LocaleHelper.localizedContext(getApplication()).getString(id, *args)

    fun refresh() {
        if (_uiState.value.busy) return
        if (!repository.isConnected()) {
            _uiState.value = State(message = str(R.string.event_reminder_need_connection))
            return
        }
        val token = ++version
        _uiState.update { it.copy(busy = true, message = str(R.string.event_reminder_loading)) }
        viewModelScope.launch {
            try {
                val items = repository.getReminders().map { it.toEventReminder(::typeName) }
                if (token != version) return@launch
                _uiState.value = State(items = items, loaded = true)
                Log.i(TAG, "getReminders success count=${items.size}")
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (token != version) return@launch
                Log.e(TAG, "getReminders failed", error)
                _uiState.update {
                    it.copy(
                        busy = false,
                        message = str(R.string.event_reminder_load_failed, error.message ?: error.javaClass.simpleName),
                    )
                }
            }
        }
    }

    fun showLimit() {
        if (_uiState.value.busy) return
        _uiState.update { it.copy(message = str(R.string.event_reminder_limit, MAX_COUNT)) }
    }

    /** Returns false when the switch must stay on the previous device value. */
    fun setOn(id: Int, on: Boolean): Boolean {
        val current = _uiState.value
        if (current.busy) return false
        val item = current.items.find { it.id == id } ?: return false
        if (item.on == on) return true
        if (!repository.isConnected()) {
            _uiState.update { it.copy(message = str(R.string.event_reminder_need_connection)) }
            return false
        }
        val token = ++version
        _uiState.update {
            it.copy(
                busy = true,
                message = str(R.string.event_reminder_saving),
                items = it.items.map { row -> if (row.id == id) row.copy(on = on) else row },
            )
        }
        viewModelScope.launch {
            try {
                repository.editReminder(item.copy(on = on).toSdkReminder(assignId = true))
                if (token != version) return@launch
                Log.i(TAG, "editReminder toggle success id=$id on=$on")
                _uiState.update { it.copy(busy = false, message = "") }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (token != version) return@launch
                Log.e(TAG, "editReminder toggle failed id=$id", error)
                _uiState.update {
                    it.copy(
                        busy = false,
                        message = str(R.string.event_reminder_save_failed, error.message ?: error.javaClass.simpleName),
                        items = it.items.map { row -> if (row.id == id) row.copy(on = item.on) else row },
                    )
                }
            }
        }
        return true
    }

    fun delete(id: Int) {
        val current = _uiState.value
        if (current.busy || current.items.none { it.id == id }) return
        if (!repository.isConnected()) {
            _uiState.update { it.copy(message = str(R.string.event_reminder_need_connection)) }
            return
        }
        val token = ++version
        _uiState.update { it.copy(busy = true, message = str(R.string.event_reminder_saving)) }
        viewModelScope.launch {
            try {
                repository.delReminderBy(id)
                if (token != version) return@launch
                Log.i(TAG, "delReminderBy success id=$id")
                _uiState.update {
                    it.copy(
                        busy = false,
                        loaded = true,
                        message = "",
                        items = it.items.filterNot { row -> row.id == id },
                    )
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (token != version) return@launch
                Log.e(TAG, "delReminderBy failed id=$id", error)
                _uiState.update {
                    it.copy(
                        busy = false,
                        message = str(R.string.event_reminder_delete_failed, error.message ?: error.javaClass.simpleName),
                    )
                }
            }
        }
    }

    private fun typeName(type: ReminderType) = str(typeNameRes(type))

    private companion object {
        const val TAG = "EventReminderList"
    }
}

class EventReminderEditViewModel(
    application: Application,
    private val repository: BleRepository,
) : AndroidViewModel(application) {
    data class State(
        val draft: EventReminder = EventReminder(
            id = NEW_ID,
            on = true,
            type = ReminderType.Meet,
            content = "",
            hour = 0,
            minute = 0,
            week = emptySet(),
        ),
        val baseline: EventReminder = draft,
        val busy: Boolean = false,
        val message: String = "",
    ) {
        val isNew: Boolean get() = draft.id == NEW_ID
        val canSave: Boolean
            get() = !busy &&
                draft.type in REMINDER_TYPES &&
                draft.content.isNotBlank() &&
                draft.week.isNotEmpty() &&
                (isNew || draft != baseline)
    }

    private val _uiState = MutableStateFlow(State())
    val uiState = _uiState.asStateFlow()
    private val _close = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val close = _close.asSharedFlow()
    private var started = false

    private fun str(id: Int, vararg args: Any) =
        LocaleHelper.localizedContext(getApplication()).getString(id, *args)

    fun start(existing: EventReminder?) {
        if (started) return
        started = true
        val draft = existing?.normalized() ?: newDraft()
        _uiState.value = State(draft = draft, baseline = draft)
    }

    fun setType(type: ReminderType) {
        if (type !in REMINDER_TYPES) return
        _uiState.update { state ->
            if (state.busy || state.draft.type == type) return@update state
            state.copy(
                message = "",
                draft = state.draft.copy(type = type, content = str(typeNameRes(type))),
            )
        }
    }

    fun setContent(value: String) {
        val cleaned = value.replace(" ", "").replace("\n", "").replace("\r", "").take(MAX_CONTENT_LENGTH)
        _uiState.update { state ->
            if (state.busy || state.draft.type != ReminderType.Custom || state.draft.content == cleaned) {
                state
            } else {
                state.copy(message = "", draft = state.draft.copy(content = cleaned))
            }
        }
    }

    fun setTime(hour: Int, minute: Int) {
        _uiState.update { state ->
            if (state.busy) return@update state
            state.copy(message = "", draft = state.draft.copy(hour = hour, minute = minute))
        }
    }

    fun toggleDay(day: Int) {
        if (day !in 0..6) return
        _uiState.update { state ->
            if (state.busy) return@update state
            val week = state.draft.week.toMutableSet()
            if (!week.add(day)) week.remove(day)
            state.copy(message = "", draft = state.draft.copy(week = week))
        }
    }

    fun save() {
        val current = _uiState.value
        if (!current.canSave) return
        if (!repository.isConnected()) {
            _uiState.update { it.copy(message = str(R.string.event_reminder_need_connection)) }
            return
        }
        _uiState.update { it.copy(busy = true, message = str(R.string.event_reminder_saving)) }
        viewModelScope.launch {
            try {
                val existing = repository.getReminders().map { it.toEventReminder(::typeName) }
                val draft = _uiState.value.draft
                val rejected = rejectReason(draft, existing)
                if (rejected != null) {
                    _uiState.update { it.copy(busy = false, message = rejected) }
                    return@launch
                }
                if (draft.id == NEW_ID) {
                    if (repository.isWlProtocol()) {
                        val id = nextWlId(existing)
                        if (id == null) {
                            _uiState.update { it.copy(busy = false, message = str(R.string.event_reminder_no_id)) }
                            return@launch
                        }
                        repository.addEventReminderV2(draft.copy(id = id, on = true).toSdkReminder(assignId = true))
                    } else {
                        repository.addReminder(draft.copy(on = true).toSdkReminder(assignId = false))
                    }
                } else {
                    repository.editReminder(draft.toSdkReminder(assignId = true))
                }
                Log.i(TAG, "save success id=${draft.id} type=${draft.type}")
                _close.emit(Unit)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.e(TAG, "save failed", error)
                _uiState.update {
                    it.copy(
                        busy = false,
                        message = str(R.string.event_reminder_save_failed, error.message ?: error.javaClass.simpleName),
                    )
                }
            }
        }
    }

    private fun rejectReason(draft: EventReminder, existing: List<EventReminder>): String? {
        if (draft.id == NEW_ID && existing.size >= MAX_COUNT) {
            return str(R.string.event_reminder_limit, MAX_COUNT)
        }
        val conflict = existing.any { other ->
            other.id != draft.id &&
                other.hour == draft.hour &&
                other.minute == draft.minute &&
                other.week.intersect(draft.week).isNotEmpty()
        }
        return if (conflict) str(R.string.event_reminder_conflict) else null
    }

    private fun nextWlId(existing: List<EventReminder>): Int? =
        WL_ID_RANGE.firstOrNull { candidate -> existing.none { it.id == candidate } }

    private fun newDraft(): EventReminder {
        val now = Calendar.getInstance()
        return EventReminder(
            id = NEW_ID,
            on = true,
            type = ReminderType.Meet,
            content = str(R.string.event_reminder_type_meeting),
            hour = now.get(Calendar.HOUR_OF_DAY),
            minute = now.get(Calendar.MINUTE),
            week = emptySet(),
        )
    }

    private fun EventReminder.normalized(): EventReminder {
        val content = if (type == ReminderType.Custom) content else str(typeNameRes(type))
        return copy(content = content)
    }

    private fun typeName(type: ReminderType) = str(typeNameRes(type))

    private companion object {
        const val TAG = "EventReminderEdit"
    }
}

internal const val NEW_ID = -1
internal const val MAX_COUNT = 10
internal const val MAX_CONTENT_LENGTH = 15
internal val WL_ID_RANGE = 6..15

/** Sunday is shown first, matching the watch weekday selector. The stored index is still Monday = 0. */
internal val WEEK_DISPLAY_ORDER = intArrayOf(6, 0, 1, 2, 3, 4, 5)

internal val REMINDER_TYPES = listOf(
    ReminderType.Meet,
    ReminderType.Sleep,
    ReminderType.Personal,
    ReminderType.TakeExercises,
    ReminderType.TakePills,
    ReminderType.Eat,
    ReminderType.BillingDate,
    ReminderType.Custom,
)

internal fun typeNameRes(type: ReminderType): Int = when (type) {
    ReminderType.Meet -> R.string.event_reminder_type_meeting
    ReminderType.Sleep -> R.string.event_reminder_type_sleep
    ReminderType.Personal -> R.string.event_reminder_type_event
    ReminderType.TakeExercises -> R.string.event_reminder_type_sport
    ReminderType.TakePills -> R.string.event_reminder_type_medicine
    ReminderType.Eat -> R.string.event_reminder_type_eat
    ReminderType.BillingDate -> R.string.event_reminder_type_bill
    else -> R.string.event_reminder_type_custom
}

internal fun weekMask(week: Set<Int>): Int = week.fold(0) { mask, day -> mask or (1 shl day) }

internal fun weekFromMask(mask: Int): Set<Int> = (0..6).filter { mask and (1 shl it) != 0 }.toSet()

private fun Reminder.toEventReminder(typeName: (ReminderType) -> String): EventReminder {
    val reminderType = type ?: ReminderType.Unknown
    val point = firstTimePoint
    val stored = content.orEmpty()
    return EventReminder(
        id = id,
        on = isOn,
        type = reminderType,
        content = if (reminderType == ReminderType.Custom) stored else typeName(reminderType),
        hour = point?.hour ?: 0,
        minute = point?.minute ?: 0,
        week = buildSet {
            if (hasMonday()) add(0)
            if (hasTuesday()) add(1)
            if (hasWednesday()) add(2)
            if (hasThursday()) add(3)
            if (hasFriday()) add(4)
            if (hasSaturday()) add(5)
            if (hasSunday()) add(6)
        },
    )
}

private fun EventReminder.toSdkReminder(assignId: Boolean): Reminder {
    val point = TimePoint(hour, minute)
    val days = week
    val reminderId = id
    val enabled = on
    val reminderType = type
    val reminderContent = if (type == ReminderType.Custom) content else ""
    return Reminder().apply {
        if (assignId) id = reminderId
        isOn = enabled
        type = reminderType
        content = reminderContent
        repeatPeriodUnit = RepeatPeriodUnit.Week
        setMonday(0 in days)
        setTuesday(1 in days)
        setWednesday(2 in days)
        setThursday(3 in days)
        setFriday(4 in days)
        setSaturday(5 in days)
        setSunday(6 in days)
        setTimePoint(point)
        timePointList = listOf(point)
    }
}
