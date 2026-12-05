package io.github.dawndream0.silent.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.dawndream0.silent.R
import top.yukonga.miuix.kmp.basic.FloatingNavigationBar
import top.yukonga.miuix.kmp.basic.FloatingNavigationBarItem
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.TextButton

@Composable
fun AppRoot(vm: MainViewModel) {
    val state by vm.state.collectAsStateWithLifecycle()

    var tab by rememberSaveable { mutableIntStateOf(0) }
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableIntStateOf(0) }
    var sort by rememberSaveable { mutableIntStateOf(0) }
    var detailUid by rememberSaveable { mutableStateOf<Int?>(null) }
    var rankingOpen by rememberSaveable { mutableStateOf(false) }
    var hooksOpen by rememberSaveable { mutableStateOf(false) }
    // Hoisted here so opening an app detail page (or switching tabs) does not reset the list.
    val appsListState = rememberLazyListState()

    LaunchedEffect(detailUid) {
        detailUid?.let { vm.openApp(it) }
    }

    val closePage = {
        if (detailUid != null) {
            detailUid = null
            vm.closeApp()
        } else {
            rankingOpen = false
        }
    }

    BackHandler(enabled = detailUid != null || rankingOpen) {
        closePage()
    }

    val title = when {
        detailUid != null -> state.apps.firstOrNull { it.uid == detailUid }?.label ?: "应用详情"
        rankingOpen -> "详细排行"
        else -> "Silent"
    }
    val subtitle = when {
        detailUid != null -> state.apps.firstOrNull { it.uid == detailUid }?.pkg.orEmpty()
        rankingOpen -> "唤醒与拦截排行"
        state.connected -> "${state.frameworkName} ${state.frameworkVersion} · API ${state.apiVersion}"
        else -> "未连接 LSPosed"
    }

    Scaffold(
        topBar = {
            SmallTopAppBar(
                title = title,
                subtitle = subtitle,
                navigationIcon = {
                    if (detailUid != null || rankingOpen) {
                        TextButton(text = "返回", onClick = closePage)
                    }
                },
            )
        },
        bottomBar = {
            if (detailUid == null && !rankingOpen) {
                FloatingNavigationBar {
                    FloatingNavigationBarItem(
                        selected = tab == 0,
                        onClick = { tab = 0 },
                        icon = vectorResource(R.drawable.ic_nav_home),
                        label = "首页",
                    )
                    FloatingNavigationBarItem(
                        selected = tab == 1,
                        onClick = { tab = 1 },
                        icon = vectorResource(R.drawable.ic_nav_apps),
                        label = "应用",
                    )
                    FloatingNavigationBarItem(
                        selected = tab == 2,
                        onClick = { tab = 2 },
                        icon = vectorResource(R.drawable.ic_nav_config),
                        label = "配置",
                    )
                }
            }
        },
    ) { inner ->
        Column(
            Modifier
                .padding(inner)
                .fillMaxSize(),
        ) {
            if (detailUid == null && !rankingOpen) {
                when (tab) {
                    0 -> HomeScreen(
                        state = state,
                        onOpenHooks = { hooksOpen = true },
                    )
                    1 -> AppsScreen(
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
                    else -> ConfigScreen(
                        state = state,
                        vm = vm,
                        onOpenRanking = { rankingOpen = true },
                    )
                }
            } else if (detailUid != null) {
                val uid = detailUid
                if (uid != null) {
                    // Do not key this page by policyRev: re-keying recreates rememberScrollState
                    // and jumps to the top after every permission toggle. PermissionRow takes the
                    // current state as a parameter, so normal recomposition is sufficient.
                    AppDetailScreen(state, vm, uid)
                }
            } else {
                RankingScreen(state)
            }
        }
    }

    if (hooksOpen) {
        HookDialog(
            hooks = state.stats?.hooks.orEmpty(),
            updatedAt = state.stats?.timestamp ?: 0L,
            onRefresh = { vm.refreshNow() },
            onDismiss = { hooksOpen = false },
        )
    }
}
