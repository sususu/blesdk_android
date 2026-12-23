package com.huawo.nt.sdkdemo.ui

import android.app.Application
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.huawo.nt.sdkdemo.SdkDemoApp
import com.huawo.nt.sdkdemo.data.repository.BleRepository
import com.huawo.nt.sdkdemo.ui.bind.BindFlowViewModel
import com.huawo.nt.sdkdemo.ui.features.AlarmsViewModel
import com.huawo.nt.sdkdemo.ui.features.JLAlarmsViewModel
import com.huawo.nt.sdkdemo.ui.features.JLDataSyncViewModel
import com.huawo.nt.sdkdemo.ui.features.AiAnalysisViewModel
import com.huawo.nt.sdkdemo.ui.features.AiHealthAnalysisViewModel
import com.huawo.nt.sdkdemo.ui.features.AlbumTransferViewModel
import com.huawo.nt.sdkdemo.ui.features.AgpsUpdateViewModel
import com.huawo.nt.sdkdemo.ui.features.AutoMonitoringViewModel
import com.huawo.nt.sdkdemo.ui.features.ElectronicCardEditViewModel
import com.huawo.nt.sdkdemo.ui.features.ElectronicCardListViewModel
import com.huawo.nt.sdkdemo.ui.features.EventReminderEditViewModel
import com.huawo.nt.sdkdemo.ui.features.EventReminderListViewModel
import com.huawo.nt.sdkdemo.ui.features.GoalsViewModel
import com.huawo.nt.sdkdemo.ui.features.HeartbeatViewModel
import com.huawo.nt.sdkdemo.ui.features.LiftWristAwakenViewModel
import com.huawo.nt.sdkdemo.ui.features.JLOtaUpgradeViewModel
import com.huawo.nt.sdkdemo.ui.features.ManualMeasurementViewModel
import com.huawo.nt.sdkdemo.ui.features.MusicTransferViewModel
import com.huawo.nt.sdkdemo.ui.features.NotifyViewModel
import com.huawo.nt.sdkdemo.ui.features.OtaUpgradeViewModel
import com.huawo.nt.sdkdemo.ui.features.PhoneScheduleViewModel
import com.huawo.nt.sdkdemo.ui.features.ReminderListenerViewModel
import com.huawo.nt.sdkdemo.ui.features.WeatherFeatureSwitchViewModel
import com.huawo.nt.sdkdemo.ui.features.offlinemap.OfflineMapDownloadViewModel
import com.huawo.nt.sdkdemo.ui.main.HomeViewModel
import com.huawo.nt.sdkdemo.ui.scan.ScanViewModel
import com.huawo.nt.sdkdemo.ui.unbind.UnbindFlowViewModel
import com.huawo.nt.sdkdemo.ui.watchface.OnlineWatchfaceViewModel
import com.huawo.nt.sdkdemo.ui.watchface.JLOnlineWatchfaceViewModel

class ViewModelFactory(
    private val application: Application = SdkDemoApp.instance,
    private val repository: BleRepository = SdkDemoApp.instance.bleRepository,
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        return when {
            modelClass.isAssignableFrom(HomeViewModel::class.java) ->
                HomeViewModel(application, repository) as T
            modelClass.isAssignableFrom(ScanViewModel::class.java) ->
                ScanViewModel(application, repository) as T
            modelClass.isAssignableFrom(BindFlowViewModel::class.java) ->
                BindFlowViewModel(application, repository) as T
            modelClass.isAssignableFrom(UnbindFlowViewModel::class.java) ->
                UnbindFlowViewModel(application, repository) as T
            modelClass.isAssignableFrom(GoalsViewModel::class.java) ->
                GoalsViewModel(application, repository) as T
            modelClass.isAssignableFrom(AlarmsViewModel::class.java) ->
                AlarmsViewModel(application, repository) as T
            modelClass.isAssignableFrom(JLAlarmsViewModel::class.java) ->
                JLAlarmsViewModel(application, repository) as T
            modelClass.isAssignableFrom(JLDataSyncViewModel::class.java) ->
                JLDataSyncViewModel(application, repository) as T
            // AI 分析直接调用云端 SDK；设备功能的 ViewModel 继续共享同一个 BleRepository。
            modelClass.isAssignableFrom(AiAnalysisViewModel::class.java) ->
                AiAnalysisViewModel(application) as T
            modelClass.isAssignableFrom(AiHealthAnalysisViewModel::class.java) ->
                AiHealthAnalysisViewModel(application) as T
            modelClass.isAssignableFrom(AutoMonitoringViewModel::class.java) ->
                AutoMonitoringViewModel(application, repository) as T
            modelClass.isAssignableFrom(LiftWristAwakenViewModel::class.java) ->
                LiftWristAwakenViewModel(application, repository) as T
            modelClass.isAssignableFrom(ReminderListenerViewModel::class.java) ->
                ReminderListenerViewModel(application, repository) as T
            modelClass.isAssignableFrom(HeartbeatViewModel::class.java) ->
                HeartbeatViewModel(application, repository) as T
            modelClass.isAssignableFrom(WeatherFeatureSwitchViewModel::class.java) ->
                WeatherFeatureSwitchViewModel(application, repository) as T
            modelClass.isAssignableFrom(PhoneScheduleViewModel::class.java) ->
                PhoneScheduleViewModel(application, repository) as T
            modelClass.isAssignableFrom(ManualMeasurementViewModel::class.java) ->
                ManualMeasurementViewModel(application, repository) as T
            modelClass.isAssignableFrom(NotifyViewModel::class.java) ->
                NotifyViewModel(application, repository) as T
            modelClass.isAssignableFrom(MusicTransferViewModel::class.java) ->
                MusicTransferViewModel(application, repository) as T
            modelClass.isAssignableFrom(AlbumTransferViewModel::class.java) ->
                AlbumTransferViewModel(application, repository) as T
            modelClass.isAssignableFrom(AgpsUpdateViewModel::class.java) ->
                AgpsUpdateViewModel(application, repository) as T
            modelClass.isAssignableFrom(OtaUpgradeViewModel::class.java) ->
                OtaUpgradeViewModel(application, repository) as T
            modelClass.isAssignableFrom(JLOtaUpgradeViewModel::class.java) ->
                JLOtaUpgradeViewModel(application, repository) as T
            modelClass.isAssignableFrom(OnlineWatchfaceViewModel::class.java) ->
                OnlineWatchfaceViewModel(application, repository) as T
            modelClass.isAssignableFrom(JLOnlineWatchfaceViewModel::class.java) ->
                JLOnlineWatchfaceViewModel(application, repository) as T
            modelClass.isAssignableFrom(OfflineMapDownloadViewModel::class.java) ->
                OfflineMapDownloadViewModel(application, repository) as T
            modelClass.isAssignableFrom(ElectronicCardListViewModel::class.java) ->
                ElectronicCardListViewModel(application, repository) as T
            modelClass.isAssignableFrom(ElectronicCardEditViewModel::class.java) ->
                ElectronicCardEditViewModel(application, repository) as T
            modelClass.isAssignableFrom(EventReminderListViewModel::class.java) ->
                EventReminderListViewModel(application, repository) as T
            modelClass.isAssignableFrom(EventReminderEditViewModel::class.java) ->
                EventReminderEditViewModel(application, repository) as T
            else -> throw IllegalArgumentException("Unknown ViewModel: ${modelClass.name}")
        }
    }
}
