package io.github.dawndream0.silent.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.dawndream0.silent.core.AppStat
import io.github.dawndream0.silent.core.BlockEvent
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * The old stats page, now the single configuration surface: compact counters and ranks on top,
 * the switches/actions that used to live on the settings page below.
 */
@Composable
fun ConfigScreen(
    state: UiState,
    vm: MainViewModel,
    onOpenRanking: () -> Unit,
) {
    val context = LocalContext.current
    val stats = state.stats
    val apps = stats?.apps.orEmpty()
    val blockStats = state.policy.blockStatsEnabled
    val wakeRanked = apps
        .filter { it.wakes > 0 }
        .sortedWith(
            compareByDescending<AppStat> { it.wakes }
                .thenByDescending { it.lastAt },
        )
    val blockRanked = if (blockStats) {
        apps
            .filter { blockedOf(it) > 0 }
            .sortedWith(
                compareByDescending<AppStat> { blockedOf(it) }
                    .thenByDescending { it.wakes }
                    .thenByDescending { it.lastAt },
            )
    } else {
        emptyList()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .aspectRatio(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SquareStat(
                        "唤醒锁",
                        if (blockStats) stats?.wakeLocks ?: 0 else null,
                        Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                    )
                    SquareStat(
                        "定时器",
                        if (blockStats) stats?.alarms ?: 0 else null,
                        Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                    )
                }
                Row(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SquareStat(
                        "权限",
                        if (blockStats) stats?.permissions ?: 0 else null,
                        Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                    )
                    SquareStat(
                        "特殊访问",
                        if (blockStats) stats?.appOps ?: 0 else null,
                        Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                    )
                }
            }

            RankingSummaryCard(
                wakeRanked = wakeRanked,
                blockRanked = blockRanked,
                state = state,
                modifier = Modifier
                    .weight(1f)
                    .aspectRatio(1f),
                onClick = onOpenRanking,
            )
        }

        Text(
            "唤醒次数 / 持锁时间来自系统 BatteryStats（按充电周期统计）；拦截次数只有在「拦截记录（测试用）」开启后才累加，关闭时四项显示 —。" +
                "应用列表改为手动刷新，前台打开时唤醒数据每 15 秒更新一次。",
            fontSize = 10.sp,
            color = MiuixTheme.colorScheme.onBackgroundVariant,
            modifier = Modifier.padding(horizontal = 4.dp),
        )

        if (!state.policyReady) {
            StatusCard(
                state.policyError ?: "策略通道尚未连接，下面的开关修改不会生效。",
                ok = false,
            )
        }

        SectionTitle("配置")
        SwitchRow(
            title = "启用 Silent",
            subtitle = "关闭后所有 Hook 直接放行，不修改系统状态。",
            checked = state.policy.enabled,
            enabled = state.connected,
        ) { vm.setGlobalEnabled(it) }

        SwitchRow(
            title = "统计与心跳",
            subtitle = "仅在前台打开或手动刷新时读取系统 BatteryStats 并发布快照，不在后台周期写入。",
            checked = state.policy.statsEnabled,
            enabled = state.connected,
        ) { vm.setStatsEnabled(it) }

        SwitchRow(
            title = "拦截记录（测试用）",
            subtitle = "开启后记录模块拒绝次数与最近拦截，并显示被拒申请的标签；关闭后 Hook 路径不再累加。系统唤醒次数/持锁时间来自 BatteryStats，不受此开关影响；被拒申请本身不会进入 BatteryStats。",
            checked = state.policy.blockStatsEnabled,
            enabled = state.connected,
        ) { vm.setBlockStatsEnabled(it) }

        val configured = state.policy.apps.values.count { it.isConfigured }
        Card(insideMargin = PaddingValues(12.dp)) {
            Column {
                Text("还原全部（已配置 $configured 个实例）", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                Text(
                    "把每个 uid 的权限、AppOps、唤醒锁与闹钟写回默认。权限本身没有改系统，停用模块即恢复；但「忽略」写入的 AppOps 需要在这里清掉。",
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                    color = MiuixTheme.colorScheme.onBackgroundVariant,
                )
                Spacer(Modifier.height(6.dp))
                ActionButton(text = "还原配置", onClick = { vm.restoreAll() })
            }
        }

        Card(insideMargin = PaddingValues(14.dp)) {
            Column {
                Text("热重载", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                Text(
                    "安装新 APK 后，LSPosed 会自动热重载 system_server 中的模块。如果没有自动触发，可手动执行，不需要重启手机。",
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                    color = MiuixTheme.colorScheme.onBackgroundVariant,
                )
                Spacer(Modifier.height(6.dp))
                if (state.hotReloading) {
                    Text("正在热重载…", fontSize = 12.sp)
                } else {
                    ActionButton(
                        text = "热重载",
                        onClick = { vm.hotReloadSystemServer() },
                        enabled = state.connected,
                    )
                }
                val result = state.hotReloadResult
                if (result != null) {
                    Spacer(Modifier.height(4.dp))
                    Text(result, fontSize = 11.sp, color = MiuixTheme.colorScheme.primary)
                }
            }
        }

        Card(insideMargin = PaddingValues(14.dp)) {
            Column {
                Text("统计数据", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                Text(
                    "清空模块拦截计数、最近拦截和事件，并把当前系统 BatteryStats 记为基线；之后唤醒/持锁显示的是重置后的增量，系统原始累计值不会被删除。不会删除任何应用配置。",
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                    color = MiuixTheme.colorScheme.onBackgroundVariant,
                )
                Spacer(Modifier.height(6.dp))
                ActionButton(text = "重置统计", onClick = { vm.resetStats() })
            }
        }

        val crash = state.lastCrash
        if (crash != null) {
            SectionTitle("上次崩溃")
            Card(insideMargin = PaddingValues(14.dp)) {
                Column {
                    Text(
                        crash.lineSequence().take(10).joinToString("\n"),
                        fontSize = 10.sp,
                        lineHeight = 14.sp,
                        color = MiuixTheme.colorScheme.onBackgroundVariant,
                    )
                    Spacer(Modifier.height(6.dp))
                    ActionButton(text = "清除记录", onClick = { vm.clearCrash() })
                }
            }
        }

        SectionTitle("最近事件")
        if (stats == null || !blockStats || stats.events.isEmpty()) {
            Text(
                if (!blockStats) "拦截记录已关闭，开启后这里会显示最近拦截事件" else "暂无事件",
                fontSize = 12.sp,
                color = MiuixTheme.colorScheme.onBackgroundVariant,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        } else {
            stats.events.takeLast(12).reversed().forEach { EventRow(it) }
        }

        Text(
            "Silent ${context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "0.5.2"} · Apache-2.0 · 仅支持 Android 17 / HyperOS 4",
            fontSize = 10.sp,
            color = MiuixTheme.colorScheme.onBackgroundVariant,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}

@Composable
private fun ActionButton(
    text: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
) {
    Button(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        enabled = enabled,
        minHeight = 42.dp,
        cornerRadius = 12.dp,
        colors = ButtonDefaults.buttonColors(
            color = MiuixTheme.colorScheme.primary,
            contentColor = MiuixTheme.colorScheme.onPrimary,
        ),
    ) {
        Text(text, fontSize = 13.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun SquareStat(label: String, value: Long?, modifier: Modifier = Modifier) {
    Card(modifier = modifier, insideMargin = PaddingValues(9.dp)) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.Center,
        ) {
            Text(label, fontSize = 9.sp, color = MiuixTheme.colorScheme.onBackgroundVariant)
            Spacer(Modifier.height(2.dp))
            Text(
                value?.let { formatCount(it) } ?: "—",
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun RankingSummaryCard(
    wakeRanked: List<AppStat>,
    blockRanked: List<AppStat>,
    state: UiState,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Card(onClick = onClick, modifier = modifier, insideMargin = PaddingValues(10.dp)) {
        Column(Modifier.fillMaxSize()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("排行", fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                Text("›", fontSize = 16.sp, color = MiuixTheme.colorScheme.onBackgroundVariant)
            }
            Spacer(Modifier.height(3.dp))
            RankingMiniSection("唤醒", wakeRanked, state) { it.wakes }
            Spacer(Modifier.height(4.dp))
            RankingMiniSection(
                "拦截",
                blockRanked,
                state,
                emptyText = if (state.policy.blockStatsEnabled) "暂无" else "记录已关闭",
            ) { blockedOf(it) }
            Spacer(Modifier.weight(1f))
            Text(
                "查看详细排行 ›",
                fontSize = 9.sp,
                color = MiuixTheme.colorScheme.primary,
            )
        }
    }
}

@Composable
private fun RankingMiniSection(
    title: String,
    ranked: List<AppStat>,
    state: UiState,
    emptyText: String = "暂无",
    valueOf: (AppStat) -> Long,
) {
    Text(title, fontSize = 9.sp, color = MiuixTheme.colorScheme.onBackgroundVariant)
    if (ranked.isEmpty()) {
        Text(emptyText, fontSize = 9.sp, color = MiuixTheme.colorScheme.onBackgroundVariant)
        return
    }
    ranked.take(3).forEachIndexed { index, stat ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "${index + 1}.",
                fontSize = 9.sp,
                color = MiuixTheme.colorScheme.onBackgroundVariant,
            )
            Text(
                appLabel(state, stat),
                fontSize = 9.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 3.dp),
            )
            Text(formatCount(valueOf(stat)), fontSize = 9.sp)
        }
    }
}

internal fun blockedOf(stat: AppStat): Long =
    stat.wakeLocks + stat.alarms + stat.permissions + stat.appOps

internal fun appLabel(state: UiState, stat: AppStat): String =
    state.apps.firstOrNull { it.uid == stat.uid }?.label
        ?: if (stat.uid < 10_000) "系统 UID ${stat.uid}" else stat.pkg

private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

@Composable
private fun EventRow(event: BlockEvent) {
    Card(insideMargin = PaddingValues(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                timeFormat.format(Date(event.at)),
                fontSize = 11.sp,
                color = MiuixTheme.colorScheme.onBackgroundVariant,
            )
            Column(
                Modifier
                    .weight(1f)
                    .padding(start = 12.dp),
            ) {
                Text(event.pkg, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (event.detail.isNotEmpty()) {
                    val prefix = if (event.uid < 10_000) "【系统】" else ""
                    Text(
                        prefix + event.detail,
                        fontSize = 10.sp,
                        lineHeight = 15.sp,
                        color = MiuixTheme.colorScheme.onBackgroundVariant,
                    )
                }
            }
            Badge(
                when (event.kind) {
                    "wl" -> "唤醒锁"
                    "alarm" -> "定时器"
                    "perm" -> "权限"
                    else -> "特殊访问"
                },
            )
        }
    }
}
