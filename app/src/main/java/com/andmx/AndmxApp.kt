package com.andmx

import android.app.Application
import com.andmx.agent.ModelCallTrace
import com.andmx.agent.ext.ExtensionHost
import com.andmx.agent.hooks.HookTrustStore
import com.andmx.automation.AutomationWake
import com.andmx.ui2.chat.ChatController
import com.andmx.workspace.ChangeTracker
import com.andmx.workspace.ProjectManager
import com.andmx.workspace.WorkspaceIndex
import dagger.hilt.android.HiltAndroidApp

@HiltAndroidApp
class AndmxApp : Application() {
    override fun onCreate() {
        val start = android.os.SystemClock.elapsedRealtime()
        super.onCreate()
        com.andmx.llm.VideoAttachments.initialize(this)
        com.andmx.android.DeviceNetwork.install(this)
        com.andmx.android.Workbench.init(this)
        com.andmx.android.ThermalReadBudget.install(this)
        val pm = ProjectManager(this)
        ChangeTracker.install(this)
        HookTrustStore.install(this)
        ModelCallTrace.install(this)
        ExtensionHost.install(this)
        WorkspaceIndex.get(this).onProjectSelected(pm.hostPath.value)
        com.andmx.exec.alpine.RuntimeRecovery.initialized(this, start)
        AutomationWake.onDue = { ChatController.get(this).runDueAutomationsNow() }
    }
}
