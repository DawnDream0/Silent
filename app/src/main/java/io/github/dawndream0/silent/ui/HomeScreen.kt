package io.github.dawndream0.silent.ui

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun HomeScreen(state: UiState, onOpenHooks: () -> Unit) {
    val hooks = state.stats?.hooks.orEmpty()
    val level = hookLevel(hooks)
    val hookColor = hookLevelColor(level)

    val active = state.connected && state.systemServer.startsWith("已注入")
    val stateColor = when {
        active -> Color(0xFF10B981)
        state.connected -> Color(0xFFF59E0B)
        else -> Color(0xFFEF4444)
    }
    val stateTitle = when {
        active -> "已激活"
        state.connected -> "已连接，未注入"
        else -> "未激活"
    }
    val stateDetail = when {
        active -> "LSPosed 已注入 system_server，模块正在运行。"
        state.connected -> state.systemServer.ifEmpty { "已连接 LSPosed，但没有发现 system_server 作用域进程。" }
        else -> "未连接 LSPosed。请确认模块已启用并勾选「系统框架」作用域。"
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Card(insideMargin = PaddingValues(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(12.dp)
                        .clip(CircleShape)
                        .background(stateColor),
                )
                Spacer(Modifier.width(12.dp))
                Column {
                    Text(stateTitle, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = stateColor)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        stateDetail,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        color = MiuixTheme.colorScheme.onBackgroundVariant,
                    )
                }
            }
        }

        SectionTitle("模块信息")
        InfoRow(
            "当前 LSPosed",
            if (state.connected) "${state.frameworkName} ${state.frameworkVersion}" else "未连接",
        )
        InfoRow("API 版本", if (state.apiVersion > 0) state.apiVersion.toString() else "-")
        InfoRow("作用域", state.systemServer.ifEmpty { "-" })
        InfoRow(
            "策略通道",
            when {
                state.policyReady -> "已连接 · rev ${state.policyRev}"
                state.policyError != null -> state.policyError!!
                else -> "等待连接",
            },
        )
        InfoRow("统计心跳", heartbeatText(state.heartbeat))

        SectionTitle("设备信息")
        InfoRow("设备", "${Build.MANUFACTURER} ${Build.MODEL}")
        InfoRow("系统", "Android ${Build.VERSION.RELEASE} · SDK ${Build.VERSION.SDK_INT}")
        InfoRow("ABI", Build.SUPPORTED_ABIS.firstOrNull() ?: "-")
        InfoRow("版本", Build.DISPLAY.ifEmpty { "-" })

        SectionTitle("Hook 锚点")
        Card(onClick = onOpenHooks, insideMargin = PaddingValues(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(hookColor),
                )
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text("Hook 锚点检测", fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Text(
                        hookSummary(hooks, level),
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                        color = hookColor,
                    )
                }
                Text("›", fontSize = 20.sp, color = MiuixTheme.colorScheme.onBackgroundVariant)
            }
        }
        Text(
            "点击查看每一项 Hook 的详细状态，并在弹窗中重新检测。",
            fontSize = 10.sp,
            color = MiuixTheme.colorScheme.onBackgroundVariant,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
    }
}

private fun hookSummary(hooks: List<io.github.dawndream0.silent.core.HookStatus>, level: HookLevel): String =
    when {
        hooks.isEmpty() -> "等待 system_server 上报检测数据"
        else -> "${hooks.count { it.ok }} / ${hooks.size} 项通过 · ${hookLevelTitle(level, hooks)}"
    }

private fun heartbeatText(heartbeat: Long): String {
    if (heartbeat <= 0) return "尚未上报"
    val age = ((System.currentTimeMillis() - heartbeat) / 1000).coerceAtLeast(0)
    return when {
        age <= 30 -> "在线 · ${age} 秒前上报"
        age < 3_600 -> "离线 · ${age / 60} 分钟前上报"
        else -> "离线 · ${age / 3_600} 小时前上报"
    }
}
