package com.andmx.ui2.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.andmx.ui2.settings.tr
import com.andmx.ui2.theme.LocalMotion
import com.andmx.ui2.theme.TonalAction

@Composable
internal fun WorkbenchTitle(modifier: Modifier, drafting: Boolean, active: Boolean) {
    BoxWithConstraints(modifier.fillMaxWidth(), contentAlignment = Alignment.BottomCenter) {
        val titleStyle = MaterialTheme.typography.headlineLarge
        val titleHeight = with(LocalDensity.current) { titleStyle.lineHeight.toDp() } + 12.dp
        if (maxHeight < titleHeight) return@BoxWithConstraints
        val showLogo = maxHeight >= titleHeight + 100.dp
        Column(
            Modifier.padding(bottom = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (showLogo) WorkbenchRobot(drafting, active)
            Text(
                tr("新任务"), style = titleStyle,
                color = MaterialTheme.colorScheme.onBackground, maxLines = 1,
            )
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
    BoxWithConstraints(modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        val motion = LocalMotion.current
        AnimatedVisibility(visible && maxHeight >= 64.dp, enter = motion.riseIn(), exit = motion.riseOut()) {
            FlowRow(
                Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (hasWorkspace) {
                    Suggestion(Icons.Outlined.AccountTree, tr("了解项目")) {
                        onSelect(tr("请梳理当前项目的用途、入口和主要模块，说明如何运行和测试。"))
                    }
                    if (hasChanges) {
                        Suggestion(Icons.Outlined.Difference, tr("审查改动")) {
                            onSelect(tr("请审查当前项目未提交的改动，按严重程度列出问题，标注文件和行号，并指出缺少的测试。"))
                        }
                    } else {
                        Suggestion(Icons.Outlined.BugReport, tr("排查报错")) {
                            onSelect(tr("请根据下面的报错定位原因，给出最小修复方案和验证步骤。") + "\n")
                        }
                    }
                } else {
                    Suggestion(Icons.Outlined.Checklist, tr("拆解需求")) {
                        onSelect(tr("请把下面的需求拆成实现步骤，列出需要先确认的问题。") + "\n")
                    }
                    Suggestion(Icons.Outlined.Newspaper, tr("前沿快讯")) {
                        onSelect(tr("请联网精选过去 24 小时内的 3 条 AI 与软件开发快讯，简述每条对开发者的影响，附发布时间和原文链接。无法核实时请直说。"))
                    }
                }
            }
        }
    }
}

@Composable
private fun Suggestion(icon: ImageVector, label: String, onClick: () -> Unit) {
    TonalAction(onClick = onClick, contentPadding = PaddingValues(horizontal = 12.dp)) {
        Icon(icon, null, Modifier.size(18.dp))
        Text(label)
    }
}
