package com.huawo.nt.sdkdemo.ui.features

import android.widget.LinearLayout
import androidx.fragment.app.viewModels
import com.huawo.nt.sdkdemo.R
import com.huawo.nt.sdkdemo.ui.ViewModelFactory

/** 0x75 日程：读取、覆盖同步一条示例、增量删除示例、覆盖清空。 */
class PhoneScheduleFragment : BaseFeatureFragment() {
    override val cardLayout: Boolean = true
    private val viewModel: PhoneScheduleViewModel by viewModels { ViewModelFactory() }
    override val titleRes: Int = R.string.feature_phone_schedule
    override fun uiStateFlow() = viewModel.uiState

    override fun buildActions(container: LinearLayout) {
        val actions = addActionCard(container, R.string.ui_actions)
        addActionButton(actions, R.string.phone_schedule_get) { viewModel.load() }
        addActionButton(actions, R.string.phone_schedule_overwrite) { viewModel.overwriteDemo() }
        addActionButton(actions, R.string.phone_schedule_delete_demo) { viewModel.deleteDemo() }
        addActionButton(actions, R.string.phone_schedule_clear, destructive = true) { viewModel.clearAll() }
    }
}
