package com.example.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FolderCopy
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.outlined.FolderCopy
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.Radar
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.motion.MotionPolicy
import com.example.ui.theme.OgTheme

enum class OgDestination(
    val route: String,
    val label: String,
    val activeIcon: ImageVector,
    val inactiveIcon: ImageVector,
    val testTag: String
) {
    DISCOVER("discover", "Discover", Icons.Filled.Radar, Icons.Outlined.Radar, "nav_discover"),
    LIBRARY("library", "Library", Icons.Filled.FolderCopy, Icons.Outlined.FolderCopy, "nav_library"),
    TRANSFERS("transfers", "Transfers", Icons.Filled.SwapVert, Icons.Outlined.SwapVert, "nav_transfers"),
    SHARING("sharing", "Sharing", Icons.Filled.Groups, Icons.Outlined.Groups, "nav_sharing"),
    SETTINGS("settings", "Settings", Icons.Filled.Settings, Icons.Outlined.Settings, "nav_settings")
}

enum class IslandKind {
    DISCOVER,
    TRANSFER,
    SHARING
}

/**
 * Restricted Glass Surface:
 * ONLY used by Bottom Navigation, Discover Island, Transfer Island, and Sharing Island.
 */
@Composable
private fun GlassChromeContainer(
    accentColor: Color,
    modifier: Modifier = Modifier,
    shape: RoundedCornerShape = RoundedCornerShape(26.dp),
    content: @Composable () -> Unit
) {
    val og = OgTheme.colors
    val glassBrush = Brush.linearGradient(
        colors = listOf(
            og.glassSurface,
            if (og.isDark) Color(0xD9152236) else Color(0xE6FFFFFF)
        )
    )
    val borderBrush = Brush.linearGradient(
        colors = listOf(
            accentColor.copy(alpha = 0.48f),
            og.glassBorder.copy(alpha = 0.22f),
            accentColor.copy(alpha = 0.14f)
        )
    )

    Box(
        modifier = modifier
            .shadow(
                elevation = if (og.isDark) 18.dp else 10.dp,
                shape = shape,
                ambientColor = og.neoShadow,
                spotColor = accentColor.copy(alpha = 0.3f)
            )
            .clip(shape)
            .background(glassBrush)
            .border(width = 1.dp, brush = borderBrush, shape = shape)
    ) {
        content()
    }
}

/**
 * Floating Glass Bottom Navigation Dock with safe navigation bar insets.
 */
@Composable
fun OgGlassBottomNav(
    current: OgDestination,
    onSelect: (OgDestination) -> Unit,
    modifier: Modifier = Modifier
) {
    val cs = MaterialTheme.colorScheme
    val og = OgTheme.colors

    Box(
        modifier = modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        GlassChromeContainer(
            accentColor = og.cyan,
            shape = RoundedCornerShape(28.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                OgDestination.entries.forEach { dest ->
                    val selected = dest == current
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 52.dp)
                            .clip(RoundedCornerShape(20.dp))
                            .background(
                                if (selected) cs.primary.copy(alpha = if (og.isDark) 0.24f else 0.14f)
                                else Color.Transparent
                            )
                            .border(
                                width = if (selected) 0.75.dp else 0.dp,
                                color = if (selected) og.cyan.copy(alpha = 0.45f) else Color.Transparent,
                                shape = RoundedCornerShape(20.dp)
                            )
                            .clickable { onSelect(dest) }
                            .testTag(dest.testTag)
                            .padding(vertical = 6.dp, horizontal = 2.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = if (selected) dest.activeIcon else dest.inactiveIcon,
                            contentDescription = dest.label,
                            tint = if (selected) og.cyan else og.mutedText,
                            modifier = Modifier.size(21.dp)
                        )
                        Spacer(modifier = Modifier.height(3.dp))
                        Text(
                            text = dest.label,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (selected) cs.onSurface else og.mutedText,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

/**
 * Adaptive Navigation Rail for Expanded / Tablet screens.
 */
@Composable
fun OgNavRail(
    current: OgDestination,
    onSelect: (OgDestination) -> Unit,
    modifier: Modifier = Modifier
) {
    val og = OgTheme.colors
    val cs = MaterialTheme.colorScheme
    NavigationRail(
        modifier = modifier,
        containerColor = og.deepNavy,
        contentColor = cs.onSurface
    ) {
        Spacer(modifier = Modifier.height(16.dp))
        OgDestination.entries.forEach { dest ->
            val selected = dest == current
            NavigationRailItem(
                selected = selected,
                onClick = { onSelect(dest) },
                modifier = Modifier.testTag(dest.testTag),
                icon = {
                    Icon(
                        imageVector = if (selected) dest.activeIcon else dest.inactiveIcon,
                        contentDescription = dest.label
                    )
                },
                label = {
                    Text(
                        text = dest.label,
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1
                    )
                },
                colors = NavigationRailItemDefaults.colors(
                    selectedIconColor = og.cyan,
                    selectedTextColor = cs.onSurface,
                    indicatorColor = cs.primary.copy(alpha = 0.22f),
                    unselectedIconColor = og.mutedText,
                    unselectedTextColor = og.mutedText
                )
            )
        }
    }
}

/**
 * Unified Dynamic/Floating Island component foundation for the Three Islands:
 * - Discover Island
 * - Transfer Island
 * - Sharing Island
 * Supports in-app dynamic inline and floating capsule modes. System-wide Android overlay
 * (`SYSTEM_ALERT_WINDOW`) is intentionally NOT implemented in M1.
 */
@Composable
fun OgStatusIsland(
    kind: IslandKind,
    title: String,
    subtitle: String,
    isActive: Boolean,
    floatingMode: Boolean,
    detailLine: String? = null,
    effectsDowngraded: Boolean = false,
    progressFraction: Float? = null,
    expandedContent: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val og = OgTheme.colors
    val cs = MaterialTheme.colorScheme
    val motionTier = MotionPolicy.resolveTier(OgTheme.reducedMotion, effectsDowngraded)
    val reducedMotion = !MotionPolicy.allowsContinuousPulse(motionTier)
    var expanded by remember { mutableStateOf(false) }

    val (icon, accent, tag) = when (kind) {
        IslandKind.DISCOVER -> Triple(
            Icons.Filled.Radar,
            if (isActive) og.cyan else cs.primary,
            "island_discover"
        )
        IslandKind.TRANSFER -> Triple(
            Icons.Filled.SwapVert,
            if (isActive) og.success else cs.primary,
            "island_transfer"
        )
        IslandKind.SHARING -> Triple(
            Icons.Filled.Groups,
            if (isActive) og.warning else og.cyan,
            "island_sharing"
        )
    }

    val pulseAlpha = if (isActive && !reducedMotion) {
        val transition = rememberInfiniteTransition(label = "island_pulse")
        val value by transition.animateFloat(
            initialValue = 0.45f,
            targetValue = 1.0f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1200, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "pulse_alpha"
        )
        value
    } else {
        if (isActive) 1.0f else 0.45f
    }

    val islandShape = RoundedCornerShape(if (floatingMode) 28.dp else 22.dp)

    GlassChromeContainer(
        accentColor = accent,
        shape = islandShape,
        modifier = modifier
            .fillMaxWidth()
            .testTag(tag)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clickable {
                    expanded = !expanded
                    onClick()
                }
                .padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(accent.copy(alpha = 0.18f))
                        .border(1.dp, accent.copy(alpha = pulseAlpha * 0.7f), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(18.dp)
                    )
                }

                Column(modifier = Modifier.weight(1f)) {
                    AnimatedContent(
                        targetState = title,
                        transitionSpec = {
                            if (reducedMotion) {
                                fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                            } else {
                                fadeIn(tween(180)) togetherWith fadeOut(tween(140))
                            }
                        },
                        label = "island_title"
                    ) { text ->
                        Text(
                            text = text,
                            style = MaterialTheme.typography.titleMedium,
                            color = cs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = og.mutedText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                StatusBadge(
                    label = if (floatingMode) "FLOAT" else if (isActive) "LIVE" else "READY",
                    tone = when {
                        isActive && kind == IslandKind.TRANSFER -> StatusTone.SUCCESS
                        isActive -> StatusTone.INFO
                        else -> StatusTone.NEUTRAL
                    }
                )
                if (detailLine != null || expandedContent != null) {
                    Icon(
                        imageVector = if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                        contentDescription = if (expanded) "Collapse island" else "Expand island",
                        tint = og.mutedText,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            if (progressFraction != null && progressFraction >= 0f) {
                Spacer(modifier = Modifier.height(8.dp))
                LinearProgressIndicator(
                    progress = { progressFraction.coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(RoundedCornerShape(4.dp)),
                    color = accent,
                    trackColor = og.inset
                )
            }

            AnimatedVisibility(
                visible = expanded && (detailLine != null || expandedContent != null),
                enter = if (motionTier == com.example.core.motion.MotionTier.REDUCED) {
                    fadeIn(tween(0))
                } else {
                    expandVertically(
                        spring(stiffness = Spring.StiffnessMediumLow)
                    ) + fadeIn(tween(MotionPolicy.effectiveDurationMs(180, motionTier)))
                },
                exit = if (motionTier == com.example.core.motion.MotionTier.REDUCED) {
                    fadeOut(tween(0))
                } else {
                    shrinkVertically() + fadeOut(tween(MotionPolicy.effectiveDurationMs(140, motionTier)))
                }
            ) {
                Column(
                    modifier = Modifier.padding(top = 8.dp, start = 44.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (detailLine != null) {
                        Text(
                            text = detailLine,
                            style = MaterialTheme.typography.labelSmall,
                            color = og.cyan
                        )
                    }
                    expandedContent?.invoke()
                }
            }
        }
    }
}
