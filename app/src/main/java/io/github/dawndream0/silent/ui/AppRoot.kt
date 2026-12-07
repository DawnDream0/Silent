package io.github.dawndream0.silent.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import top.yukonga.miuix.kmp.basic.FloatingNavigationBar
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun AppRoot(vm: MainViewModel) {
    val state by vm.state.collectAsStateWithLifecycle()

    var tab by rememberSaveable { mutableIntStateOf(0) }
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableIntStateOf(0) }
    var sort by rememberSaveable { mutableIntStateOf(0) }
    var detailUid by rememberSaveable { mutableStateOf<Int?>(null) }
    var detailPkg by rememberSaveable { mutableStateOf<String?>(null) }
    var rankingOpen by rememberSaveable { mutableStateOf(false) }
    var hooksOpen by rememberSaveable { mutableStateOf(false) }
    // Hoisted here so opening an app detail page (or switching tabs) does not reset the list.
    val appsListState = rememberLazyListState()

    LaunchedEffect(detailUid, detailPkg) {
        val uid = detailUid
        val pkg = detailPkg
        if (uid != null && pkg != null) vm.openApp(uid, pkg)
        else if (uid != null) vm.closeApp()
    }

    val closePage = {
        if (detailUid != null) {
            detailUid = null
            detailPkg = null
            vm.closeApp()
        } else {
            rankingOpen = false
        }
    }

    BackHandler(enabled = detailUid != null || rankingOpen) {
        closePage()
    }

    val detailMembers = detailUid?.let { uid -> state.apps.filter { it.uid == uid } }.orEmpty()
    val detailIsGroup = detailUid != null && detailPkg == null
    val title = when {
        detailIsGroup -> "共享 UID $detailUid"
        detailUid != null -> state.apps.firstOrNull {
            it.uid == detailUid && it.pkg == detailPkg
        }?.label ?: "应用详情"
        rankingOpen -> "详细排行"
        else -> "Silent"
    }
    val subtitle = when {
        detailIsGroup -> "${detailMembers.size} 个应用 · 唤醒锁 / 定时器合集"
        detailUid != null -> state.apps.firstOrNull {
            it.uid == detailUid && it.pkg == detailPkg
        }?.pkg.orEmpty()
        rankingOpen -> "唤醒与拦截排行"
        state.connected -> "${state.frameworkName} ${state.frameworkVersion} · API ${state.apiVersion}"
        else -> "未连接 LSPosed"
    }
    val isMain = detailUid == null && !rankingOpen

    Scaffold(
        topBar = {
            if (isMain) {
                // The home hero already names the module; keep the status-bar inset plus a little air.
                Column {
                    Spacer(
                        Modifier
                            .fillMaxWidth()
                            .windowInsetsTopHeight(WindowInsets.statusBars),
                    )
                    Spacer(Modifier.height(20.dp))
                }
            } else {
                SmallTopAppBar(
                    title = title,
                    subtitle = subtitle,
                    navigationIcon = {
                        TextButton(text = "返回", onClick = closePage)
                    },
                )
            }
        },
        // Let the main pages draw all the way down; the floating bar is an overlay, not a bottom slot.
        contentWindowInsets = if (isMain) WindowInsets.statusBars else WindowInsets.systemBars,
    ) { inner ->
        Box(
            Modifier
                .padding(inner)
                .fillMaxSize(),
        ) {
            Column(
                Modifier
                    .fillMaxSize(),
            ) {
                if (isMain) {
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
                            onOpen = { uid, pkg ->
                                detailUid = uid
                                detailPkg = pkg
                            },
                            onRefresh = { vm.refreshApps() },
                        )
                        else -> ConfigScreen(
                            state = state,
                            vm = vm,
                            onOpenRanking = { rankingOpen = true },
                        )
                    }
                } else if (detailUid != null) {
                    val uid = detailUid
                    val pkg = detailPkg
                    if (uid != null && pkg != null) {
                        // Do not key this page by policyRev: re-keying recreates rememberScrollState
                        // and jumps to the top after every permission toggle. PermissionRow takes the
                        // current state as a parameter, so normal recomposition is sufficient.
                        AppDetailScreen(state, vm, uid, pkg)
                    } else if (uid != null) {
                        SharedUidDetailScreen(state, vm, uid)
                    }
                } else {
                    RankingScreen(state)
                }
            }

            if (isMain) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .navigationBarsPadding()
                        .padding(bottom = 12.dp),
                    contentAlignment = Alignment.BottomCenter,
                ) {
                    FloatingNavigationBar(
                        shadowElevation = 0.dp,
                        defaultWindowInsetsPadding = false,
                    ) {
                        NavItem(
                            selected = tab == 0,
                            icon = NavIcons.Home,
                            label = "首页",
                            onClick = { tab = 0 },
                        )
                        NavItem(
                            selected = tab == 1,
                            icon = NavIcons.Apps,
                            label = "应用",
                            onClick = { tab = 1 },
                        )
                        NavItem(
                            selected = tab == 2,
                            icon = NavIcons.Config,
                            label = "配置",
                            onClick = { tab = 2 },
                        )
                    }
                }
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

@Composable
private fun NavItem(
    selected: Boolean,
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val color = if (selected) MiuixTheme.colorScheme.primary
    else MiuixTheme.colorScheme.onBackgroundVariant
    Column(
        modifier = Modifier
            .width(70.dp)
            .height(68.dp)
            .selectable(
                selected = selected,
                onClick = onClick,
                role = Role.Tab,
                interactionSource = interactionSource,
                indication = null,
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Image(
            imageVector = icon,
            contentDescription = label,
            colorFilter = ColorFilter.tint(color),
            modifier = Modifier.size(28.dp),
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = label,
            color = color,
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        )
    }
}
