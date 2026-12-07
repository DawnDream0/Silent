package io.github.dawndream0.silent.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.dawndream0.silent.core.AppPolicy
import io.github.dawndream0.silent.core.AppStat
import io.github.dawndream0.silent.core.State
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.TabRow
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.theme.MiuixTheme

private val sortOptions = listOf("名称", "唤醒最多", "拦截最多", "最近活跃")

/**
 * One row in the app list. Packages that share one Linux UID are folded into a single group:
 * their wake lock / alarm policy is stored per UID, so showing them as independent rows would
 * repeat the same counters and mislead the user into thinking each package can be controlled
 * separately.
 */
private data class AppGroup(
    val uid: Int,
    val members: List<AppEntry>,
) {
    val shared: Boolean get() = members.size > 1
    val system: Boolean get() = members.any { it.system }
    val primary: AppEntry get() = members.first()
    val sortLabel: String
        get() = if (shared) "uid ${uid.toString().padStart(5, '0')}" else primary.label.lowercase()
}

@Composable
fun AppsScreen(
    state: UiState,
    query: String,
    onQueryChange: (String) -> Unit,
    filter: Int,
    onFilterChange: (Int) -> Unit,
    sort: Int,
    onSortChange: (Int) -> Unit,
    listState: LazyListState,
    onOpen: (uid: Int, pkg: String?) -> Unit,
    onRefresh: () -> Unit,
) {
    val statsByUid = remember(state.stats) {
        state.stats?.apps?.associateBy { it.uid }.orEmpty()
    }
    val activeFilter = filter.coerceIn(0, 2)

    val groups = remember(state.apps) {
        state.apps
            .distinctBy { it.pkg to it.userId }
            .groupBy { it.uid }
            .map { (uid, members) ->
                AppGroup(
                    uid = uid,
                    members = members.sortedWith(
                        compareBy({ !it.system }, { it.label.lowercase() }, { it.pkg }),
                    ),
                )
            }
    }

    val filtered = remember(groups, state.policy, state.stats, query, activeFilter, sort) {
        val base = groups.filter { group ->
            val matchesQuery = query.isBlank() ||
                group.members.any {
                    it.label.contains(query, ignoreCase = true) ||
                        it.pkg.contains(query, ignoreCase = true)
                }
            val matchesFilter = if (query.isNotBlank()) {
                // Search is global: a package name may point at a system collection that lives in
                // another tab, and hiding it here would make the UID look like it disappeared.
                true
            } else {
                when (activeFilter) {
                    1 -> group.system
                    2 -> state.policy.apps[group.uid]?.isConfigured == true
                    else -> !group.system
                }
            }
            matchesQuery && matchesFilter
        }
        when (sort) {
            1 -> base.sortedWith(
                compareByDescending<AppGroup> { statsByUid[it.uid]?.wakes ?: 0L }
                    .thenByDescending { statsByUid[it.uid]?.heldMs ?: 0L }
                    .thenBy { it.sortLabel },
            )
            2 -> base.sortedWith(
                compareByDescending<AppGroup> { blockedOf(statsByUid[it.uid]) }
                    .thenByDescending { statsByUid[it.uid]?.lastAt ?: 0L }
                    .thenBy { it.sortLabel },
            )
            3 -> base.sortedWith(
                compareByDescending<AppGroup> { statsByUid[it.uid]?.lastAt ?: 0L }
                    .thenBy { it.sortLabel },
            )
            else -> base.sortedWith(compareBy({ it.system }, { it.sortLabel }))
        }
    }

    val instanceCount = filtered.sumOf { it.members.size }
    val sharedCount = filtered.count { it.shared }

    Column(Modifier.fillMaxSize()) {
        if (!state.connected) {
            Box(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                StatusCard(
                    "未连接 LSPosed：请确认模块已启用，并在作用域中勾选「系统框架」。",
                    ok = false,
                )
            }
        }

        TextField(
            value = query,
            onValueChange = onQueryChange,
            label = "搜索应用名或包名",
            useLabelAsPlaceholder = true,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
        )

        TabRow(
            tabs = listOf("用户", "系统", "已配置"),
            selectedTabIndex = filter.coerceIn(0, 2),
            onTabSelected = onFilterChange,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 2.dp),
            minWidth = 0.dp,
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "排序",
                fontSize = 11.sp,
                color = MiuixTheme.colorScheme.onBackgroundVariant,
            )
            sortOptions.forEachIndexed { index, label ->
                ChoiceChip(label = label, selected = sort == index) { onSortChange(index) }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "共 $instanceCount 个实例" +
                    if (sharedCount > 0) " · $sharedCount 个共享合集" else "",
                fontSize = 11.sp,
                color = MiuixTheme.colorScheme.onBackgroundVariant,
                modifier = Modifier.weight(1f),
            )
            Text(
                "右侧为唤醒次数 / 累计持锁时间",
                fontSize = 10.sp,
                color = MiuixTheme.colorScheme.onBackgroundVariant,
            )
            Text(
                if (state.loadingApps) "刷新中…" else "刷新",
                fontSize = 11.sp,
                color = MiuixTheme.colorScheme.primary,
                modifier = Modifier
                    .clickable(enabled = !state.loadingApps) { onRefresh() }
                    .padding(start = 12.dp),
            )
        }

        when {
            state.loadingApps -> Text(
                "正在读取应用列表…",
                fontSize = 13.sp,
                color = MiuixTheme.colorScheme.onBackgroundVariant,
                modifier = Modifier.padding(16.dp),
            )
            filtered.isEmpty() -> Text(
                "没有匹配的应用",
                fontSize = 13.sp,
                color = MiuixTheme.colorScheme.onBackgroundVariant,
                modifier = Modifier.padding(16.dp),
            )
            else -> LazyColumn(
                modifier = Modifier.fillMaxSize(),
                state = listState,
                contentPadding = PaddingValues(
                    start = 16.dp,
                    top = 16.dp,
                    end = 16.dp,
                    bottom = 96.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(filtered, key = { it.uid }) { group ->
                    AppGroupRow(
                        group = group,
                        policy = state.policy.apps[group.uid],
                        stat = statsByUid[group.uid],
                        query = query,
                        blockStatsOn = state.policy.blockStatsEnabled,
                    ) {
                        onOpen(group.uid, if (group.shared) null else group.primary.pkg)
                    }
                }
            }
        }
    }
}

private fun blockedOf(stat: AppStat?): Long =
    (stat?.wakeLocks ?: 0) + (stat?.alarms ?: 0) + (stat?.permissions ?: 0) + (stat?.appOps ?: 0)

@Composable
private fun AppGroupRow(
    group: AppGroup,
    policy: AppPolicy?,
    stat: AppStat?,
    query: String,
    blockStatsOn: Boolean,
    onClick: () -> Unit,
) {
    val deniedPermissions = policy?.activePermissions?.count {
        it.value == State.DENY || it.value == State.IGNORE
    } ?: 0
    val deniedOps = policy?.activeAppOps?.count { it.value == State.DENY } ?: 0
    val blocked = if (blockStatsOn) blockedOf(stat) else 0L
    val wakes = stat?.wakes ?: 0L
    val held = stat?.heldMs ?: 0L

    val matched = if (query.isBlank()) {
        emptyList()
    } else {
        group.members.filter {
            it.label.contains(query, ignoreCase = true) ||
                it.pkg.contains(query, ignoreCase = true)
        }
    }
    val title = when {
        !group.shared -> group.primary.label
        group.system || group.uid in 0 until 10_000 -> "UID ${group.uid} · 系统服务合集"
        else -> "UID ${group.uid} · 共享应用合集"
    }
    val systemColor = if (group.uid in 0 until 10_000) Color(0xFFD9534F)
    else MiuixTheme.colorScheme.onBackgroundVariant

    Card(onClick = onClick, insideMargin = PaddingValues(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (group.shared) {
                CollectionAvatar(group.members.size)
            } else {
                AppAvatar(group.primary.label, group.primary.pkg)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        title,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (group.shared) {
                        Spacer(Modifier.width(6.dp))
                        Badge("合集")
                    }
                    if (group.system) {
                        Spacer(Modifier.width(6.dp))
                        Badge("系统", systemColor)
                    }
                    if (!group.shared && group.primary.dual) {
                        Spacer(Modifier.width(6.dp))
                        Badge("分身")
                    }
                }
                Text(
                    if (group.shared && matched.isNotEmpty()) {
                        "命中：${matched.first().label} · ${matched.first().pkg}"
                    } else {
                        group.primary.pkg
                    },
                    fontSize = 11.sp,
                    color = MiuixTheme.colorScheme.onBackgroundVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (group.shared) {
                    Text(
                        if (matched.size > 1) {
                            "合集共 ${group.members.size} 个应用，另有 ${matched.size - 1} 个命中"
                        } else {
                            "包含 ${group.members.size} 个共享 UID 的应用"
                        },
                        fontSize = 10.sp,
                        color = MiuixTheme.colorScheme.onBackgroundVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        "唤醒锁 / 定时器按 UID 统一控制，修改会影响全部成员",
                        fontSize = 10.sp,
                        color = Color(0xFFB06A00),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (policy?.isConfigured == true) {
                    Spacer(Modifier.height(4.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        if (policy.wakeLockBlocked) Badge("锁")
                        if (policy.alarmBlocked) Badge("闹")
                        if (deniedPermissions > 0) Badge("权$deniedPermissions")
                        if (deniedOps > 0) Badge("特$deniedOps")
                    }
                }
            }
            Spacer(Modifier.width(8.dp))
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    formatCount(wakes),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (wakes > 0) MiuixTheme.colorScheme.onBackground
                    else MiuixTheme.colorScheme.onBackgroundVariant,
                )
                Text(
                    when {
                        wakes > 0 -> "次唤醒 · 持锁 ${formatDuration(held)}"
                        blocked > 0 -> "已拦截 ${formatCount(blocked)} 次 · 系统未记录"
                        else -> "未采集到唤醒"
                    },
                    fontSize = 10.sp,
                    color = MiuixTheme.colorScheme.onBackgroundVariant,
                )
                if (blocked > 0) {
                    Spacer(Modifier.height(3.dp))
                    Badge("拦截 ${formatCount(blocked)}", Color(0xFFD9534F))
                }
            }
        }
    }
}
