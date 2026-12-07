package io.github.dawndream0.silent.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.dawndream0.silent.core.AlarmTag
import io.github.dawndream0.silent.core.SystemRisk
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * Detail page for packages that share one Linux UID. All wake lock and alarm policy is keyed by
 * UID, so this page controls the shared bucket once instead of showing the same switches on every
 * member's page.
 */
@Composable
fun SharedUidDetailScreen(state: UiState, vm: MainViewModel, uid: Int) {
    val members = remember(state.apps, uid) {
        state.apps
            .filter { it.uid == uid }
            .sortedWith(compareBy({ !it.system }, { it.label.lowercase() }, { it.pkg }))
    }
    val primary = members.firstOrNull()
    val policy = state.policy.apps[uid]
    val stat = state.stats?.apps?.firstOrNull { it.uid == uid }
    val systemUid = uid in 0 until 10_000

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Card(insideMargin = PaddingValues(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CollectionAvatar(members.size.coerceAtLeast(1), size = 52.dp)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "共享 UID $uid",
                            fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f),
                        )
                        if (systemUid) {
                            Spacer(Modifier.width(6.dp))
                            Badge("系统", Color(0xFFD9534F))
                        }
                        Spacer(Modifier.width(6.dp))
                        Badge("合集")
                    }
                    Text(
                        "${members.size} 个应用共享同一个 Linux UID",
                        fontSize = 12.sp,
                        color = MiuixTheme.colorScheme.onBackgroundVariant,
                    )
                    Text(
                        "唤醒锁 / 定时器按 UID 统一保存与拦截",
                        fontSize = 11.sp,
                        color = MiuixTheme.colorScheme.onBackgroundVariant,
                    )
                }
            }
        }

        if (systemUid) {
            DangerNotice(
                title = "不要把它当成单个应用来操作",
                text = "UID $uid 通常由 system_server 和多个平台系统服务共享。" +
                    "唤醒锁与定时器策略只按 UID + 标签保存，不记录包名；" +
                    "在这里关闭一个标签，所有以 UID $uid 运行并申请同名标签的进程都会被拦截，" +
                    "而不只是你在搜索里看到的那个应用。\n\n" +
                    "NetworkStats、DozeHost、SyncLoopWakeLock、*alarm*、*job*、" +
                    "NotificationManagerService 等属于系统核心路径，拦截后可能导致通知、同步、" +
                    "息屏、任务调度异常，严重时系统服务崩溃或无法正常启动。\n\n" +
                    "模块不会自动拦截任何系统锁；下面只显示你主动开启的规则。只在你确认某个标签可以安全丢弃时开启。",
            )
        } else {
            StatusCard(
                "这些应用共享 UID $uid。唤醒锁与定时器策略按 UID 保存，" +
                    "本页的任何修改都会影响全部成员，而不是只影响某一个应用。",
                ok = false,
            )
        }

        if (!state.policyReady) {
            StatusCard(
                state.policyError ?: "策略通道尚未连接，下面的修改不会生效。请确认 LSPosed 中模块已启用并在作用域勾选「系统框架」。",
                ok = false,
            )
        }

        SectionTitle("合集成员")
        Card(insideMargin = PaddingValues(14.dp)) {
            Column {
                Text(
                    "列表里不再把这些包拆成多行，避免重复显示同一份 UID 统计。",
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    color = MiuixTheme.colorScheme.onBackgroundVariant,
                )
                Spacer(Modifier.height(6.dp))
                members.forEachIndexed { index, app ->
                    if (index > 0) Spacer(Modifier.height(6.dp))
                    MemberRow(app)
                }
            }
        }

        SectionTitle("合集统计（按 UID 汇总）")
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SmallStat("系统唤醒次数", formatCount(stat?.wakes ?: 0), Modifier.weight(1f))
            SmallStat("系统持锁时间", formatDuration(stat?.heldMs ?: 0), Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SmallStat("模块拦截总计", formatCount(blockedTotal(stat)), Modifier.weight(1f))
            SmallStat("最近拦截", lastActive(stat?.lastAt ?: 0), Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SmallStat("唤醒锁 · 定时器拦截", "${stat?.wakeLocks ?: 0} · ${stat?.alarms ?: 0}", Modifier.weight(1f))
            SmallStat("权限 · 特殊访问拦截", "${stat?.permissions ?: 0} · ${stat?.appOps ?: 0}", Modifier.weight(1f))
        }

        val events = vm.eventsFor(uid)
        if (events.isNotEmpty()) {
            Card(insideMargin = PaddingValues(14.dp)) {
                Column {
                    Text("最近拦截", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(6.dp))
                    events.take(6).forEach { event ->
                        val systemPrefix = if (systemUid) "【系统】" else ""
                        Text(
                            when (event.kind) {
                                "wl" -> "唤醒锁 · $systemPrefix${event.detail}"
                                "alarm" -> "定时器 · $systemPrefix${AlarmTag.label(event.detail)}"
                                "perm" -> "权限 · ${event.detail}"
                                else -> "特殊访问 · ${event.detail}"
                            },
                            fontSize = 11.sp,
                            lineHeight = 16.sp,
                            color = MiuixTheme.colorScheme.onBackgroundVariant,
                        )
                    }
                }
            }
        }

        SectionTitle("唤醒锁")
        Text(
            if (systemUid) {
                "系统共享 UID 不提供「拦截全部」，避免一次关闭全部系统服务的锁；" +
                    "下面按标签逐项控制，每次开启都会再次确认。"
            } else {
                "共享 UID 不提供「拦截全部」；下面按标签逐项控制，修改会影响全部成员。"
            },
            fontSize = 11.sp,
            lineHeight = 16.sp,
            color = MiuixTheme.colorScheme.onBackgroundVariant,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
        ItemListCard(
            title = if (systemUid) "按标签拦截（系统项已标记）" else "按标签拦截",
            items = mergeItemStats(
                stat?.wakeLockTags ?: emptyList(),
                policy?.wakeLockTags ?: emptySet(),
            ),
            coveredByAll = false,
            blockedNames = policy?.wakeLockTags ?: emptySet(),
            onToggle = { tag, on -> vm.setWakeLockTag(uid, primary?.pkg ?: "", tag, on) },
            labelOf = { tag -> if (systemUid) "【系统】$tag" else tag },
            enabled = state.connected,
            showBlocked = state.policy.blockStatsEnabled,
            emptyHint = "尚未采集到唤醒锁。模块注入 system_server 后，该 UID 的每次申请都会出现在这里。",
            dangerTitle = "确认拦截系统唤醒锁？",
            dangerConfirm = if (systemUid) {
                { tag -> systemWakeLockWarning(uid, tag) }
            } else {
                null
            },
            protected = if (systemUid) {
                { tag -> SystemRisk.isCriticalWakeLock(tag) }
            } else {
                null
            },
        )

        SectionTitle("定时任务")
        Text(
            if (systemUid) {
                "系统共享 UID 不提供「拦截全部」；下面按闹钟分组逐项控制，每次开启都会再次确认。"
            } else {
                "共享 UID 不提供「拦截全部」；下面按闹钟分组逐项控制，修改会影响全部成员。"
            },
            fontSize = 11.sp,
            lineHeight = 16.sp,
            color = MiuixTheme.colorScheme.onBackgroundVariant,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
        ItemListCard(
            title = if (systemUid) "按闹钟分组拦截（系统项已标记）" else "按闹钟分组拦截",
            items = mergeItemStats(
                stat?.alarmTags ?: emptyList(),
                policy?.alarmTags ?: emptySet(),
            ),
            coveredByAll = false,
            blockedNames = policy?.alarmTags ?: emptySet(),
            onToggle = { key, on -> vm.setAlarmTag(uid, primary?.pkg ?: "", key, on) },
            labelOf = { key ->
                val label = AlarmTag.label(key)
                if (systemUid) "【系统】$label" else label
            },
            enabled = state.connected,
            showBlocked = state.policy.blockStatsEnabled,
            emptyHint = "尚未采集到系统闹钟。分组依据是闹钟类型 + statsTag。",
            dangerTitle = "确认拦截系统定时器？",
            dangerConfirm = if (systemUid) {
                { key -> systemAlarmWarning(uid, key) }
            } else {
                null
            },
            protected = if (systemUid) {
                { key -> SystemRisk.isCriticalAlarmKey(key) }
            } else {
                null
            },
        )

        SectionTitle("恢复")
        Card(
            onClick = { vm.restoreApp(uid, primary?.pkg ?: "") },
            insideMargin = PaddingValues(16.dp),
        ) {
            Column {
                Text("恢复该 UID 全部设置", fontSize = 14.sp, color = Color(0xFFD9534F))
                Text(
                    "把该 UID 的权限标记、AppOps、唤醒锁与闹钟规则全部还原为系统默认，" +
                        "会影响合集内的全部成员。",
                    fontSize = 11.sp,
                    color = MiuixTheme.colorScheme.onBackgroundVariant,
                )
            }
        }
    }
}

@Composable
private fun MemberRow(app: AppEntry) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppAvatar(app.label, app.pkg, size = 32.dp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                app.label,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                app.pkg,
                fontSize = 10.sp,
                color = MiuixTheme.colorScheme.onBackgroundVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (app.system) {
            Spacer(Modifier.width(6.dp))
            Badge(
                "系统",
                if (app.uid in 0 until 10_000) Color(0xFFD9534F)
                else MiuixTheme.colorScheme.onBackgroundVariant,
            )
        }
    }
}
