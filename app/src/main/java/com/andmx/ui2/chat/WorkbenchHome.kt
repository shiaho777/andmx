package com.andmx.ui2.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.andmx.R
import com.andmx.ui2.settings.tr

@Composable
internal fun WorkbenchTitle(modifier: Modifier) {
    BoxWithConstraints(modifier.fillMaxWidth(), contentAlignment = Alignment.BottomCenter) {
        val titleStyle = MaterialTheme.typography.headlineMedium
        val titleHeight = with(LocalDensity.current) { titleStyle.lineHeight.toDp() } + 12.dp
        if (maxHeight < titleHeight) return@BoxWithConstraints
        val showLogo = maxHeight >= titleHeight + 60.dp
        Column(
            Modifier.padding(bottom = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (showLogo) {
                Box(Modifier.size(50.dp), contentAlignment = Alignment.Center) {
                    Icon(
                        painterResource(R.drawable.ic_launcher_foreground), null,
                        Modifier.requiredSize(114.dp), tint = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            Text(
                tr("新任务"), style = titleStyle,
                color = MaterialTheme.colorScheme.onBackground, maxLines = 1,
            )
        }
    }
}
