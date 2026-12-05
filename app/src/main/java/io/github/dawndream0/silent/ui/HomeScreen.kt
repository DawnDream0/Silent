package io.github.dawndream0.silent.ui

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.dawndream0.silent.core.HookStatus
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
            .padding(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        HeroCard(
            state = state,
            stateTitle = stateTitle,
            stateDetail = stateDetail,
            stateColor = stateColor,
        )

        HookEntryCard(
            hooks = hooks,
            level = level,
            hookColor = hookColor,
            onOpen = onOpenHooks,
        )

        SectionTitle("运行信息")
        InfoGroup {
            InfoLine(
                "当前 LSPosed",
                if (state.connected) "${state.frameworkName} ${state.frameworkVersion}" else "未连接",
            )
            InfoLine("API 版本", if (state.apiVersion > 0) state.apiVersion.toString() else "-")
            InfoLine("作用域", state.systemServer.ifEmpty { "-" })
            InfoLine(
                "策略通道",
                when {
                    state.policyReady -> "已连接 · rev ${state.policyRev}"
                    state.policyError != null -> state.policyError!!
                    else -> "等待连接"
                },
            )
            InfoLine("统计心跳", heartbeatText(state.heartbeat))
        }

        SectionTitle("设备信息")
        InfoGroup {
            InfoLine("设备", "${Build.MANUFACTURER} ${Build.MODEL}")
            InfoLine("系统", "Android ${Build.VERSION.RELEASE} · SDK ${Build.VERSION.SDK_INT}")
            InfoLine("ABI", Build.SUPPORTED_ABIS.firstOrNull() ?: "-")
            InfoLine("版本", Build.DISPLAY.ifEmpty { "-" })
        }

        Text(
            "Hook 锚点检测已独立成弹窗；点击上方卡片可查看逐项状态并重新检测。",
            fontSize = 10.sp,
            color = MiuixTheme.colorScheme.onBackgroundVariant,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
    }
}

@Composable
private fun HeroCard(
    state: UiState,
    stateTitle: String,
    stateDetail: String,
    stateColor: Color,
) {
    val context = LocalContext.current
    val shape = RoundedCornerShape(26.dp)
    val brush = Brush.linearGradient(
        colors = listOf(
            MiuixTheme.colorScheme.primary.copy(alpha = 0.34f),
            MiuixTheme.colorScheme.surface,
        ),
    )
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(10.dp, shape)
            .clip(shape)
            .background(brush)
            .padding(18.dp),
    ) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AppAvatar("Silent", context.packageName, size = 52.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("Silent", fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        "LSPosed 模块 · ${versionName(context)}",
                        fontSize = 11.sp,
                        color = MiuixTheme.colorScheme.onBackgroundVariant,
                    )
                }
                StatusPill(stateTitle, stateColor)
            }
            Spacer(Modifier.height(14.dp))
            Text(
                stateDetail,
                fontSize = 12.sp,
                lineHeight = 18.sp,
                color = MiuixTheme.colorScheme.onBackgroundVariant,
            )
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                HeroMeta(
                    label = "框架",
                    value = if (state.connected) {
                        state.frameworkName.ifEmpty { "LSPosed" }
                    } else {
                        "未连接"
                    },
                    modifier = Modifier.weight(1f),
                )
                HeroMeta(
                    label = "API",
                    value = if (state.apiVersion > 0) state.apiVersion.toString() else "-",
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun StatusPill(text: String, color: Color) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(20.dp))
            .background(color.copy(alpha = 0.14f))
            .padding(horizontal = 9.dp, vertical = 5.dp),
    ) {
        Text(text, fontSize = 10.sp, fontWeight = FontWeight.Medium, color = color)
    }
}

@Composable
private fun HeroMeta(label: String, value: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(MiuixTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.58f))
            .padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        Text(label, fontSize = 9.sp, color = MiuixTheme.colorScheme.onBackgroundVariant)
        Spacer(Modifier.height(2.dp))
        Text(
            value,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun HookEntryCard(
    hooks: List<HookStatus>,
    level: HookLevel,
    hookColor: Color,
    onOpen: () -> Unit,
) {
    Card(onClick = onOpen, insideMargin = PaddingValues(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(hookColor.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    when (level) {
                        HookLevel.PASS -> "✓"
                        HookLevel.WARN -> "!"
                        HookLevel.FAIL -> "×"
                    },
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = hookColor,
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("Hook 锚点", fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(2.dp))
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
}

@Composable
private fun InfoGroup(content: @Composable ColumnScope.() -> Unit) {
    Card(insideMargin = PaddingValues(horizontal = 16.dp, vertical = 4.dp)) {
        Column(content = content)
    }
}

@Composable
private fun InfoLine(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            fontSize = 13.sp,
            color = MiuixTheme.colorScheme.onBackgroundVariant,
            modifier = Modifier.width(86.dp),
        )
        Text(
            value,
            fontSize = 12.sp,
            textAlign = TextAlign.End,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

private fun versionName(context: android.content.Context): String =
    runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName
    }.getOrNull().orEmpty().ifEmpty { "0.5.2" }

private fun hookSummary(hooks: List<HookStatus>, level: HookLevel): String =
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
