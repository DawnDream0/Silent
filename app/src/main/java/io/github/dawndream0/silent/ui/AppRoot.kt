package io.github.dawndream0.silent.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.TabRow
import top.yukonga.miuix.kmp.basic.TextButton

@Composable
fun AppRoot(vm: MainViewModel) {
    val state by vm.state.collectAsStateWithLifecycle()

    var tab by rememberSaveable { mutableIntStateOf(0) }
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableIntStateOf(0) }
    var sort by rememberSaveable { mutableIntStateOf(0) }
    var detailUid by rememberSaveable { mutableStateOf<Int?>(null) }
    // Hoisted here so opening an app detail page (or switching tabs) does not reset the list.
    val appsListState = rememberLazyListState()

    LaunchedEffect(detailUid) {
        detailUid?.let { vm.openApp(it) }
    }

    BackHandler(enabled = detailUid != null) {
        detailUid = null
        vm.closeApp()
    }

    val title = if (detailUid == null) {
        "Silent"
    } else {
        state.apps.firstOrNull { it.uid == detailUid }?.label ?: "应用详情"
    }
    val subtitle = if (detailUid == null) {
        if (state.connected) {
            "${state.frameworkName} ${state.frameworkVersion} · API ${state.apiVersion}"
        } else {
            "未连接 LSPosed"
        }
    } else {
        state.apps.firstOrNull { it.uid == detailUid }?.pkg.orEmpty()
    }

    Scaffold(
        topBar = {
            SmallTopAppBar(
                title = title,
                subtitle = subtitle,
                navigationIcon = {
                    if (detailUid != null) {
                        TextButton(text = "返回", onClick = {
                            detailUid = null
                            vm.closeApp()
                        })
                    }
                },
            )
        },
    ) { inner ->
        Column(
            Modifier
                .padding(inner)
                .fillMaxSize(),
        ) {
            if (detailUid == null) {
                TabRow(
                    tabs = listOf("应用", "统计", "设置"),
                    selectedTabIndex = tab,
                    onTabSelected = { tab = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                )
                when (tab) {
                    0 -> AppsScreen(
                        state = state,
                        query = query,
                        onQueryChange = { query = it },
                        filter = filter,
                        onFilterChange = { filter = it },
                        sort = sort,
                        onSortChange = { sort = it },
                        listState = appsListState,
                        onOpen = { detailUid = it },
                    )
                    1 -> StatsScreen(state)
                    else -> SettingsScreen(state, vm)
                }
            } else {
                val uid = detailUid
                if (uid != null) {
                    // Do not key this page by policyRev: re-keying recreates rememberScrollState
                    // and jumps to the top after every permission toggle. PermissionRow takes the
                    // current state as a parameter, so normal recomposition is sufficient.
                    AppDetailScreen(state, vm, uid)
                }
            }
        }
    }
}
