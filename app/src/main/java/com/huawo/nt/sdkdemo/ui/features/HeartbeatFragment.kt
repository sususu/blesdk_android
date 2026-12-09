package com.huawo.nt.sdkdemo.ui.features

import android.widget.LinearLayout
import androidx.fragment.app.viewModels
import com.huawo.nt.sdkdemo.R
import com.huawo.nt.sdkdemo.ui.ViewModelFactory

/** 心跳监听与周期设置分开操作；离开页面只取消本页订阅，不改设备周期。 */
class HeartbeatFragment : BaseFeatureFragment() {
    override val cardLayout: Boolean = true
    private val viewModel: HeartbeatViewModel by viewModels { ViewModelFactory() }
    override val titleRes: Int = R.string.feature_heartbeat
    override fun uiStateFlow() = viewModel.uiState

    override fun buildActions(container: LinearLayout) {
        val listen = addActionCard(container, R.string.heartbeat_card_listen)
        addActionButton(listen, R.string.heartbeat_listen_start) { viewModel.startListening() }
        addActionButton(listen, R.string.heartbeat_listen_stop) { viewModel.stopListening() }

        val interval = addActionCard(container, R.string.heartbeat_card_interval)
        addActionButton(interval, R.string.heartbeat_interval_1) { viewModel.setInterval(1) }
        addActionButton(interval, R.string.heartbeat_interval_5) { viewModel.setInterval(5) }
        addActionButton(interval, R.string.heartbeat_interval_off, destructive = true) { viewModel.setInterval(0) }
    }

    override fun onStop() {
        viewModel.stopListening("pageStopped")
        super.onStop()
    }
}
