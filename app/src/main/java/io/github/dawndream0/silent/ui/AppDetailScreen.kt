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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.dawndream0.silent.core.AlarmTag
import io.github.dawndream0.silent.core.ItemStat
import io.github.dawndream0.silent.core.State
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun AppDetailScreen(state: UiState, vm: MainViewModel, uid: Int) {
    val app = state.apps.firstOrNull { it.uid == uid }
    val policy = state.policy.apps[uid]
    val detail = state.detail?.takeIf { it.uid == uid }
    val stat = state.stats?.apps?.firstOrNull { it.uid == uid }
    val systemUid = uid in 0 until 10_000
    val coreSystemUid = uid in 0 until 1_000

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Card(insideMargin = PaddingValues(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AppAvatar(app?.label ?: (detail?.pkg ?: ""), app?.pkg ?: "", size = 52.dp)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            app?.label ?: detail?.pkg ?: "未知应用",
                            fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f),
                        )
                        if (app?.dual == true) {
                            Spacer(Modifier.width(6.dp))
                            Badge("分身")
                        }
                        if (app?.system == true || systemUid) {
                            Spacer(Modifier.width(6.dp))
                            Badge(
                                "系统",
                                if (coreSystemUid) Color(0xFFD9534F)
                                else MiuixTheme.colorScheme.onBackgroundVariant,
                            )
                        }
                    }
                    Text(
                        app?.pkg ?: detail?.pkg ?: "",
                        fontSize = 12.sp,
                        color = MiuixTheme.colorScheme.onBackgroundVariant,
                    )
                    Text(
                        "UID $uid" + if (app != null && app.version.isNotEmpty()) " · ${app.version}" else "",
                        fontSize = 11.sp,
                        color = MiuixTheme.colorScheme.onBackgroundVariant,
                    )
                }
            }
        }

        if (systemUid) {
            StatusCard(
                "这是系统 UID（${app?.pkg ?: "系统服务"}）。为避免影响系统稳定性：" +
                    "这里只开放唤醒锁/定时器的按标签拦截，不提供「拦截全部」，也不修改权限与 AppOps。" +
                    "带「【系统】」前缀的项请逐项确认后再开启。",
                ok = false,
            )
        } else if (app?.system == true) {
            StatusCard(
                "这是系统应用。修改它的权限或唤醒行为可能影响系统稳定性，请只在明确知道后果时操作。",
                ok = false,
            )
        }
        if (app?.dual == true) {
            StatusCard(
                "这是分身实例：策略按 UID 独立保存，不会影响主应用。",
                ok = true,
            )
        }
        if (!state.policyReady) {
            StatusCard(
                state.policyError ?: "策略通道尚未连接，下面的修改不会生效。请确认 LSPosed 中模块已启用并在作用域勾选「系统框架」。",
                ok = false,
            )
        }

        // -------------------------------------------------------------------------------------
        // 本应用统计
        // -------------------------------------------------------------------------------------
        SectionTitle("本应用统计")
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SmallStat("唤醒次数", formatCount(stat?.wakes ?: 0), Modifier.weight(1f))
            SmallStat("累计持锁", formatDuration(stat?.heldMs ?: 0), Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SmallStat("拦截总计", formatCount(blockedTotal(stat)), Modifier.weight(1f))
            SmallStat("最近活跃", lastActive(stat?.lastAt ?: 0), Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SmallStat("唤醒锁 · 定时器", "${stat?.wakeLocks ?: 0} · ${stat?.alarms ?: 0}", Modifier.weight(1f))
            SmallStat("权限 · 特殊访问", "${stat?.permissions ?: 0} · ${stat?.appOps ?: 0}", Modifier.weight(1f))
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

        // -------------------------------------------------------------------------------------
        // 唤醒锁
        // -------------------------------------------------------------------------------------
        SectionTitle("唤醒锁")
        if (!systemUid) {
            SwitchRow(
                title = "拦截全部唤醒锁",
                subtitle = "阻止该实例在 PowerManagerService 中获取任何 WakeLock。",
                checked = policy?.wakeLockBlocked == true,
                enabled = state.connected,
            ) { vm.setWakeLock(uid, app?.pkg ?: "", it) }
        } else {
            Text(
                "系统 UID 不提供「拦截全部」，避免一次关闭该 UID 下所有系统服务的锁；请只打开下方明确标记的标签。",
                fontSize = 11.sp,
                lineHeight = 16.sp,
                color = MiuixTheme.colorScheme.onBackgroundVariant,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }

        ItemListCard(
            title = if (systemUid) "按标签拦截（系统项已标记）" else "按标签拦截",
            items = mergeItemStats(
                stat?.wakeLockTags ?: emptyList(),
                policy?.wakeLockTags ?: emptySet(),
            ),
            coveredByAll = !systemUid && policy?.wakeLockBlocked == true,
            blockedNames = policy?.wakeLockTags ?: emptySet(),
            onToggle = { tag, on -> vm.setWakeLockTag(uid, app?.pkg ?: "", tag, on) },
            labelOf = { tag -> if (systemUid) "【系统】$tag" else tag },
            enabled = state.connected,
            emptyHint = if (systemUid) {
                "尚未采集到系统唤醒锁。模块注入 system_server 后，该 UID 的每次申请都会出现在这里。"
            } else {
                "尚未采集到唤醒锁。模块注入 system_server 后，实例每申请一次锁就会出现在这里。"
            },
        )

        // -------------------------------------------------------------------------------------
        // 定时器
        // -------------------------------------------------------------------------------------
        SectionTitle("定时任务")
        if (!systemUid) {
            SwitchRow(
                title = "拦截全部定时任务",
                subtitle = "阻止 AlarmManager 排程，并在投递前丢弃已排程闹钟。",
                checked = policy?.alarmBlocked == true,
                enabled = state.connected,
            ) { vm.setAlarm(uid, app?.pkg ?: "", it) }
        } else {
            Text(
                "系统 UID 不提供「拦截全部」，避免一次关闭该 UID 下所有系统闹钟；请只打开下方明确标记的分组。",
                fontSize = 11.sp,
                lineHeight = 16.sp,
                color = MiuixTheme.colorScheme.onBackgroundVariant,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }

        ItemListCard(
            title = if (systemUid) "按闹钟分组拦截（系统项已标记）" else "按闹钟分组拦截",
            items = mergeItemStats(
                stat?.alarmTags ?: emptyList(),
                policy?.alarmTags ?: emptySet(),
            ),
            blockedNames = policy?.alarmTags ?: emptySet(),
            coveredByAll = !systemUid && policy?.alarmBlocked == true,
            onToggle = { key, on -> vm.setAlarmTag(uid, app?.pkg ?: "", key, on) },
            labelOf = { key ->
                val label = AlarmTag.label(key)
                if (systemUid) "【系统】$label" else label
            },
            enabled = state.connected,
            emptyHint = if (systemUid) {
                "尚未采集到系统闹钟。分组依据是闹钟类型 + statsTag。"
            } else {
                "尚未采集到闹钟。分组依据是闹钟类型 + statsTag。"
            },
        )

        // -------------------------------------------------------------------------------------
        // 权限
        // -------------------------------------------------------------------------------------
        if (!systemUid) {
            SectionTitle("权限（该应用申请的全部权限）")
            Text(
            "权限完全在模块层处理，不调用系统 grant / revoke，因此任何保护级别的权限都能生效，也不会因为撤销权限杀掉应用。" +
                "点任意一行展开选项：「允许」强制返回已授予；「拒绝」强制返回拒绝；「忽略」只对存在 AppOps 映射的权限出现，" +
                "模块层直接拒绝权限检查，同时把 AppOps 置为忽略，避免 HyperOS 上 AppOps 未兜住时变成实际放行；「默认」交还给系统。注意：INTERNET、WAKE_LOCK 这类普通权限系统不在运行时检查，" +
                "选「拒绝」不会影响实际联网或持锁，需要配合对应的功能开关。",
            fontSize = 11.sp,
            lineHeight = 16.sp,
            color = MiuixTheme.colorScheme.onBackgroundVariant,
        )

        when {
            detail == null -> Text(
                "正在读取权限…",
                fontSize = 13.sp,
                color = MiuixTheme.colorScheme.onBackgroundVariant,
            )
            detail.loadError != null -> Text(
                "读取失败：${detail.loadError}",
                fontSize = 13.sp,
                color = MiuixTheme.colorScheme.onBackgroundVariant,
            )
            detail.permissions.isEmpty() -> Text(
                "该应用没有在清单里申请任何权限。",
                fontSize = 13.sp,
                color = MiuixTheme.colorScheme.onBackgroundVariant,
            )
            else -> {
                val dangerous = detail.permissions.count { it.dangerous }
                Text(
                    "共 ${detail.permissions.size} 项，其中危险权限 $dangerous 项。" +
                        if (app?.dual == true) "分身实例的授予状态由系统侧每分钟同步一次。" else "",
                    fontSize = 11.sp,
                    color = MiuixTheme.colorScheme.onBackgroundVariant,
                )
                detail.permissions.groupBy { it.group }.forEach { (group, list) ->
                    Text(
                        "$group · ${list.size}",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = MiuixTheme.colorScheme.onBackgroundVariant,
                        modifier = Modifier.padding(start = 4.dp, top = 6.dp),
                    )
                    list.forEach { permission ->
                        PermissionRow(
                            uid = uid,
                            pkg = app?.pkg ?: detail.pkg,
                            permission = permission,
                            current = state.policy.apps[uid]?.permissions?.get(permission.permission)
                                ?: State.DEFAULT,
                            vm = vm,
                            connected = state.connected,
                        )
                    }
                }
            }
        }

        // -------------------------------------------------------------------------------------
        // AppOps
        // -------------------------------------------------------------------------------------
        SectionTitle("特殊访问（AppOps）")
        Text(
            "这些能力由 AppOpsManager 控制。「忽略」= MODE_IGNORED，能力调用会被静默丢弃。",
            fontSize = 11.sp,
            lineHeight = 16.sp,
            color = MiuixTheme.colorScheme.onBackgroundVariant,
        )
        detail?.ops?.forEach { op ->
            ChoiceRow(
                title = op.label,
                subtitle = op.description,
                current = vm.appOpState(uid, op.op),
                choices = listOf(
                    Choice(State.DEFAULT, "默认"),
                    Choice(State.ALLOW, "允许"),
                    Choice(State.DENY, "忽略"),
                ),
                enabled = state.connected,
            ) { vm.setAppOp(uid, app?.pkg ?: detail.pkg, op.op, it) }
        }
        }

        SectionTitle("恢复")
        Card(
            onClick = { vm.restoreApp(uid, app?.pkg ?: detail?.pkg ?: "") },
            insideMargin = PaddingValues(16.dp),
        ) {
            Column {
                Text("恢复该应用全部设置", fontSize = 14.sp, color = Color(0xFFD9534F))
                Text(
                    "把该实例的权限标记、AppOps、唤醒锁与闹钟规则全部还原为系统默认。",
                    fontSize = 11.sp,
                    color = MiuixTheme.colorScheme.onBackgroundVariant,
                )
            }
        }
    }
}

@Composable
private fun PermissionRow(
    uid: Int,
    pkg: String,
    permission: DetailPermission,
    current: Int,
    vm: MainViewModel,
    connected: Boolean,
) {
    val state = current
    val choices = buildList {
        add(Choice(State.DEFAULT, "默认"))
        add(Choice(State.ALLOW, "允许"))
        if (permission.op != null) add(Choice(State.IGNORE, "忽略"))
        add(Choice(State.DENY, "拒绝"))
    }
    val warning = when (state) {
        State.DENY -> "由模块在 framework 权限检查处返回拒绝，不改系统授权、不杀进程。"
        State.ALLOW -> "由模块强制返回已授予，系统里是否授予不影响结果。"
        State.IGNORE -> "模块层直接拒绝权限检查，同时将对应 AppOps 置为忽略；能力不会被放行。"
        else -> null
    }

    ChoiceRow(
        title = permission.label,
        subtitle = permission.kindText +
            when (permission.granted) {
                true -> " · 系统已授予"
                false -> " · 系统未授予"
                null -> if ((permission.protection and 0xF) == 0) " · 普通权限，安装时授予"
                else " · 授予状态未知"
            },
        current = state,
        choices = choices,
        enabled = connected,
        warning = warning,
    ) { vm.setPermission(uid, pkg, permission.permission, it) }
}

@Composable
private fun SmallStat(label: String, value: String, modifier: Modifier = Modifier) {
    Card(modifier = modifier, insideMargin = PaddingValues(12.dp)) {
        Column {
            Text(label, fontSize = 10.sp, color = MiuixTheme.colorScheme.onBackgroundVariant)
            Spacer(Modifier.height(3.dp))
            Text(
                value,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private fun blockedTotal(stat: io.github.dawndream0.silent.core.AppStat?): Long =
    (stat?.wakeLocks ?: 0) + (stat?.alarms ?: 0) + (stat?.permissions ?: 0) + (stat?.appOps ?: 0)

/**
 * Observed tags can disappear from the snapshot after a stats reset or a module reload, while
 * the per-tag policy is still stored. Keep configured tags visible with zero counters so a switch
 * can be turned off even when the app has not produced new traffic yet.
 */
private fun mergeItemStats(observed: List<ItemStat>, configured: Set<String>): List<ItemStat> {
    if (configured.isEmpty()) return observed
    val seen = observed.mapTo(HashSet()) { it.name }
    val missing = configured
        .filterNot { it in seen }
        .sorted()
        .map { ItemStat(it) }
    return observed + missing
}

private fun lastActive(at: Long): String {
    if (at <= 0) return "无"
    val age = (System.currentTimeMillis() - at).coerceAtLeast(0)
    return when {
        age < 60_000 -> "刚刚"
        age < 3_600_000 -> "${age / 60_000} 分钟前"
        age < 86_400_000 -> "${age / 3_600_000} 小时前"
        else -> "${age / 86_400_000} 天前"
    }
}

@Composable
private fun ItemListCard(
    title: String,
    items: List<ItemStat>,
    /** Passed as a value so a toggle recomposes the switches; a lambda reading the view model
     *  directly stays "equal" for Compose and the row never refreshes until the page is reopened. */
    blockedNames: Set<String>,
    coveredByAll: Boolean,
    onToggle: (String, Boolean) -> Unit,
    labelOf: (String) -> String,
    enabled: Boolean,
    emptyHint: String,
) {
    Card(insideMargin = PaddingValues(14.dp)) {
        Column {
            Text(title, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(4.dp))
            if (items.isEmpty()) {
                Text(
                    emptyHint,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    color = MiuixTheme.colorScheme.onBackgroundVariant,
                )
                return@Column
            }
            Text(
                if (coveredByAll) "「拦截全部」已开启，下面的单独开关此时不起作用。"
                else "关闭某一项即只拦这一类，其余照常放行。",
                fontSize = 11.sp,
                color = MiuixTheme.colorScheme.onBackgroundVariant,
                lineHeight = 15.sp,
            )
            Spacer(Modifier.height(6.dp))
            items.forEachIndexed { index, item ->
                if (index > 0) Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            labelOf(item.name),
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                        )
                        Text(
                            "累计 ${item.count} 次" +
                                if (item.blocked > 0) " · 已拦截 ${item.blocked} 次" else "",
                            fontSize = 11.sp,
                            color = MiuixTheme.colorScheme.onBackgroundVariant,
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Switch(
                        checked = item.name in blockedNames,
                        onCheckedChange = { onToggle(item.name, it) },
                        enabled = enabled,
                    )
                }
            }
        }
    }
}
