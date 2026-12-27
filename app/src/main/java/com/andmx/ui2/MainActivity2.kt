package com.andmx.ui2

import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Bundle
import androidx.activity.viewModels
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import com.andmx.computeruse.MediaProjectionManagerHolder
import com.andmx.computeruse.ScreenCaptureService
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.lifecycle.lifecycleScope
import com.andmx.mcp.McpOAuthFlow
import com.andmx.settings.ProviderSettings
import com.andmx.settings.SettingsStore
import com.andmx.ui2.chat.ChatScreen
import com.andmx.ui2.chat.InboundShares
import com.andmx.ui2.theme.AndMX2Theme
import com.andmx.ui2.theme.workspaceSystemBars
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch

@AndroidEntryPoint
class MainActivity2 : ComponentActivity() {
    private val inboundShares by viewModels<InboundShares>()
    private val projectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        projectionDialogOpen = false
        MediaProjectionManagerHolder.provideGrant(result.resultCode, result.data)
        if (result.resultCode == RESULT_OK && result.data != null) ScreenCaptureService.start(this)
    }

    private var projectionRequested = false

    private var projectionDialogOpen = false

    override fun onPostResume() {
        super.onPostResume()
        if (!projectionRequested) return
        projectionRequested = false
        if (projectionDialogOpen || MediaProjectionManagerHolder.isAuthorized) return
        projectionDialogOpen = true
        MediaProjectionManagerHolder.beginRequest()
        val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        projectionLauncher.launch(manager.createScreenCaptureIntent())
    }

    override fun onResume() {
        super.onResume()
        com.andmx.ui2.chat.TurnNotifier.appForeground = true
    }

    override fun onPause() {
        super.onPause()
        com.andmx.ui2.chat.TurnNotifier.appForeground = false
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        maybeRequestProjection(intent)
        handleInboundIntent(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        projectionDialogOpen = savedInstanceState?.getBoolean("projectionDialogOpen") == true
        projectionRequested = savedInstanceState?.getBoolean("projectionRequested") == true
        val transparentBars = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = transparentBars, navigationBarStyle = transparentBars)
        maybeRequestProjection(intent)
        handleInboundIntent(intent)

        setContent {
            val context = LocalContext.current
            val store = remember { SettingsStore(context) }
            val settings by store.settings.collectAsState(initial = ProviderSettings())

            val localeTag = settings.locale
            androidx.compose.runtime.SideEffect {
                com.andmx.ui2.settings.AppStrings.init(applicationContext)
                com.andmx.ui2.settings.UiLang.apply(localeTag)
            }
            val providerStore = remember { com.andmx.settings.ProviderStore(context) }
            val providers by providerStore.providers.collectAsState(initial = emptyList())
            androidx.compose.runtime.SideEffect {
                com.andmx.agent.WebSearchConfig.apiProvider = settings.searchApiProvider
                com.andmx.agent.WebSearchConfig.apiKey = settings.searchApiKey
                val active = providers.firstOrNull { it.id == settings.activeProviderId }
                    ?: providers.firstOrNull { it.isUsable }
                com.andmx.agent.NativeSearchConfig.provider = active
                com.andmx.agent.NativeSearchConfig.model = settings.model
            }
            AndMX2Theme(settings) {
                val density = LocalDensity.current
                val fontScale = density.fontScale * (settings.uiFontSizePx.coerceIn(12, 20) / 14f)
                androidx.compose.runtime.CompositionLocalProvider(
                    com.andmx.ui2.theme.LocalCodeDensity provides density,
                    LocalDensity provides Density(density.density, fontScale),
                ) {
                Surface(
                    modifier = Modifier.fillMaxSize()
                        .workspaceSystemBars(window, followsSystem = settings.themeMode == "system"),
                    color = MaterialTheme.colorScheme.background,
                    contentColor = MaterialTheme.colorScheme.onBackground,
                ) {
                    androidx.compose.runtime.CompositionLocalProvider(
                        com.andmx.ui2.markdown.LocalCodePreviewConfig provides
                            com.andmx.ui2.markdown.CodePreviewConfig(
                                lightTheme = settings.lightCodeTheme,
                                darkTheme = settings.darkCodeTheme,
                                showLineNumbers = settings.showLineNumbers,
                                wrapLongLines = settings.wrapLongLines,
                                fontSize = settings.codeFontSize
                            )
                    ) {
                        com.andmx.ui2.product.ProductIntroHost { ChatScreen(modifier = Modifier.fillMaxSize()) }
                    }
                }
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("projectionDialogOpen", projectionDialogOpen)
        outState.putBoolean("projectionRequested", projectionRequested)
    }

    private fun maybeRequestProjection(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_REQUEST_PROJECTION, false) != true) return
        intent.removeExtra(EXTRA_REQUEST_PROJECTION)
        if (!projectionDialogOpen && !MediaProjectionManagerHolder.isAuthorized) projectionRequested = true
    }

    /**
     * 消费从系统进来的分享/外链/通知点击。处理完清掉对应 extra，
     * 避免配置变更重建 Activity 时重复注入。
     */
    private fun handleInboundIntent(intent: Intent?) {
        if (intent == null) return
        val oauthUri = intent.data
        if (intent.action == Intent.ACTION_VIEW &&
            oauthUri?.scheme == McpOAuthFlow.SCHEME &&
            oauthUri.host == McpOAuthFlow.HOST
        ) {
            intent.data = null
            intent.action = null
            lifecycleScope.launch {
                val result = McpOAuthFlow.complete(applicationContext, oauthUri)
                android.widget.Toast.makeText(
                    this@MainActivity2,
                    result.message,
                    android.widget.Toast.LENGTH_LONG,
                ).show()
            }
            return
        }
        intent.getLongExtra(EXTRA_CONVERSATION_ID, 0L).takeIf { it > 0L }?.let {
            inboundShares.openConversation(it)
            intent.removeExtra(EXTRA_CONVERSATION_ID)
        }

        when (intent.action) {
            Intent.ACTION_SEND -> {
                val type = intent.type.orEmpty()
                when {
                    type.startsWith("image/") -> {
                        val uri = streamUri(intent)
                        if (uri != null) inboundShares.image(uri)
                    }
                    type == "text/plain" || type.startsWith("text/") -> {
                        val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
                        if (!text.isNullOrBlank()) inboundShares.text(text)
                    }
                }
                intent.removeExtra(Intent.EXTRA_TEXT)
                intent.removeExtra(Intent.EXTRA_STREAM)
                intent.action = null
            }
            Intent.ACTION_VIEW -> {
                val url = intent.dataString.orEmpty()
                if (url.startsWith("http://") || url.startsWith("https://")) {
                    inboundShares.text(url)
                }
                intent.data = null
                intent.action = null
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun streamUri(intent: Intent): Uri? =
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            intent.getParcelableExtra(Intent.EXTRA_STREAM)
        }

    companion object {
        const val EXTRA_REQUEST_PROJECTION = "request_projection"
        const val EXTRA_CONVERSATION_ID = "conversationId"
    }
}

