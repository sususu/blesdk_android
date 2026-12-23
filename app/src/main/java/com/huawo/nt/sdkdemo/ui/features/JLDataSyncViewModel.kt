package com.huawo.nt.sdkdemo.ui.features

import android.app.Application
import android.app.KeyguardManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.huawo.nt.sdkdemo.R
import com.huawo.nt.sdkdemo.data.repository.BleRepository
import com.huawo.nt.sdkdemo.util.LocaleHelper
import com.huawo.nt.sdkdemo.util.awaitVoid
import com.huawo.sdk.bluetoothsdk.BluetoothSDK
import com.huawo.sdk.bluetoothsdk.interfaces.callback.RequestWorkoutStartCallback
import com.huawo.sdk.bluetoothsdk.interfaces.callback.RequestWorkoutSyncCallback
import com.huawo.sdk.bluetoothsdk.interfaces.callback.WorkoutRealtimeDataUpdatedCallback
import com.huawo.sdk.bluetoothsdk.interfaces.callback.WorkoutStatusChangedCallback
import com.huawo.sdk.bluetoothsdk.interfaces.ops.models.WorkoutRealtimeData
import com.huawo.sdk.bluetoothsdk.interfaces.ops.models.WorkoutState
import com.huawo.sdk.bluetoothsdk.interfaces.ops.models.WorkoutStatus
import com.huawo.sdk.bluetoothsdk.interfaces.ops.models.WorkoutType
import com.huawo.sdk.bluetoothsdk.wl.models.ActivityDataType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Individual SDK examples: reads never delete, and explicit deletes do not depend on a previous read. */
class JLDataSyncViewModel(
    application: Application,
    private val repository: BleRepository,
) : AndroidViewModel(application) {
    private companion object {
        const val TAG = "JLDataSyncViewModel"
    }

    private fun str(id: Int, vararg args: Any): String =
        LocaleHelper.localizedContext(getApplication()).getString(id, *args)

    private val _uiState = MutableStateFlow(FeatureUiState(status = str(R.string.feature_ready)))
    val uiState = _uiState.asStateFlow()
    private var targetMac: String? = null
    private var requestJob: Job? = null
    private var requestVersion = 0L
    private val mainHandler = Handler(Looper.getMainLooper())
    var pageResumed = false
    private var workoutListener: WorkoutListener? = null

    // Each subscription owns its callbacks. Queued events from an old subscription are ignored.
    private inner class WorkoutListener(val mac: String) : RequestWorkoutStartCallback() {
        var running = false
        // JT01 can end a workout with E4/STOPPED alone, without a D8 status notification.
        val realtimeListener = object : WorkoutRealtimeDataUpdatedCallback() {
            override fun onUpdate(realtimeData: WorkoutRealtimeData) {
                if (realtimeData.state != WorkoutState.STOPPED) return
                mainHandler.post {
                    if (workoutListener !== this@WorkoutListener || !isConnectedTarget(mac)) return@post
                    running = false
                    Log.i(TAG, "E4 STOPPED: ready for next D8/0E request")
                    if (!_uiState.value.busy) {
                        _uiState.update { it.copy(status = str(R.string.jl_workout_listening)) }
                    }
                }
            }
        }
        val statusListener = object : WorkoutStatusChangedCallback() {
            override fun onUpdate(status: WorkoutStatus) {
                mainHandler.post {
                    if (workoutListener === this@WorkoutListener) running = status == WorkoutStatus.Working
                }
            }
        }

        override fun request(workoutType: WorkoutType) {
            mainHandler.post {
                if (workoutListener === this) handleWorkoutStartRequest(this, workoutType)
            }
        }
    }

    private fun isConnectedTarget(mac: String): Boolean =
        repository.isConnected() &&
            mac.equals(repository.currentConnectedMac(), ignoreCase = true) &&
            targetMac?.equals(mac, ignoreCase = true) != false

    fun startWorkoutStartListening() {
        if (workoutListener != null) return
        val mac = repository.currentConnectedMac()
        if (mac.isNullOrBlank() || !isConnectedTarget(mac)) {
            Log.w(TAG, "D8/0E registration skipped: connected=${repository.isConnected()} targetMatches=${targetMac?.equals(mac, true)}")
            _uiState.update { it.copy(status = str(R.string.jl_data_workout_device_changed)) }
            return
        }
        val listener = WorkoutListener(mac)
        workoutListener = listener
        BluetoothSDK.addWorkoutStatusChangedCallback(listener.statusListener)
        BluetoothSDK.addWorkoutRealtimeDataUpdatedListener(listener.realtimeListener)
        repository.addWorkoutStartListener(listener)
        Log.i(TAG, "D8/0E listening")
        _uiState.update { it.copy(status = str(R.string.jl_workout_listening), result = "") }
    }

    fun stopWorkoutStartListening() {
        val listener = workoutListener ?: return
        workoutListener = null
        repository.removeWorkoutStartListener(listener)
        BluetoothSDK.removeWorkoutStatusChangedCallback(listener.statusListener)
        BluetoothSDK.removeWorkoutRealtimeDataUpdatedListener(listener.realtimeListener)
        Log.i(TAG, "D8/0E listener removed")
        _uiState.update { it.copy(status = str(R.string.jl_workout_stopped_listening)) }
    }

    private fun handleWorkoutStartRequest(listener: WorkoutListener, type: WorkoutType) {
        val app = getApplication<Application>()
        if (!pageResumed || app.getSystemService(PowerManager::class.java)?.isInteractive != true ||
            app.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked != false
        ) {
            Log.i(TAG, "D8/0E ignored type=$type page not visible")
            return
        }
        if (!isConnectedTarget(listener.mac)) {
            Log.w(TAG, "D8/0E ignored type=$type device disconnected or changed")
            stopWorkoutStartListening()
            _uiState.update { it.copy(status = str(R.string.jl_data_workout_device_changed)) }
            return
        }
        if (_uiState.value.busy || listener.running) {
            Log.i(TAG, "D8/0E ignored type=$type busy=${_uiState.value.busy} running=${listener.running}")
            if (!_uiState.value.busy) _uiState.update { it.copy(status = str(R.string.jl_workout_duplicate)) }
            return
        }
        val version = ++requestVersion
        val details = str(R.string.jl_workout_requested, type.name, type.value)
        _uiState.update { it.copy(busy = true, status = str(R.string.jl_workout_starting), result = details) }
        requestJob = viewModelScope.launch {
            try {
                Log.i(TAG, "D8/0E START type=$type value=${type.value} interval=1 request=$version")
                repository.startWorkoutFromWatch(type)
                if (version != requestVersion || workoutListener !== listener) return@launch
                check(isConnectedTarget(listener.mac)) { str(R.string.jl_data_workout_device_changed) }
                listener.running = true
                Log.i(TAG, "D8/0E START acknowledged type=$type request=$version")
                _uiState.update { it.copy(status = str(R.string.jl_workout_started)) }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.e(TAG, "D8/0E START failed type=$type request=$version", error)
                if (version == requestVersion && workoutListener === listener) {
                    _uiState.update { it.copy(status = str(R.string.feature_failed, error.message.orEmpty())) }
                }
            } finally {
                if (version == requestVersion) {
                    requestJob = null
                    _uiState.update { it.copy(busy = false) }
                }
            }
        }.takeIf { it.isActive }
    }

    /** Store navigation context only; entering the page does not reconnect or issue a data command. */
    fun setTargetMac(mac: String?) {
        targetMac = mac?.takeIf { it.isNotBlank() }
    }

    fun readStep() = readData("getStepV2", R.string.jl_data_step) { repository.getStepV2() }
    fun readHeartRate() = readData("getHeartRateV2", R.string.jl_data_heart) { repository.getHeartRateV2() }
    fun readSleep() = readData("getSleepV2", R.string.jl_data_sleep) { repository.getSleepV2() }
    fun readHrv() = readData("getHrvV2", R.string.jl_data_hrv) { repository.getHrvV2() }
    fun readSpo2() = readData("getSpo2V2", R.string.jl_data_spo2) { repository.getSpo2V2() }
    fun readStress() = readData("getStressV2", R.string.jl_data_stress) { repository.getStressV2() }
    fun readSkinTemperature() = readData("getSkinTemperature", R.string.jl_data_skin) { repository.getSkinTemperature() }
    fun readBreaths() = readData("getBreaths", R.string.jl_data_breaths) { repository.getBreaths() }
    fun readWorkout() = readData("getWorkoutV2", R.string.jl_data_workout) { repository.getWorkoutV2() }
    fun readRestingHeartRate() = readJieLiHistory(ActivityDataType.HEART_RES, R.string.jl_data_resting_heart)
    fun readTrainingLoad() = readJieLiHistory(ActivityDataType.TRAINING_LOAD, R.string.jl_data_training_load)
    fun readPai() = readJieLiHistory(ActivityDataType.PAI, R.string.jl_data_pai)

    private fun readJieLiHistory(type: ActivityDataType, typeRes: Int) =
        readData("getActivityDataV2(${type.name})", typeRes) { repository.readJieLiHistory(type) }

    fun stopAndReadWorkout() = readData("stopWorkout → getWorkoutV2", R.string.jl_data_workout) {
        val mac = repository.currentConnectedMac() ?: error(str(R.string.error_no_device_to_sync))
        check(targetMac?.equals(mac, ignoreCase = true) != false) { str(R.string.jl_data_workout_device_changed) }
        val ready = CompletableDeferred<Unit>()
        val listener = object : RequestWorkoutSyncCallback() {
            override fun request() {
                // Resume after SDK dispatch returns so cleanup cannot modify its listener iteration.
                mainHandler.post { ready.complete(Unit) }
            }
        }

        // Register before STOP to retain a notification that arrives before its acknowledgement.
        BluetoothSDK.addDeviceRequestWorkoutSyncListener(listener)
        try {
            awaitVoid("stopWorkout failed") { BluetoothSDK.stopWorkout(it) }
            workoutListener?.running = false
            _uiState.update { it.copy(status = str(R.string.jl_data_wait_workout_ready)) }
            val notified = withTimeoutOrNull(5_000L) { ready.await() } != null
            Log.i(TAG, if (notified) "Workout detail trigger=0x16" else "Workout detail trigger=timeout (5000ms)")
        } finally {
            ready.cancel()
            BluetoothSDK.removeDeviceRequestWorkoutSyncListener(listener)
        }
        currentCoroutineContext().ensureActive()
        check(repository.isConnected() && mac.equals(repository.currentConnectedMac(), ignoreCase = true)) {
            str(R.string.jl_data_workout_device_changed)
        }
        repository.getWorkoutV2()
    }

    fun deleteStep() = deleteData("delSports", R.string.jl_data_step) { repository.deleteSports() }
    fun deleteHeartRate() = deleteData("delHeartrates", R.string.jl_data_heart) { repository.deleteHeartrates() }
    fun deleteSleep() = deleteData("delSleeps", R.string.jl_data_sleep) { repository.deleteSleeps() }
    fun deleteHrv() = deleteData("delHrvV2", R.string.jl_data_hrv) { repository.deleteHrvsV2() }
    fun deleteSpo2() = deleteData("delBlood", R.string.jl_data_spo2) { repository.deleteBlood() }
    fun deleteStress() = deleteData("delStress", R.string.jl_data_stress) { repository.deleteStress() }
    fun deleteSkinTemperature() = deleteData("delSkinTemperature", R.string.jl_data_skin) { repository.deleteSkinTemperature() }
    fun deleteBreaths() = deleteData("delBreaths", R.string.jl_data_breaths) { repository.deleteBreaths() }
    fun deleteWorkout() = deleteData("delWorkouts", R.string.jl_data_workout) { repository.deleteWorkouts() }

    private fun readData(api: String, typeRes: Int, block: suspend () -> List<Any>) =
        runAction(api, typeRes, R.string.jl_data_read_action) {
            val items = block()
            Log.i(TAG, "$api received count=${items.size}")
            val details = if (items.isEmpty()) str(R.string.jl_data_empty) else buildString {
                items.forEachIndexed { index, item ->
                    // Keep the repository models' millisecond timestamps and float Celsius values unchanged.
                    appendLine("[$index] $item")
                    Log.i(TAG, "$api [$index] $item")
                }
            }.trimEnd()
            str(R.string.jl_data_read_result, str(typeRes), items.size, details)
        }

    private fun deleteData(api: String, typeRes: Int, block: suspend () -> Unit) =
        runAction(api, typeRes, R.string.jl_data_delete_action) {
            block()
            // Acknowledge this delete only; do not read back or invent a remaining-record count.
            str(R.string.jl_data_delete_result, str(typeRes), api)
        }

    private fun runAction(api: String, typeRes: Int, actionRes: Int, block: suspend () -> String) {
        if (_uiState.value.busy) return
        val version = ++requestVersion
        val type = str(typeRes)
        val action = str(actionRes)
        val running = str(R.string.jl_data_running, action, type, api)
        _uiState.update { it.copy(busy = true, status = running, result = "") }
        requestJob = viewModelScope.launch {
            Log.i(TAG, "$api enter type=$type request=$version connected=${repository.isConnected()}")
            try {
                if (!repository.isConnected()) {
                    val mac = targetMac ?: error(str(R.string.error_no_device_to_sync))
                    Log.i(TAG, "$api reconnect mac=$mac request=$version")
                    _uiState.update { it.copy(status = str(R.string.jl_data_reconnecting, mac)) }
                    repository.connect(mac)
                }
                if (version != requestVersion) return@launch
                _uiState.update { it.copy(status = running) }
                val result = block()
                if (version != requestVersion) return@launch
                Log.i(TAG, "$api success type=$type request=$version")
                _uiState.update { it.copy(status = str(R.string.feature_success), result = result) }
            } catch (error: CancellationException) {
                Log.i(TAG, "$api canceled type=$type request=$version")
                throw error
            } catch (error: Exception) {
                if (version != requestVersion) return@launch
                Log.e(TAG, "$api failed type=$type request=$version", error)
                val message = str(R.string.jl_data_failed, action, type, api, error.message.orEmpty())
                _uiState.update { it.copy(status = message, result = message) }
            } finally {
                // A canceled old operation must not unlock or overwrite a newer request after page re-entry.
                if (version == requestVersion) {
                    requestJob = null
                    _uiState.update { it.copy(busy = false) }
                }
            }
        }.takeIf { it.isActive }
    }

    fun cancelRequest(reason: String) {
        val job = requestJob ?: return
        requestVersion++
        requestJob = null
        job.cancel()
        // Cancel only our wait; queued/sent SDK commands and the shared SDK must remain untouched.
        _uiState.update { it.copy(busy = false, status = str(R.string.jl_data_canceled), result = "") }
        Log.i(TAG, "cancelRequest reason=$reason request=$requestVersion")
    }

    override fun onCleared() {
        stopWorkoutStartListening()
        cancelRequest("viewModelCleared")
        super.onCleared()
    }
}
