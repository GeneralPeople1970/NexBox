package com.nexbox.app.ui.theme

import androidx.compose.ui.graphics.Color

/**
 * NexBox 配色调色板。
 *
 * 本文件是 Compose 侧的唯一色源，必须与 `res/values/colors.xml` +
 * `res/values-night/colors.xml`（XML 侧镜像）保持同步修改。
 *
 * 覆盖完整的 Material 3 角色集：缺失角色会静默回退到 Material 库默认色，
 * 导致界面混入两套视觉语言——这正是此前 `surfaceContainerHigh` 看起来不对的原因。
 */

// ---------- Light ----------
val NexBoxLightPrimary = Color(0xFF0061A4)
val NexBoxLightOnPrimary = Color(0xFFFFFFFF)
val NexBoxLightPrimaryContainer = Color(0xFFD1E4FF)
val NexBoxLightOnPrimaryContainer = Color(0xFF001D36)

val NexBoxLightSecondary = Color(0xFF535F70)
val NexBoxLightOnSecondary = Color(0xFFFFFFFF)
val NexBoxLightSecondaryContainer = Color(0xFFD7E3F7)
val NexBoxLightOnSecondaryContainer = Color(0xFF101C2B)

val NexBoxLightTertiary = Color(0xFF6B5778)
val NexBoxLightOnTertiary = Color(0xFFFFFFFF)
val NexBoxLightTertiaryContainer = Color(0xFFF2DAFF)
val NexBoxLightOnTertiaryContainer = Color(0xFF251431)

val NexBoxLightError = Color(0xFFBA1A1A)
val NexBoxLightOnError = Color(0xFFFFFFFF)
val NexBoxLightErrorContainer = Color(0xFFFFDAD6)
val NexBoxLightOnErrorContainer = Color(0xFF410002)

val NexBoxLightBackground = Color(0xFFF8FDFF)
val NexBoxLightOnBackground = Color(0xFF001F2A)
val NexBoxLightSurface = Color(0xFFF8FDFF)
val NexBoxLightOnSurface = Color(0xFF001F2A)
val NexBoxLightSurfaceVariant = Color(0xFFDFE2EB)
val NexBoxLightOnSurfaceVariant = Color(0xFF43474E)

val NexBoxLightOutline = Color(0xFF73777F)
val NexBoxLightOutlineVariant = Color(0xFFC3C6CF)
val NexBoxLightScrim = Color(0xFF000000)

val NexBoxLightInverseSurface = Color(0xFF003544)
val NexBoxLightInverseOnSurface = Color(0xFFC9E6F5)
val NexBoxLightInversePrimary = Color(0xFF9ECAFF)

val NexBoxLightSurfaceDim = Color(0xFFD8DAE0)
val NexBoxLightSurfaceBright = Color(0xFFF8FDFF)
val NexBoxLightSurfaceContainerLowest = Color(0xFFFFFFFF)
val NexBoxLightSurfaceContainerLow = Color(0xFFF2F3FA)
val NexBoxLightSurfaceContainer = Color(0xFFECEEF4)
val NexBoxLightSurfaceContainerHigh = Color(0xFFE6E8EE)
val NexBoxLightSurfaceContainerHighest = Color(0xFFE1E2E8)

// ---------- Dark ----------
val NexBoxDarkPrimary = Color(0xFF9ECAFF)
val NexBoxDarkOnPrimary = Color(0xFF003258)
val NexBoxDarkPrimaryContainer = Color(0xFF00497D)
val NexBoxDarkOnPrimaryContainer = Color(0xFFD1E4FF)

val NexBoxDarkSecondary = Color(0xFFBBC7DB)
val NexBoxDarkOnSecondary = Color(0xFF253140)
val NexBoxDarkSecondaryContainer = Color(0xFF3B4858)
val NexBoxDarkOnSecondaryContainer = Color(0xFFD7E3F7)

val NexBoxDarkTertiary = Color(0xFFD6BEE4)
val NexBoxDarkOnTertiary = Color(0xFF3B2948)
val NexBoxDarkTertiaryContainer = Color(0xFF523F5F)
val NexBoxDarkOnTertiaryContainer = Color(0xFFF2DAFF)

val NexBoxDarkError = Color(0xFFFFB4AB)
val NexBoxDarkOnError = Color(0xFF690005)
val NexBoxDarkErrorContainer = Color(0xFF93000A)
val NexBoxDarkOnErrorContainer = Color(0xFFFFDAD6)

val NexBoxDarkBackground = Color(0xFF001F2A)
val NexBoxDarkOnBackground = Color(0xFFBFE8FF)
val NexBoxDarkSurface = Color(0xFF001F2A)
val NexBoxDarkOnSurface = Color(0xFFBFE8FF)
val NexBoxDarkSurfaceVariant = Color(0xFF43474E)
val NexBoxDarkOnSurfaceVariant = Color(0xFFC3C6CF)

val NexBoxDarkOutline = Color(0xFF8D9199)
val NexBoxDarkOutlineVariant = Color(0xFF43474E)
val NexBoxDarkScrim = Color(0xFF000000)

val NexBoxDarkInverseSurface = Color(0xFFBFE8FF)
val NexBoxDarkInverseOnSurface = Color(0xFF003544)
val NexBoxDarkInversePrimary = Color(0xFF0061A4)

val NexBoxDarkSurfaceDim = Color(0xFF001F2A)
val NexBoxDarkSurfaceBright = Color(0xFF265766)
val NexBoxDarkSurfaceContainerLowest = Color(0xFF00141D)
val NexBoxDarkSurfaceContainerLow = Color(0xFF00202B)
val NexBoxDarkSurfaceContainer = Color(0xFF042530)
val NexBoxDarkSurfaceContainerHigh = Color(0xFF102F3B)
val NexBoxDarkSurfaceContainerHighest = Color(0xFF1B3A46)
