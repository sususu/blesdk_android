package com.huawo.nt.sdkdemo.ui.features

import android.widget.LinearLayout
import androidx.fragment.app.viewModels
import com.huawo.nt.sdkdemo.R
import com.huawo.nt.sdkdemo.ui.ViewModelFactory

/** 提醒、运动识别和设备请求经典蓝牙连接分别订阅。 */
class ReminderListenerFragment : BaseFeatureFragment() {
    override val cardLayout: Boolean = true
    private val viewModel: ReminderListenerViewModel by viewModels { ViewModelFactory() }
    override val titleRes: Int = R.string.feature_reminder_listener_jl
    override fun uiStateFlow() = viewModel.uiState

    override fun buildActions(container: LinearLayout) {
        val actions = addActionCard(container, R.string.ui_actions)
        addActionButton(actions, R.string.reminder_listener_start) { viewModel.startListening() }
        addActionButton(actions, R.string.reminder_listener_stop) { viewModel.stopListening() }
        addActionButton(actions, R.string.workout_recognition_listener_start) { viewModel.startWorkoutRecognitionListening() }
        addActionButton(actions, R.string.workout_recognition_listener_stop) { viewModel.stopWorkoutRecognitionListening() }
        addActionButton(actions, R.string.bt_request_start) { viewModel.startBtRequestListening() }
        addActionButton(actions, R.string.bt_request_stop) { viewModel.stopBtRequestListening() }
    }

    override fun onStop() {
        viewModel.stopListening("pageStopped")
        viewModel.stopWorkoutRecognitionListening("pageStopped")
        super.onStop()
    }

    override fun onDestroyView() {
        // Keep the request active while Android presents its system pairing UI.
        viewModel.stopBtRequestListening()
        super.onDestroyView()
    }
}
