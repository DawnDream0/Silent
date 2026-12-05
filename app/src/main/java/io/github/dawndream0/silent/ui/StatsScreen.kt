package io.github.dawndream0.silent.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.dawndream0.silent.core.AppStat
import io.github.dawndream0.silent.core.BlockEvent
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun StatsScreen(state: UiState) {
    val stats = state.stats
    val heartbeatAge = if (state.heartbeat > 0) {
        (System.currentTimeMillis() - state.heartbeat) / 1000
    } else {
        Long.MAX_VALUE
    }
    val alive = heartbeatAge in 0..30

    val ranked = stats?.apps
        ?.filter { state.policy.apps[it.uid]?.isConfigured == true }
        ?.sortedWith(
            compareByDescending<AppStat> { blockedOf(it) }
                .thenByDescending { it.wakes }
                .thenByDescending { it.lastAt },
        )
        .orEmpty()
    val maxBlocked = (ranked.maxOfOrNull { blockedOf(it) } ?: 0L).coerceAtLeast(1L)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StatTile("唤醒锁拦截", stats?.wakeLocks ?: 0, Modifier.weight(1f))
            StatTile("定时器拦截", stats?.alarms ?: 0, Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StatTile("权限拦截", stats?.permissions ?: 0, Modifier.weight(1f))
            StatTile("特殊访问拦截", stats?.appOps ?: 0, Modifier.weight(1f))
        }
        Text(
            "唤醒锁 / 定时器计数会在结束充电或开机后清零，已采集的标签记录保留。",
            fontSize = 10.sp,
            color = MiuixTheme.colorScheme.onBackgroundVariant,
            modifier = Modifier.padding(horizontal = 4.dp),
        )

        Card(insideMargin = PaddingValues(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(if (alive) Color(0xFF10B981) else Color(0xFFEF4444)),
                )
                Spacer(Modifier.width(8.dp))
                Column {
                    Text("system_server 心跳", fontSize = 13.sp)
                    Text(
                        when {
                            state.heartbeat == 0L -> "尚未收到心跳：模块未激活或未勾选「系统框架」作用域"
                            alive -> "在线 · ${heartbeatAge} 秒前上报"
                            else -> "离线 · 最后上报 ${formatAge(heartbeatAge)}前"
                        },
                        fontSize = 11.sp,
                        color = MiuixTheme.colorScheme.onBackgroundVariant,
                    )
                }
            }
        }

        SectionTitle("拦截排行")
        Text(
            "只统计已配置过规则的应用，按拦截总量排序。右侧进度条是该应用占榜首的比例。",
            fontSize = 11.sp,
            lineHeight = 15.sp,
            color = MiuixTheme.colorScheme.onBackgroundVariant,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
        if (ranked.isEmpty()) {
            Card(insideMargin = PaddingValues(16.dp)) {
                Column {
                    Text("还没有可排行的应用", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "在「应用」里给某个应用打开唤醒锁、定时器或权限拦截后，这里才会出现它。未配置的应用即使有唤醒也不会入榜。",
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                        color = MiuixTheme.colorScheme.onBackgroundVariant,
                    )
                }
            }
        } else {
            ranked.take(12).forEachIndexed { index, stat ->
                RankRow(
                    rank = index + 1,
                    stat = stat,
                    label = state.apps.firstOrNull { it.uid == stat.uid }?.label
                        ?: if (stat.uid < 10_000) "系统 UID ${stat.uid}" else stat.pkg,
                    dual = state.apps.firstOrNull { it.uid == stat.uid }?.dual == true,
                    system = stat.uid < 10_000,
                    max = maxBlocked,
                )
            }
        }

        SectionTitle("最近事件")
        if (stats == null || stats.events.isEmpty()) {
            Text(
                "暂无事件",
                fontSize = 12.sp,
                color = MiuixTheme.colorScheme.onBackgroundVariant,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        } else {
            stats.events.takeLast(12).reversed().forEach { EventRow(it) }
        }
    }
}

private fun blockedOf(stat: AppStat): Long =
    stat.wakeLocks + stat.alarms + stat.permissions + stat.appOps

private fun formatAge(seconds: Long): String = when {
    seconds == Long.MAX_VALUE -> ""
    seconds < 3600 -> "${seconds / 60} 分钟"
    else -> "${seconds / 3600} 小时"
}

@Composable
private fun RankRow(
    rank: Int,
    stat: AppStat,
    label: String,
    dual: Boolean,
    system: Boolean,
    max: Long,
) {
    val blocked = blockedOf(stat)
    val fraction = (blocked.toFloat() / max.toFloat()).coerceIn(0.02f, 1f)

    Card(insideMargin = PaddingValues(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(
                        if (rank <= 3) MiuixTheme.colorScheme.primary
                        else MiuixTheme.colorScheme.surfaceContainerHigh,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    rank.toString(),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (rank <= 3) MiuixTheme.colorScheme.onPrimary
                    else MiuixTheme.colorScheme.onBackgroundVariant,
                )
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        label,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (dual) {
                        Spacer(Modifier.width(5.dp))
                        Badge("分身")
                    }
                    if (system) {
                        Spacer(Modifier.width(5.dp))
                        Badge("系统")
                    }
                }
                Spacer(Modifier.height(5.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(MiuixTheme.colorScheme.surfaceContainerHigh),
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth(fraction)
                            .height(4.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(
                                if (blocked > 0) MiuixTheme.colorScheme.primary
                                else MiuixTheme.colorScheme.surfaceContainerHigh,
                            ),
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    if (blocked > 0) {
                        "锁 ${stat.wakeLocks} · 闹 ${stat.alarms} · 权 ${stat.permissions} · 特 ${stat.appOps}"
                    } else {
                        "已配置，尚未触发拦截"
                    },
                    fontSize = 10.sp,
                    color = MiuixTheme.colorScheme.onBackgroundVariant,
                )
            }
            Spacer(Modifier.width(10.dp))
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    formatCount(blocked),
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (blocked > 0) Color(0xFFD9534F)
                    else MiuixTheme.colorScheme.onBackgroundVariant,
                )
                Text("次拦截", fontSize = 10.sp, color = MiuixTheme.colorScheme.onBackgroundVariant)
                Spacer(Modifier.height(2.dp))
                Text(
                    "唤醒 ${formatCount(stat.wakes)}",
                    fontSize = 10.sp,
                    color = MiuixTheme.colorScheme.onBackgroundVariant,
                )
            }
        }
    }
}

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
                        color = MiuixTheme.colorScheme.onBackgroundVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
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
