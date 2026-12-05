package io.github.dawndream0.silent.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.dawndream0.silent.core.HookStatus
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme

enum class HookLevel { PASS, WARN, FAIL }

/** Empty means the module has not published diagnostics yet, not a successful detection. */
internal fun hookLevel(hooks: List<HookStatus>): HookLevel = when {
    hooks.isEmpty() -> HookLevel.WARN
    hooks.all { it.ok } -> HookLevel.PASS
    hooks.any { it.ok } -> HookLevel.WARN
    else -> HookLevel.FAIL
}

internal fun hookLevelTitle(level: HookLevel, hooks: List<HookStatus>): String = when (level) {
    HookLevel.PASS -> "全部通过"
    HookLevel.WARN -> if (hooks.isEmpty()) "等待上报" else "部分异常"
    HookLevel.FAIL -> "检测失败"
}

internal fun hookLevelColor(level: HookLevel): Color = when (level) {
    HookLevel.PASS -> Color(0xFF10B981)
    HookLevel.WARN -> Color(0xFFF59E0B)
    HookLevel.FAIL -> Color(0xFFEF4444)
}

private val hookTimeFormat = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

@Composable
fun HookDialog(
    hooks: List<HookStatus>,
    updatedAt: Long,
    onRefresh: () -> Unit,
    onDismiss: () -> Unit,
) {
    val level = hookLevel(hooks)
    val color = hookLevelColor(level)
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp)
                .heightIn(max = 640.dp),
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(18.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Hook 锚点检测", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            "system_server 上报的 Hook 状态",
                            fontSize = 11.sp,
                            color = MiuixTheme.colorScheme.onBackgroundVariant,
                        )
                    }
                    TextButton(text = "关闭", onClick = onDismiss)
                }

                Spacer(Modifier.height(12.dp))

                Card(insideMargin = PaddingValues(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier
                                .size(10.dp)
                                .clip(CircleShape)
                                .background(color),
                        )
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text(
                                hookLevelTitle(level, hooks),
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                color = color,
                            )
                            Text(
                                when {
                                    hooks.isEmpty() -> "还没有收到检测数据，请确认模块已注入 system_server。"
                                    else -> "${hooks.count { it.ok }} / ${hooks.size} 项通过 · " +
                                        "最后上报 ${formatHookTime(updatedAt)}"
                                },
                                fontSize = 11.sp,
                                lineHeight = 15.sp,
                                color = MiuixTheme.colorScheme.onBackgroundVariant,
                            )
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))
                if (hooks.isEmpty()) {
                    Text(
                        "暂无锚点明细。模块注入 system_server 后，Hook 状态会随统计数据一起上报。",
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        color = MiuixTheme.colorScheme.onBackgroundVariant,
                    )
                } else {
                    hooks.forEach { status ->
                        HookDetailRow(status)
                        Spacer(Modifier.height(6.dp))
                    }
                }

                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "重新检测会重新读取 system_server 的最新上报。",
                        fontSize = 10.sp,
                        color = MiuixTheme.colorScheme.onBackgroundVariant,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    TextButton(text = "重新检测", onClick = onRefresh)
                }
            }
        }
    }
}

@Composable
private fun HookDetailRow(status: HookStatus) {
    Card(insideMargin = PaddingValues(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (status.ok) "✓" else "✕",
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                color = if (status.ok) hookLevelColor(HookLevel.PASS) else hookLevelColor(HookLevel.FAIL),
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(status.name, fontSize = 13.sp)
                if (status.detail.isNotEmpty()) {
                    Text(
                        status.detail,
                        fontSize = 10.sp,
                        lineHeight = 14.sp,
                        color = MiuixTheme.colorScheme.onBackgroundVariant,
                    )
                }
            }
        }
    }
}

private fun formatHookTime(at: Long): String =
    if (at <= 0) "未知" else hookTimeFormat.format(Date(at))
