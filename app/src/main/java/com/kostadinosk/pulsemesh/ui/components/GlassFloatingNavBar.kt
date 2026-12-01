// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.components

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kostadinosk.pulsemesh.ui.theme.LocalGlassTokens
import com.kostadinosk.pulsemesh.ui.theme.LocalPulseTokens
import com.kostadinosk.pulsemesh.ui.theme.glass

data class GlassNavDestination(
    val index: Int,
    val label: String,
    val icon: ImageVector,
    val badgeCount: Int = 0
)

/**
 * Floating translucent capsule navigation bar (Task 4):
 * - Uses shared `Modifier.glass(...)` (AGSL lens 33+ -> RenderEffect blur 31-32 -> gradient 24-30)
 * - Shrinks smoothly when [isCompact] is true (e.g. while scrolling)
 * - Spring-morphing selection pill between tabs (instant when `reduceMotion` is on)
 * - Concentric inner radius (`outer - padding`) and >= 48dp touch targets for every tab
 */
@Composable
fun GlassFloatingNavBar(
    destinations: List<GlassNavDestination>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    isCompact: Boolean = false,
    modifier: Modifier = Modifier
) {
    if (destinations.isEmpty()) return
    val tokens = LocalPulseTokens.current
    val glass = LocalGlassTokens.current
    val p = tokens.palette
    val reduceMotion = glass.motion.reduceMotion

    val outerRadius = glass.cornerRadii.pill
    val innerPadding = 6.dp
    val capsuleHeight by animateDpAsState(
        targetValue = if (isCompact) 52.dp else 64.dp,
        animationSpec = if (reduceMotion) tween(0) else spring(
            dampingRatio = glass.motion.springDamping,
            stiffness = glass.motion.springStiffness
        ),
        label = "glass_nav_height"
    )
    val clampedSelected = selectedIndex.coerceIn(0, destinations.lastIndex)

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .height(capsuleHeight)
            .glass(
                shape = RoundedCornerShape(outerRadius),
                cornerRadius = 32.dp,
                allowBlur = true
            )
            .padding(innerPadding)
            .testTag("glass_floating_nav_bar")
    ) {
        val tabWidth = maxWidth / destinations.size
        val indicatorOffset by animateDpAsState(
            targetValue = tabWidth * clampedSelected,
            animationSpec = if (reduceMotion) tween(0) else spring(
                dampingRatio = glass.motion.springDamping,
                stiffness = glass.motion.springStiffness
            ),
            label = "glass_nav_indicator"
        )

        // Concentric morphing selection pill
        Box(
            modifier = Modifier
                .offset(x = indicatorOffset)
                .width(tabWidth)
                .fillMaxHeight()
                .clip(RoundedCornerShape(glass.cornerRadii.pill))
                .background(tokens.accentPrimary.copy(alpha = if (p.isLight) 0.22f else 0.28f))
        )

        Row(
            modifier = Modifier.fillMaxWidth().fillMaxHeight(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            destinations.forEachIndexed { idx, dest ->
                val isSelected = idx == clampedSelected
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(glass.cornerRadii.pill))
                        .semantics { selected = isSelected }
                        .clickable(role = Role.Tab) { onSelect(dest.index) }
                        .testTag("glass_nav_tab_${dest.index}")
                ) {
                    Icon(
                        imageVector = dest.icon,
                        contentDescription = dest.label,
                        tint = if (isSelected) tokens.accentPrimary else p.textPrimary.copy(alpha = 0.78f),
                        modifier = Modifier.size(if (isCompact) 22.dp else 20.dp)
                    )
                    if (!isCompact) {
                        Text(
                            text = dest.label,
                            color = if (isSelected) p.textPrimary else p.textSecondary,
                            fontSize = 10.sp,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}
