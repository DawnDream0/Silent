package io.github.dawndream0.silent.core

import android.content.pm.PackageManager
import android.content.pm.PermissionInfo

/**
 * Normal permissions that are nevertheless enforced at a service entry point. Denying them can
 * make an app receive SecurityException instead of silently losing a capability.
 */
private val RUNTIME_ENFORCED_NORMAL = setOf(
    "android.permission.WAKE_LOCK",
    "android.permission.FOREGROUND_SERVICE",
    "android.permission.FOREGROUND_SERVICE_DATA_SYNC",
    "android.permission.FOREGROUND_SERVICE_LOCATION",
    "android.permission.FOREGROUND_SERVICE_MEDIA_PLAYBACK",
    "android.permission.FOREGROUND_SERVICE_CAMERA",
    "android.permission.FOREGROUND_SERVICE_MICROPHONE",
    "android.permission.FOREGROUND_SERVICE_PHONE_CALL",
)

/**
 * Permission that an app actually declared in its manifest.
 *
 * The list is built at runtime from `PackageInfo.requestedPermissions`, so nothing is lost to a
 * hard coded catalogue: whatever the app asks for (including `WAKE_LOCK`, `RECEIVE_BOOT_COMPLETED`
 * or vendor specific permissions) shows up here.
 */
data class PermissionEntry(
    val permission: String,
    val label: String,
    val group: String,
    /** Base protection level: 0 normal, 1 dangerous, 2/3 signature. */
    val protection: Int,
) {
    val dangerous: Boolean get() = protection == 1
    val signature: Boolean get() = protection == 2 || protection == 3

    /** Normal permission checked by a concrete service instead of the install-time grant table. */
    val runtimeEnforced: Boolean
        get() = permission in RUNTIME_ENFORCED_NORMAL ||
            permission.startsWith("android.permission.FOREGROUND_SERVICE_")

    val kindText: String
        get() = when {
            runtimeEnforced -> "普通权限 · 服务入口会运行时校验"
            dangerous -> "危险权限 · 模块层可允许/拒绝/忽略"
            signature -> "签名/特权权限 · 模块层可拦截"
            protection == 0 -> "普通权限 · 安装时授予"
            else -> "系统权限 · 模块层可拦截"
        }
}

object PermissionCatalog {

    /** Only used to decide ordering and short labels; the real grant state comes from PM. */
    private val LABELS: Map<String, Pair<String, String>> = buildMap {
        fun put(name: String, label: String, group: String) {
            this["android.permission.$name"] = label to group
        }

        // 位置
        put("ACCESS_FINE_LOCATION", "精确位置", "位置")
        put("ACCESS_COARSE_LOCATION", "大致位置", "位置")
        put("ACCESS_BACKGROUND_LOCATION", "后台位置", "位置")

        // 相机与麦克风
        put("CAMERA", "相机", "相机与麦克风")
        put("RECORD_AUDIO", "麦克风", "相机与麦克风")

        // 通讯录 / 账户
        put("READ_CONTACTS", "读取通讯录", "通讯录与账户")
        put("WRITE_CONTACTS", "修改通讯录", "通讯录与账户")
        put("GET_ACCOUNTS", "读取账户列表", "通讯录与账户")

        // 电话
        put("READ_PHONE_STATE", "读取电话状态", "电话")
        put("READ_PHONE_NUMBERS", "读取本机号码", "电话")
        put("CALL_PHONE", "拨打电话", "电话")
        put("ANSWER_PHONE_CALLS", "接听电话", "电话")
        put("READ_CALL_LOG", "读取通话记录", "电话")
        put("WRITE_CALL_LOG", "修改通话记录", "电话")
        put("ADD_VOICEMAIL", "添加语音信箱", "电话")
        put("USE_SIP", "使用 SIP", "电话")
        put("ACCEPT_HANDOVER", "通话转接", "电话")
        put("PROCESS_OUTGOING_CALLS", "处理去电", "电话")

        // 短信
        put("SEND_SMS", "发送短信", "短信")
        put("RECEIVE_SMS", "接收短信", "短信")
        put("READ_SMS", "读取短信", "短信")
        put("RECEIVE_MMS", "接收彩信", "短信")
        put("RECEIVE_WAP_PUSH", "接收 WAP 推送", "短信")
        put("RECEIVE_BOOT_COMPLETED", "开机自启动", "短信")

        // 存储与媒体
        put("READ_MEDIA_IMAGES", "读取图片", "存储与媒体")
        put("READ_MEDIA_VIDEO", "读取视频", "存储与媒体")
        put("READ_MEDIA_AUDIO", "读取音频", "存储与媒体")
        put("READ_MEDIA_VISUAL_USER_SELECTED", "读取所选图片/视频", "存储与媒体")
        put("ACCESS_MEDIA_LOCATION", "读取照片位置", "存储与媒体")
        put("READ_EXTERNAL_STORAGE", "读取外部存储", "存储与媒体")
        put("WRITE_EXTERNAL_STORAGE", "写入外部存储", "存储与媒体")
        put("MANAGE_EXTERNAL_STORAGE", "管理所有文件", "存储与媒体")
        put("READ_MEDIA_USER_SELECTED", "读取用户所选媒体", "存储与媒体")

        // 日历
        put("READ_CALENDAR", "读取日历", "日历")
        put("WRITE_CALENDAR", "修改日历", "日历")

        // 传感器与活动
        put("BODY_SENSORS", "身体传感器", "传感器与活动")
        put("BODY_SENSORS_BACKGROUND", "后台身体传感器", "传感器与活动")
        put("ACTIVITY_RECOGNITION", "活动识别", "传感器与活动")
        put("HIGH_SAMPLING_RATE_SENSORS", "高频传感器", "传感器与活动")

        // 附近设备
        put("BLUETOOTH_SCAN", "扫描蓝牙设备", "附近设备")
        put("BLUETOOTH_ADVERTISE", "广播蓝牙", "附近设备")
        put("BLUETOOTH_CONNECT", "连接蓝牙设备", "附近设备")
        put("BLUETOOTH", "蓝牙（旧）", "附近设备")
        put("BLUETOOTH_ADMIN", "蓝牙管理（旧）", "附近设备")
        put("NEARBY_WIFI_DEVICES", "附近 Wi-Fi 设备", "附近设备")
        put("UWB_RANGING", "UWB 测距", "附近设备")

        // 通知与健康
        put("POST_NOTIFICATIONS", "发送通知", "通知与健康")
        put("READ_HEALTH_DATA", "读取健康数据", "通知与健康")

        // 普通权限里最常被关注的几个
        put("WAKE_LOCK", "后台保持唤醒（WakeLock）", "后台运行")
        put("FOREGROUND_SERVICE", "前台服务", "后台运行")
        put("FOREGROUND_SERVICE_DATA_SYNC", "前台服务·数据同步", "后台运行")
        put("FOREGROUND_SERVICE_LOCATION", "前台服务·定位", "后台运行")
        put("FOREGROUND_SERVICE_MEDIA_PLAYBACK", "前台服务·媒体播放", "后台运行")
        put("FOREGROUND_SERVICE_CAMERA", "前台服务·相机", "后台运行")
        put("FOREGROUND_SERVICE_MICROPHONE", "前台服务·麦克风", "后台运行")
        put("FOREGROUND_SERVICE_PHONE_CALL", "前台服务·通话", "后台运行")
        put("REQUEST_IGNORE_BATTERY_OPTIMIZATIONS", "申请忽略电池优化", "后台运行")
        put("SCHEDULE_EXACT_ALARM", "精确闹钟", "后台运行")
        put("USE_EXACT_ALARM", "精确闹钟（自动授予）", "后台运行")
        put("USE_FULL_SCREEN_INTENT", "全屏通知", "后台运行")
        put("INTERNET", "访问网络", "网络")
        put("ACCESS_NETWORK_STATE", "读取网络状态", "网络")
        put("ACCESS_WIFI_STATE", "读取 Wi-Fi 状态", "网络")
        put("CHANGE_WIFI_STATE", "修改 Wi-Fi 状态", "网络")
        put("CHANGE_NETWORK_STATE", "修改网络状态", "网络")
        put("NFC", "NFC", "网络")
        put("VIBRATE", "振动", "设备")
        put("FLASHLIGHT", "闪光灯", "设备")
        put("SET_WALLPAPER", "设置壁纸", "设备")
        put("EXPAND_STATUS_BAR", "展开状态栏", "设备")
        put("SYSTEM_ALERT_WINDOW", "悬浮窗", "特殊")
        put("WRITE_SETTINGS", "修改系统设置", "特殊")
        put("PACKAGE_USAGE_STATS", "使用情况访问", "特殊")
        put("QUERY_ALL_PACKAGES", "读取已安装应用列表", "特殊")
        put("READ_LOGS", "读取日志", "特殊")
        put("DUMP", "转储系统服务", "特殊")
        put("REBOOT", "重启设备", "特殊")
        put("KILL_BACKGROUND_PROCESSES", "结束后台进程", "特殊")
        put("REQUEST_INSTALL_PACKAGES", "安装应用", "特殊")
        put("DELETE_PACKAGES", "卸载应用", "特殊")
        put("MANAGE_ACCOUNTS", "管理账户", "通讯录与账户")
        put("AUTHENTICATE_ACCOUNTS", "账户认证", "通讯录与账户")
        put("USE_BIOMETRIC", "生物识别", "设备")
        put("USE_FINGERPRINT", "指纹", "设备")
        put("RECEIVE_USER_PRESENT", "用户解锁广播", "后台运行")
        put("BIND_NOTIFICATION_LISTENER_SERVICE", "通知使用权", "特殊")
        put("BIND_ACCESSIBILITY_SERVICE", "无障碍服务", "特殊")
        put("BIND_DEVICE_ADMIN", "设备管理器", "特殊")
        put("BIND_VPN_SERVICE", "VPN 服务", "特殊")
        put("CAPTURE_AUDIO_OUTPUT", "录制内部音频", "特殊")
        put("MODIFY_AUDIO_SETTINGS", "修改音频设置", "设备")
        put("RECORD_AUDIO_BACKGROUND", "后台录音", "相机与麦克风")
        put("CAMERA_HEADLESS", "后台相机", "相机与麦克风")
    }

    private val GROUPS = linkedMapOf(
        "位置" to 0,
        "相机与麦克风" to 1,
        "通讯录与账户" to 2,
        "电话" to 3,
        "短信" to 4,
        "日历" to 5,
        "传感器与活动" to 6,
        "附近设备" to 7,
        "存储与媒体" to 8,
        "通知与健康" to 9,
        "后台运行" to 10,
        "网络" to 11,
        "设备" to 12,
        "特殊" to 13,
    )

    /** Builds the entry for one permission, falling back to the raw name for unknown ones. */
    fun entry(pm: PackageManager, permission: String): PermissionEntry {
        val info = try {
            pm.getPermissionInfo(permission, 0)
        } catch (_: Throwable) {
            null
        }
        val protection = ((info?.protectionLevel ?: 0) and 0xF)
        val known = LABELS[permission]
        val label = known?.first ?: run {
            val fromPm = try {
                info?.loadLabel(pm)?.toString()
            } catch (_: Throwable) {
                null
            }
            if (!fromPm.isNullOrBlank() && !fromPm.contains('.')) fromPm
            else permission.substringAfterLast('.')
        }
        val group = known?.second ?: when (protection) {
            1 -> "其他危险权限"
            2, 3 -> "签名/特权权限"
            else -> "其他普通权限"
        }
        return PermissionEntry(permission, label, group, protection)
    }

    fun groupOrder(group: String): Int = GROUPS[group] ?: 100

    /**
     * Sorts dangerous permissions first, then ordinary ones, keeping the Chinese group order.
     * Signature/privileged permissions go last because they can only be soft blocked.
     */
    fun compare(a: PermissionEntry, b: PermissionEntry): Int {
        val bucketA = when {
            a.dangerous -> 0
            a.protection == 0 -> 1
            else -> 2
        }
        val bucketB = when {
            b.dangerous -> 0
            b.protection == 0 -> 1
            else -> 2
        }
        if (bucketA != bucketB) return bucketA - bucketB
        val g = groupOrder(a.group).compareTo(groupOrder(b.group))
        if (g != 0) return g
        return a.permission.compareTo(b.permission)
    }

    /** True when the permission can be granted/revoked through PermissionManager. */
    fun isRuntime(entry: PermissionEntry): Boolean = entry.dangerous
}
