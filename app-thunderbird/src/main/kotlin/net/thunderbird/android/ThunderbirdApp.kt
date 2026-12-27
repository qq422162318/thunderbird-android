package net.thunderbird.android

import app.k9mail.feature.telemetry.api.TelemetryManager
import com.fsck.k9.K9
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import net.thunderbird.app.common.FeatureFlagApplication
import org.koin.android.ext.android.inject
import org.koin.core.module.Module

class ThunderbirdApp : FeatureFlagApplication() {
    private val telemetryManager: TelemetryManager by inject()

    private val telemetryScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun provideAppModule(): Module = thunderbirdDiModule
    override val appName: String = "thunderbird"
    override val appVersion: String = BuildConfig.VERSION_NAME
    override val buildType: String = BuildConfig.BUILD_TYPE

    override fun onCreate() {
        super.onCreate()

        // Glean initialization does disk I/O. Telemetry is non-critical and buffers its own
        // pings, so initialize it off the main thread to keep cold starts lean — including
        // process restarts triggered in the background by PushService, where a slow main
        // thread can push the app past the foreground-service start timeout.
        telemetryScope.launch {
            initializeTelemetry()
        }
    }

    private fun initializeTelemetry() {
        telemetryManager.init(
            uploadEnabled = K9.isTelemetryEnabled,
            releaseChannel = BuildConfig.GLEAN_RELEASE_CHANNEL,
            versionCode = BuildConfig.VERSION_CODE,
            versionName = BuildConfig.VERSION_NAME,
        )
    }
}
