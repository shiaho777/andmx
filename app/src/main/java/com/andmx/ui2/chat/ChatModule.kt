package com.andmx.ui2.chat

import android.content.Context
import com.andmx.data.ConversationRepository
import com.andmx.data.CronStore
import com.andmx.exec.files.GuestFs
import com.andmx.settings.ProviderStore
import com.andmx.settings.SettingsStore
import com.andmx.workspace.ProjectManager
import com.andmx.workspace.RemoteWorkspaceStore
import com.andmx.workspace.WorkspaceAccess
import dagger.Module
import dagger.Provides
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@EntryPoint
@InstallIn(SingletonComponent::class)
interface ChatEntryPoint {
    fun controller(): ChatController
}

@Module
@InstallIn(SingletonComponent::class)
object ChatModule {
    @Provides
    fun taskRunner(controller: ChatController): com.andmx.agent.TaskRunner = controller

    @Provides
    @Singleton
    fun conversations(@ApplicationContext context: Context) = ConversationRepository(context)

    @Provides
    @Singleton
    fun cron(@ApplicationContext context: Context) = CronStore(context)

    @Provides
    @Singleton
    fun guestFs(@ApplicationContext context: Context) = GuestFs(context)

    @Provides
    @Singleton
    fun providers(@ApplicationContext context: Context) = ProviderStore(context)

    @Provides
    @Singleton
    fun settings(@ApplicationContext context: Context) = SettingsStore(context)

    @Provides
    @Singleton
    fun projects(@ApplicationContext context: Context) = ProjectManager(context)

    @Provides
    @Singleton
    fun remotes(@ApplicationContext context: Context) = RemoteWorkspaceStore(context)

    @Provides
    @Singleton
    fun access(@ApplicationContext context: Context) = WorkspaceAccess(context)
}
