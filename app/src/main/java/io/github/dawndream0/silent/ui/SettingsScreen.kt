package io.github.dawndream0.silent.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.dawndream0.silent.core.HookStatus
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun SettingsScreen(state: UiState, vm: MainViewModel) {
    val context = LocalContext.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SectionTitle("总开关")
        SwitchRow(
            title = "启用 Silent",
            subtitle = "关闭后所有 Hook 直接放行，不修改系统状态。",
            checked = state.policy.enabled,
            enabled = state.connected,
        ) { vm.setGlobalEnabled(it) }

        InfoRow("权限方式", "模块层拦截（不改系统授权）")
        InfoRow(
            "策略通道",
            when {
                state.policyReady -> "已连接 · rev ${state.policyRev}"
                state.policyError != null -> state.policyError!!
                else -> "等待连接"
            },
        )

        SwitchRow(
            title = "统计与心跳",
            subtitle = "通过 Settings.Global 发布计数器，设置页据此显示运行状态。",
            checked = state.policy.statsEnabled,
            enabled = state.connected,
        ) { vm.setStatsEnabled(it) }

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
                TextButton(text = "立即还原", onClick = { vm.restoreAll() })
            }
        }

        SectionTitle("运行状态")
        InfoRow(
            "框架",
            if (state.connected) "${state.frameworkName} ${state.frameworkVersion}" else "未连接",
        )
        InfoRow("API", if (state.apiVersion > 0) state.apiVersion.toString() else "-")
        InfoRow("能力", capabilities(state.capabilities))
        InfoRow("system_server", state.systemServer.ifEmpty { "-" })

        Card(insideMargin = PaddingValues(14.dp)) {
            Column {
                Text("统计数据", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                Text(
                    "清空唤醒、拦截、权限和事件计数；不会删除任何应用配置。适合每次更新模块后验证新行为是否生效。",
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                    color = MiuixTheme.colorScheme.onBackgroundVariant,
                )
                Spacer(Modifier.height(6.dp))
                TextButton(text = "重置统计", onClick = { vm.resetStats() })
            }
        }

        SectionTitle("热重载")
        Card(insideMargin = PaddingValues(14.dp)) {
            Column {
                Text(
                    "安装新 APK 后，LSPosed 会自动热重载 system_server 中的模块（module.prop 已开启 autoHotReload）。如果没有自动触发，可手动点下面的按钮，不需要重启手机。",
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                    color = MiuixTheme.colorScheme.onBackgroundVariant,
                )
                Spacer(Modifier.height(6.dp))
                if (state.hotReloading) {
                    Text("正在热重载…", fontSize = 12.sp)
                } else {
                    TextButton(
                        text = "立即热重载 system_server",
                        onClick = { vm.hotReloadSystemServer() },
                    )
                }
                val result = state.hotReloadResult
                if (result != null) {
                    Spacer(Modifier.height(4.dp))
                    Text(result, fontSize = 11.sp, color = MiuixTheme.colorScheme.primary)
                }
            }
        }

        SectionTitle("Hook 锚点")
        val hooks = state.stats?.hooks.orEmpty()
        if (hooks.isEmpty()) {
            Text(
                "暂无数据，等待 system_server 上报。",
                fontSize = 12.sp,
                color = MiuixTheme.colorScheme.onBackgroundVariant,
            )
        } else {
            hooks.forEach { HookRow(it) }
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
                    TextButton(text = "清除记录", onClick = { vm.clearCrash() })
                }
            }
        }

        SectionTitle("说明")
        Card(insideMargin = PaddingValues(16.dp)) {
            Column {
                Text(
                    "权限：全部在 framework 权限检查处由模块回答，不再调用系统 grant/revoke。任何保护级别的权限都能允许或拒绝，也不会因为撤销而杀掉应用。",
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                    color = MiuixTheme.colorScheme.onBackgroundVariant,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "唤醒：在 PowerManagerService 获取锁之前拦截；定时器在 AlarmManagerService 排程与投递两处拦截，因此不会产生 *alarm* 唤醒，也不会改动闹钟服务自身的锁。",
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                    color = MiuixTheme.colorScheme.onBackgroundVariant,
                )
            }
        }

        Text(
            "Silent ${context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "0.5.1"} · Apache-2.0 · 仅支持 Android 17 / HyperOS 4",
            fontSize = 10.sp,
            color = MiuixTheme.colorScheme.onBackgroundVariant,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}

// Mirrors io.github.libxposed.api.XposedInterface; that class only exists in the injected
// process, so the UI must not reference it directly.
private const val PROP_CAP_SYSTEM = 1L
private const val PROP_CAP_REMOTE = 1L shl 1
private const val PROP_RT_API_PROTECTION = 1L shl 2

private fun capabilities(value: Long): String {
    if (value == 0L) return "-"
    val parts = ArrayList<String>()
    if (value and PROP_CAP_SYSTEM != 0L) parts.add("system")
    if (value and PROP_CAP_REMOTE != 0L) parts.add("remote")
    if (value and PROP_RT_API_PROTECTION != 0L) parts.add("api-protection")
    return if (parts.isEmpty()) value.toString() else parts.joinToString(" · ")
}

@Composable
private fun HookRow(status: HookStatus) {
    Card(insideMargin = PaddingValues(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (status.ok) "✓" else "✕",
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                color = if (status.ok) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.error,
            )
            Spacer(Modifier.width(10.dp))
            Column {
                Text(status.name, fontSize = 13.sp)
                if (status.detail.isNotEmpty()) {
                    Text(
                        status.detail,
                        fontSize = 10.sp,
                        color = MiuixTheme.colorScheme.onBackgroundVariant,
                    )
                }
            }
        }
    }
}
