package com.andmx.ui2.chat

import com.andmx.ui2.theme.DestinationTile
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.runtime.getValue
import androidx.compose.animation.core.animateFloatAsState
import com.andmx.ui2.theme.Chrome
import com.andmx.ui2.theme.settleContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountTree
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.Difference
import androidx.compose.material.icons.outlined.Newspaper
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.andmx.ui2.settings.tr
import com.andmx.ui2.theme.LocalMotion

@Composable
internal fun WorkbenchTitle(modifier: Modifier, drafting: Boolean, active: Boolean) {
    BoxWithConstraints(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        if (maxHeight < 72.dp) return@BoxWithConstraints
        val spacious = maxHeight >= 250.dp
        val scale by animateFloatAsState(
            if (spacious && !drafting) 1.48f else .96f,
            LocalMotion.current.defaultSpatial, label = "welcomeRobot",
        )
        Column(
            Modifier.settleContent(drafting).padding(horizontal = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(Modifier.height(if (spacious) 164.dp else 90.dp).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Box(Modifier.graphicsLayer { scaleX = scale; scaleY = scale }) {
                    WorkbenchRobot(drafting, active)
                }
                if (spacious && !drafting) {
                    Icon(Icons.Outlined.AutoAwesome, null, Modifier.offset(x = 90.dp, y = (-42).dp).size(26.dp),
                        tint = MaterialTheme.colorScheme.primary)
                    Icon(Icons.Outlined.AutoAwesome, null, Modifier.offset(x = (-86).dp, y = 36.dp).size(18.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (this@BoxWithConstraints.maxHeight > 158.dp && !drafting) {
                Text(tr("今天想做什么？"), style = MaterialTheme.typography.headlineLarge,
                    color = MaterialTheme.colorScheme.onBackground, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
internal fun TaskSuggestions(
    modifier: Modifier,
    visible: Boolean,
    hasWorkspace: Boolean,
    hasChanges: Boolean,
    onSelect: (String) -> Unit,
) {
    val motion = LocalMotion.current
    AnimatedVisibility(visible, modifier = modifier, enter = motion.riseIn(), exit = motion.riseOut()) {
        BoxWithConstraints(Modifier.widthIn(max = Chrome.maxReadingWidth).fillMaxWidth()) {
            val compact = maxHeight < 126.dp
            Row(
                Modifier.padding(horizontal = Chrome.gutter, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (hasWorkspace) {
                    Suggestion(Icons.Outlined.AccountTree, tr("了解项目"), compact, true) {
                        onSelect(tr("请梳理当前项目的用途、入口和主要模块，说明如何运行和测试。"))
                    }
                    if (hasChanges) {
                        Suggestion(Icons.Outlined.Difference, tr("审查改动"), compact, false) {
                            onSelect(tr("请审查当前项目未提交的改动，按严重程度列出问题，标注文件和行号，并指出缺少的测试。"))
                        }
                    } else {
                        Suggestion(Icons.Outlined.BugReport, tr("排查报错"), compact, false) {
                            onSelect(tr("请根据下面的报错定位原因，给出最小修复方案和验证步骤。") + "\n")
                        }
                    }
                } else {
                    Suggestion(Icons.Outlined.Checklist, tr("拆解需求"), compact, true) {
                        onSelect(tr("请把下面的需求拆成实现步骤，列出需要先确认的问题。") + "\n")
                    }
                    Suggestion(Icons.Outlined.Newspaper, tr("前沿快讯"), compact, false) {
                        onSelect(tr("请联网精选过去 24 小时内的 3 条 AI 与软件开发快讯，简述每条对开发者的影响，附发布时间和原文链接。无法核实时请直说。"))
                    }
                }
            }
        }
    }
}

@Composable
private fun RowScope.Suggestion(
    icon: ImageVector,
    label: String,
    compact: Boolean,
    primary: Boolean,
    onClick: () -> Unit,
) {
    DestinationTile(label, icon, onClick, Modifier.weight(1f), compact = compact, accent = primary)
}
