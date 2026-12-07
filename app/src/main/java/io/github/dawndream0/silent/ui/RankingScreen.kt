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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.dawndream0.silent.core.AppStat
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.TabRow
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun RankingScreen(state: UiState) {
    var mode by rememberSaveable { mutableIntStateOf(0) }
    val apps = state.stats?.apps.orEmpty()
    val wakeRanked = apps
        .filter { it.wakes > 0 }
        .sortedWith(
            compareByDescending<AppStat> { it.wakes }
                .thenByDescending { it.lastAt },
        )
    val blockRanked = if (state.policy.blockStatsEnabled) {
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
    val ranked = if (mode == 0) wakeRanked else blockRanked
    val max = (ranked.maxOfOrNull { metricOf(it, mode) } ?: 0L).coerceAtLeast(1L)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        TabRow(
            tabs = listOf("唤醒排行", "拦截排行"),
            selectedTabIndex = mode,
            onTabSelected = { mode = it },
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            if (mode == 0) {
                "按采集到的唤醒次数排序，包含未配置拦截但仍在申请唤醒锁的应用。"
            } else {
                "只统计已经实际触发过拦截的应用；未配置的应用不会出现在这里。"
            },
            fontSize = 11.sp,
            lineHeight = 16.sp,
            color = MiuixTheme.colorScheme.onBackgroundVariant,
            modifier = Modifier.padding(horizontal = 4.dp),
        )

        if (ranked.isEmpty()) {
            Card(insideMargin = PaddingValues(16.dp)) {
                Column {
                    Text("还没有可排行的应用", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        if (mode == 0) {
                            "模块正在等待应用申请唤醒锁。"
                        } else if (!state.policy.blockStatsEnabled) {
                            "「拦截记录（测试用）」当前关闭；开启后重现一次，才能看到模块侧拦截排行。"
                        } else {
                            "在「应用」里给某个应用打开唤醒锁、定时器或权限拦截后，这里才会出现它。"
                        },
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                        color = MiuixTheme.colorScheme.onBackgroundVariant,
                    )
                }
            }
        } else {
            ranked.forEachIndexed { index, stat ->
                RankingRow(
                    rank = index + 1,
                    stat = stat,
                    state = state,
                    mode = mode,
                    max = max,
                )
            }
        }
    }
}

private fun metricOf(stat: AppStat, mode: Int): Long =
    if (mode == 0) stat.wakes else blockedOf(stat)

@Composable
private fun RankingRow(
    rank: Int,
    stat: AppStat,
    state: UiState,
    mode: Int,
    max: Long,
) {
    val value = metricOf(stat, mode)
    val fraction = (value.toFloat() / max.toFloat()).coerceIn(0.02f, 1f)
    val entry = state.apps.firstOrNull { it.uid == stat.uid }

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
                        appLabel(state, stat),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (entry?.dual == true) {
                        Spacer(Modifier.width(5.dp))
                        Badge("分身")
                    }
                    if (stat.uid < 10_000) {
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
                            .background(if (value > 0) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.surfaceContainerHigh),
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    if (mode == 0) {
                        "持锁 ${formatDuration(stat.heldMs)} · 拦截 ${formatCount(blockedOf(stat))} 次"
                    } else {
                        "锁 ${stat.wakeLocks} · 闹 ${stat.alarms} · 权 ${stat.permissions} · 特 ${stat.appOps}"
                    },
                    fontSize = 10.sp,
                    color = MiuixTheme.colorScheme.onBackgroundVariant,
                )
            }
            Spacer(Modifier.width(10.dp))
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    formatCount(value),
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (mode == 1 && value > 0) Color(0xFFD9534F) else MiuixTheme.colorScheme.onBackground,
                )
                Text(
                    if (mode == 0) "次唤醒" else "次拦截",
                    fontSize = 10.sp,
                    color = MiuixTheme.colorScheme.onBackgroundVariant,
                )
            }
        }
    }
}
