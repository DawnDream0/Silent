package io.github.dawndream0.silent.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.background
import io.github.dawndream0.silent.core.State
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.TabRow
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.util.Locale

/** 1234 -> 1.2k, 1234567 -> 1.2M. Keeps the app rows compact. */
fun formatCount(value: Long): String = when {
    value >= 1_000_000 -> String.format(Locale.US, "%.1fM", value / 1_000_000.0)
    value >= 10_000 -> String.format(Locale.US, "%.0fk", value / 1_000.0)
    value >= 1_000 -> String.format(Locale.US, "%.1fk", value / 1_000.0)
    else -> value.toString()
}

/** 45s / 12m / 2h 05m — accumulated wake lock time. */
fun formatDuration(ms: Long): String = when {
    ms <= 0 -> "0s"
    ms < 60_000 -> "${ms / 1000}s"
    ms < 3_600_000 -> "${ms / 60_000}m"
    else -> {
        val hours = ms / 3_600_000
        val minutes = (ms % 3_600_000) / 60_000
        if (minutes == 0L) "${hours}h" else "${hours}h ${minutes}m"
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        modifier = modifier.padding(start = 4.dp, top = 8.dp),
        fontSize = 13.sp,
        color = MiuixTheme.colorScheme.onBackgroundVariant,
        fontWeight = FontWeight.Medium,
    )
}

@Composable
fun StatusCard(text: String, ok: Boolean) {
    Card(
        insideMargin = PaddingValues(14.dp),
        colors = CardDefaults.defaultColors(
            color = if (ok) MiuixTheme.colorScheme.primaryContainer
            else MiuixTheme.colorScheme.surfaceContainerHigh,
            contentColor = if (ok) MiuixTheme.colorScheme.onPrimaryContainer
            else MiuixTheme.colorScheme.onSurface,
        ),
    ) {
        Text(
            text = text,
            fontSize = 13.sp,
            color = if (ok) MiuixTheme.colorScheme.onPrimaryContainer
            else MiuixTheme.colorScheme.onSurface,
        )
    }
}

/** A deliberately loud warning card for operations that can destabilise system_server. */
@Composable
fun DangerNotice(title: String, text: String) {
    Card(insideMargin = PaddingValues(14.dp)) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Badge("高风险", Color(0xFFD9534F))
                Spacer(Modifier.width(8.dp))
                Text(
                    title,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color(0xFFD9534F),
                )
            }
            Spacer(Modifier.height(7.dp))
            Text(
                text,
                fontSize = 12.sp,
                lineHeight = 18.sp,
                color = MiuixTheme.colorScheme.onBackgroundVariant,
            )
        }
    }
}

/**
 * Second confirmation for a system wake lock / alarm tag. The switch is not applied until the
 * user explicitly presses the destructive action.
 */
@Composable
fun DangerConfirmDialog(
    title: String,
    message: String,
    confirmText: String = "仍然拦截",
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp)
                .heightIn(max = 560.dp),
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(18.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("危险操作确认", fontSize = 11.sp, color = Color(0xFFD9534F))
                        Text(title, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Badge("系统 UID", Color(0xFFD9534F))
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    message,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    color = MiuixTheme.colorScheme.onBackgroundVariant,
                )
                Spacer(Modifier.height(16.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(
                        text = "取消",
                        onClick = onDismiss,
                        minWidth = 0.dp,
                        insideMargin = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    TextButton(
                        text = confirmText,
                        onClick = onConfirm,
                        minWidth = 0.dp,
                        insideMargin = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            }
        }
    }
}

@Composable
fun SwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit,
) {
    Card(insideMargin = PaddingValues(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 15.sp)
                if (subtitle.isNotEmpty()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        subtitle,
                        fontSize = 12.sp,
                        color = MiuixTheme.colorScheme.onBackgroundVariant,
                        lineHeight = 16.sp,
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            Switch(checked = checked, onCheckedChange = onCheckedChange, enabled = enabled)
        }
    }
}

@Composable
fun TriStateRow(
    title: String,
    subtitle: String,
    value: Int,
    enabled: Boolean = true,
    onChanged: (Int) -> Unit,
) {
    Card(insideMargin = PaddingValues(16.dp)) {
        Column(Modifier.fillMaxWidth()) {
            Text(title, fontSize = 15.sp)
            if (subtitle.isNotEmpty()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    subtitle,
                    fontSize = 11.sp,
                    color = MiuixTheme.colorScheme.onBackgroundVariant,
                    lineHeight = 15.sp,
                )
            }
            Spacer(Modifier.height(8.dp))
            TabRow(
                tabs = listOf("默认", "允许", "禁止"),
                selectedTabIndex = value.coerceIn(0, 2),
                onTabSelected = onChanged,
                modifier = Modifier.fillMaxWidth(),
                minWidth = 0.dp,
                height = 30.dp,
            )
        }
    }
}

@Composable
fun StatTile(label: String, value: Long, modifier: Modifier = Modifier) {
    Card(modifier = modifier, insideMargin = PaddingValues(14.dp)) {
        Column {
            Text(label, fontSize = 12.sp, color = MiuixTheme.colorScheme.onBackgroundVariant)
            Spacer(Modifier.height(4.dp))
            Text(value.toString(), fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
fun InfoRow(label: String, value: String) {
    Card(insideMargin = PaddingValues(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, fontSize = 14.sp, modifier = Modifier.weight(1f))
            Text(
                value,
                fontSize = 12.sp,
                color = MiuixTheme.colorScheme.onBackgroundVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private val avatarPalette = listOf(
    Color(0xFF3B82F6),
    Color(0xFF8B5CF6),
    Color(0xFF10B981),
    Color(0xFFF59E0B),
    Color(0xFFEF4444),
    Color(0xFF06B6D4),
    Color(0xFFEC4899),
)

@Composable
fun AppAvatar(label: String, pkg: String, size: Dp = 42.dp) {
    val context = LocalContext.current
    val icon by produceState<ImageBitmap?>(initialValue = null, pkg) {
        value = if (pkg.isBlank()) {
            null
        } else {
            withContext(Dispatchers.IO) {
                runCatching {
                    context.packageManager
                        .getApplicationIcon(pkg)
                        .toBitmap(width = 128, height = 128)
                        .asImageBitmap()
                }.getOrNull()
            }
        }
    }
    val bitmap = icon
    if (bitmap != null) {
        Image(
            bitmap = bitmap,
            contentDescription = label,
            modifier = Modifier
                .size(size)
                .clip(RoundedCornerShape(size * 0.24f)),
            contentScale = ContentScale.Crop,
        )
    } else {
        val color = avatarPalette[(pkg.hashCode() and 0x7fffffff) % avatarPalette.size]
        Box(
            modifier = Modifier
                .size(size)
                .clip(RoundedCornerShape(size * 0.24f))
                .background(color),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label.take(1).uppercase(),
                color = Color.White,
                fontSize = (size.value * 0.4f).sp,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

@Composable
fun CollectionAvatar(count: Int, size: Dp = 42.dp) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(size * 0.24f))
            .background(MiuixTheme.colorScheme.primaryContainer),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = if (count > 99) "99+" else count.toString(),
                color = MiuixTheme.colorScheme.onPrimaryContainer,
                fontSize = (size.value * 0.30f).sp,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = "合集",
                color = MiuixTheme.colorScheme.onPrimaryContainer,
                fontSize = (size.value * 0.17f).sp,
            )
        }
    }
}

@Composable
fun Badge(text: String, color: Color = MiuixTheme.colorScheme.primary) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(color.copy(alpha = 0.14f))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Text(text, fontSize = 10.sp, color = color)
    }
}

@Composable
fun ParamRow(label: String, value: String) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, fontSize = 13.sp, color = MiuixTheme.colorScheme.onBackgroundVariant)
        Text(value, fontSize = 13.sp)
    }
}

/**
 * Two state row for permissions that cannot be granted or revoked through the permission
 * service (normal / signature / privileged). Only "soft block" or "default" make sense here.
 */
@Composable
fun SoftBlockRow(
    title: String,
    subtitle: String,
    blocked: Boolean,
    enabled: Boolean = true,
    onChanged: (Int) -> Unit,
) {
    Card(insideMargin = PaddingValues(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 15.sp)
                if (subtitle.isNotEmpty()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        subtitle,
                        fontSize = 11.sp,
                        color = MiuixTheme.colorScheme.onBackgroundVariant,
                        lineHeight = 15.sp,
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            Switch(
                checked = blocked,
                onCheckedChange = { onChanged(if (it) State.DENY else State.DEFAULT) },
                enabled = enabled,
            )
        }
    }
}

/** One option of a [ChoiceRow]. */
data class Choice(
    val value: Int,
    val label: String,
    val hint: String = "",
)

/**
 * A row that expands into a set of choices when tapped, instead of a switch: permission handling
 * needs well explained options (允许 / 忽略 / 拒绝 / 默认), not an ambiguous boolean.
 */
@Composable
fun ChoiceRow(
    title: String,
    subtitle: String,
    current: Int,
    choices: List<Choice>,
    enabled: Boolean = true,
    warning: String? = null,
    onSelect: (Int) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val currentLabel = choices.firstOrNull { it.value == current }?.label ?: "未知"

    Card(
        onClick = { if (enabled) expanded = !expanded },
        insideMargin = PaddingValues(14.dp),
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(title, fontSize = 15.sp)
                    if (subtitle.isNotEmpty()) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            subtitle,
                            fontSize = 11.sp,
                            color = MiuixTheme.colorScheme.onBackgroundVariant,
                            lineHeight = 15.sp,
                        )
                    }
                }
                Spacer(Modifier.width(10.dp))
                Badge(currentLabel)
            }
            if (expanded) {
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    choices.forEach { choice ->
                        ChoiceChip(
                            label = choice.label,
                            selected = choice.value == current,
                            enabled = enabled,
                        ) {
                            onSelect(choice.value)
                            expanded = false
                        }
                    }
                }
                if (warning != null) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        warning,
                        fontSize = 10.sp,
                        lineHeight = 14.sp,
                        color = Color(0xFFB06A00),
                    )
                }
            }
        }
    }
}

@Composable
fun ChoiceChip(
    label: String,
    selected: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(9.dp))
            .background(
                if (selected) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.surfaceContainerHigh,
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 7.dp),
    ) {
        Text(
            label,
            fontSize = 12.sp,
            color = if (selected) MiuixTheme.colorScheme.onPrimary else MiuixTheme.colorScheme.onSurface,
        )
    }
}
