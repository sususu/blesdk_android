package com.huawo.nt.sdkdemo.ui.features

import android.widget.LinearLayout
import androidx.fragment.app.viewModels
import com.huawo.nt.sdkdemo.R
import com.huawo.nt.sdkdemo.ui.ViewModelFactory

/** 读取、开启、关闭天气功能开关。设置成功只表示设备应答，不会自动回读。 */
class WeatherFeatureSwitchFragment : BaseFeatureFragment() {
    override val cardLayout: Boolean = true
    private val viewModel: WeatherFeatureSwitchViewModel by viewModels { ViewModelFactory() }
    override val titleRes: Int = R.string.feature_weather_switch
    override fun uiStateFlow() = viewModel.uiState

    override fun buildActions(container: LinearLayout) {
        val actions = addActionCard(container, R.string.ui_actions)
        addActionButton(actions, R.string.weather_switch_get) { viewModel.read() }
        addActionButton(actions, R.string.weather_switch_on) { viewModel.setEnabled(true) }
        addActionButton(actions, R.string.weather_switch_off, destructive = true) { viewModel.setEnabled(false) }
    }
}
