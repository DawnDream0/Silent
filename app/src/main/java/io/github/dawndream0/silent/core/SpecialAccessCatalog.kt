package io.github.dawndream0.silent.core

/** Special app access, controlled through AppOpsManager instead of runtime permissions. */
data class SpecialAccessEntry(
    val op: String,
    val label: String,
    val description: String,
)

object SpecialAccessCatalog {

    val entries: List<SpecialAccessEntry> = listOf(
        SpecialAccessEntry(
            "android:system_alert_window",
            "显示悬浮窗",
            "在其他应用上层显示内容",
        ),
        SpecialAccessEntry(
            "android:get_usage_stats",
            "使用情况访问",
            "读取应用使用记录",
        ),
        SpecialAccessEntry(
            "android:manage_external_storage",
            "所有文件访问",
            "管理全部文件（MANAGE_EXTERNAL_STORAGE）",
        ),
        SpecialAccessEntry(
            "android:request_install_packages",
            "安装未知应用",
            "允许安装来自此来源的应用",
        ),
        SpecialAccessEntry(
            "android:schedule_exact_alarm",
            "精确闹钟",
            "使用精确闹钟（SCHEDULE_EXACT_ALARM）",
        ),
        SpecialAccessEntry(
            "android:access_notification_policy",
            "勿扰模式访问",
            "修改勿扰模式设置",
        ),
        SpecialAccessEntry(
            "android:picture_in_picture",
            "画中画",
            "进入画中画模式",
        ),
        SpecialAccessEntry(
            "android:write_settings",
            "修改系统设置",
            "修改亮度、音量等系统设置",
        ),
        SpecialAccessEntry(
            "android:project_media",
            "投影媒体",
            "投影到其他设备",
        ),
    )

    private val byOp: Map<String, SpecialAccessEntry> = entries.associateBy { it.op }

    fun find(op: String): SpecialAccessEntry? = byOp[op]
}
