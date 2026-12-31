package com.example.kora.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.kora.ui.theme.KoraIcons
import com.example.kora.ui.theme.KoraUi
import com.example.kora.ui.theme.LocalKoraColors

enum class ValueTone { Plain, Ok, Warn, Bad, Link }

/** Exact Kora plain-list PageScaffold: centered title, thin back chevron, pure black/light-grey bg. */
@Composable
fun PageScaffold(
    title: String,
    onBack: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val plain = KoraUi.colors.forPlainList()
    CompositionLocalProvider(LocalKoraColors provides plain) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(plain.bg),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp)
                    .padding(horizontal = 8.dp),
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .size(40.dp),
                ) {
                    Icon(
                        KoraIcons.Back,
                        contentDescription = "Back",
                        tint = plain.ink,
                        modifier = Modifier.size(22.dp),
                    )
                }
                Text(
                    text = title,
                    color = plain.ink,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.align(Alignment.Center),
                )
            }
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                content = content,
            )
        }
    }
}

@Composable
fun GroupLabel(text: String) {
    val c = KoraUi.colors
    Text(
        text = text,
        color = c.ink2,
        fontSize = 13.sp,
        fontWeight = FontWeight.Medium,
        modifier = Modifier.padding(start = 12.dp, top = 16.dp, bottom = 6.dp),
    )
}

/** Exact Kora GroupCard with optional subtle footer note inside the bottom of the card. */
@Composable
fun GroupCard(
    note: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = KoraUi.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(c.surface),
    ) {
        content()
        if (!note.isNullOrBlank()) {
            HorizontalDivider(color = c.hair, thickness = 0.5.dp)
            Text(
                text = note,
                color = c.ink3,
                fontSize = 12.5.sp,
                lineHeight = 17.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(if (c.isDark) Color(0xFF141416) else Color(0xFFF8F8FA))
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            )
        }
    }
}

/** Exact Kora bare-icon ListRow (no square box behind icon in plain list screens). */
@Composable
fun ListRow(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    first: Boolean = false,
    titleColor: Color? = null,
    subtitleColor: Color? = null,
    iconTint: Color? = null,
    iconBg: Color? = null,
    onClick: (() -> Unit)? = null,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    val c = KoraUi.colors
    if (!first) {
        HorizontalDivider(
            color = c.hair,
            thickness = 0.5.dp,
            modifier = Modifier.padding(start = if (iconBg != null) 62.dp else 52.dp),
        )
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .let { m -> if (onClick != null) m.clickable(onClick = onClick) else m }
            .padding(horizontal = 16.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (iconBg != null) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(iconBg),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = iconTint ?: titleColor ?: c.ink,
                    modifier = Modifier.size(18.dp),
                )
            }
            Spacer(Modifier.width(14.dp))
        } else {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint ?: titleColor ?: c.ink,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(16.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = titleColor ?: c.ink,
                fontSize = 15.5.sp,
                fontWeight = FontWeight.Normal,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    color = subtitleColor ?: c.ink2,
                    fontSize = 12.5.sp,
                    maxLines = 3,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
            }
        }
        Row(
            modifier = Modifier.padding(start = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            content = trailing,
        )
    }
}

/** Exact Kora SegmentedControl pill used in Phone control -> Shell transport. */
@Composable
fun SegmentedControl(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = KoraUi.colors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(if (c.isDark) Color(0xFF0E0E10) else Color(0xFFEEEEF0))
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        options.forEachIndexed { idx, label ->
            val selected = idx == selectedIndex
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(34.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(if (selected) (if (c.isDark) Color(0xFF2C2C2E) else Color.White) else Color.Transparent)
                    .clickable { onSelect(idx) }
                    .padding(horizontal = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    color = if (selected) c.ink else c.ink2,
                    fontSize = 13.sp,
                    fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
fun RowValue(text: String, tone: ValueTone = ValueTone.Plain) {
    val c = KoraUi.colors
    val color = when (tone) {
        ValueTone.Plain -> c.ink2
        ValueTone.Ok -> c.ok
        ValueTone.Warn -> c.warn
        ValueTone.Bad -> c.bad
        ValueTone.Link -> c.accent
    }
    Text(
        text = text,
        color = color,
        fontSize = 14.5.sp,
        fontWeight = FontWeight.Normal,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.widthIn(max = 150.dp),
    )
}

@Composable
fun RowChevron() {
    val c = KoraUi.colors
    Icon(
        imageVector = KoraIcons.Chevron,
        contentDescription = null,
        tint = c.ink3,
        modifier = Modifier.size(16.dp),
    )
}
