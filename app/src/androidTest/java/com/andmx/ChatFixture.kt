package com.andmx

import android.content.Context
import com.andmx.ui2.chat.ChatController
import com.andmx.ui2.chat.ChatModule
import com.andmx.ui2.chat.ChatViewModel

internal fun chatFixture(context: Context) = ChatViewModel(
    context,
    ChatController.get(context),
    ChatModule.settings(context),
    ChatModule.providers(context),
    ChatModule.conversations(context),
    ChatModule.projects(context),
    ChatModule.remotes(context),
)
