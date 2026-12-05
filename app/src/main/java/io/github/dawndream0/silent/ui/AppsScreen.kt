package io.github.dawndream0.silent.ui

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
    onOpen: (AppEntry) -> Unit,
) {
    val statsByUid = remember(state.stats) {
        state.stats?.apps?.associateBy { it.uid }.orEmpty()
    }
    val activeFilter = filter.coerceIn(0, 2)

    val filtered = remember(state.apps, state.policy, state.stats, query, activeFilter, sort) {
        val base = state.apps.distinctBy { it.pkg to it.userId }.filter { app ->
            val matchesQuery = query.isBlank() ||
                app.label.contains(query, ignoreCase = true) ||
                app.pkg.contains(query, ignoreCase = true)
            val matchesFilter = when (activeFilter) {
                1 -> app.system
                2 -> state.policy.apps[app.uid]?.isConfigured == true
                else -> !app.system
            }
            matchesQuery && matchesFilter
        }
        when (sort) {
            1 -> base.sortedWith(
                compareByDescending<AppEntry> { statsByUid[it.uid]?.wakes ?: 0L }
                    .thenByDescending { statsByUid[it.uid]?.heldMs ?: 0L }
                    .thenBy { it.label.lowercase() },
            )
            2 -> base.sortedWith(
                compareByDescending<AppEntry> { blockedOf(statsByUid[it.uid]) }
                    .thenByDescending { statsByUid[it.uid]?.lastAt ?: 0L }
                    .thenBy { it.label.lowercase() },
            )
            3 -> base.sortedWith(
                compareByDescending<AppEntry> { statsByUid[it.uid]?.lastAt ?: 0L }
                    .thenBy { it.label.lowercase() },
            )
            else -> base.sortedWith(compareBy({ it.system }, { it.label.lowercase() }))
        }
    }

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
                "共 ${filtered.size} 个实例",
                fontSize = 11.sp,
                color = MiuixTheme.colorScheme.onBackgroundVariant,
                modifier = Modifier.weight(1f),
            )
            Text(
                "右侧为唤醒次数 / 累计持锁时间",
                fontSize = 10.sp,
                color = MiuixTheme.colorScheme.onBackgroundVariant,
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
                items(filtered, key = { "${it.pkg}:${it.userId}" }) { app ->
                    AppRow(app, state.policy.apps[app.uid], statsByUid[app.uid]) {
                        onOpen(app)
                    }
                }
            }
        }
    }
}

private fun blockedOf(stat: AppStat?): Long =
    (stat?.wakeLocks ?: 0) + (stat?.alarms ?: 0) + (stat?.permissions ?: 0) + (stat?.appOps ?: 0)

@Composable
private fun AppRow(
    app: AppEntry,
    policy: AppPolicy?,
    stat: AppStat?,
    onClick: () -> Unit,
) {
    val deniedPermissions = policy?.activePermissions?.count {
        it.value == State.DENY || it.value == State.IGNORE
    } ?: 0
    val deniedOps = policy?.activeAppOps?.count { it.value == State.DENY } ?: 0
    val blocked = blockedOf(stat)
    val wakes = stat?.wakes ?: 0L
    val held = stat?.heldMs ?: 0L

    Card(onClick = onClick, insideMargin = PaddingValues(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AppAvatar(app.label, app.pkg)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        app.label,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (app.system) {
                        Spacer(Modifier.width(6.dp))
                        Badge(
                            "系统",
                            if (app.uid in 0 until 10_000) Color(0xFFD9534F)
                            else MiuixTheme.colorScheme.onBackgroundVariant,
                        )
                    }
                    if (app.dual) {
                        Spacer(Modifier.width(6.dp))
                        Badge("分身")
                    }
                }
                Text(
                    app.pkg,
                    fontSize = 11.sp,
                    color = MiuixTheme.colorScheme.onBackgroundVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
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
                    if (wakes > 0) "次唤醒 · 持锁 ${formatDuration(held)}" else "未采集到唤醒",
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
