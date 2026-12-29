package dev.kryvanta.olyvexis

import dev.kryvanta.olyvexis.update.CrashReporter
import dev.kryvanta.olyvexis.update.UpdateChecker
import android.app.Application
import dev.kryvanta.olyvexis.desktop.DesktopController
import dev.kryvanta.olyvexis.display.CableSession
import dev.kryvanta.olyvexis.input.InputSettings
import dev.kryvanta.olyvexis.shizuku.ShizukuManager
import dev.kryvanta.olyvexis.shizuku.ShizukuState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class OlyvexisApp : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashReporter.install(this)
        UpdateChecker.init(this)
        InputSettings.ensureLoaded(this)
        DesktopController.initPrefs(this)
        dev.kryvanta.olyvexis.desktop.ScreenCapture.init(this)
        ShizukuManager.init(this)
        // Restore global display settings and shortcut service state if a previous session exited abnormally.
        CoroutineScope(Dispatchers.Main).launch {
            ShizukuManager.state.first { it == ShizukuState.Ready }
            if (dev.kryvanta.olyvexis.input.ActiveInput.current == null) {
                dev.kryvanta.olyvexis.input.ShortcutKeyService.setEnabled(false)
            }
            CableSession.recoverLeftoverSettings(this@OlyvexisApp)
            dev.kryvanta.olyvexis.stream.StreamSession.recoverLeftoverSettings(this@OlyvexisApp)
        }
    }
}
