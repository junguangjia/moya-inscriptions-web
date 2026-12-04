package com.artvenn.designsystem

import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.VectorPath
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The Settings account icons (A2b) are generated with the other Settings icons from
 * settings-icons.tsx (scripts/android-assets.mjs SETTINGS_ICONS, whose --check catches drift from
 * the Web) and keep the Settings style: 24 x 24, stroke only, 1.75 wide, round caps and joins.
 */
class SettingsAccountIconsTest {
    @Test
    fun theAccountIconsAreStrokedLikeTheGeneratedSettingsIcons() {
        val reference = GeneratedArtVennIcons.chevronRight.single()
        val icons: Map<ImageVector, Int> = mapOf(
            ArtVennSettingsIcons.LockKeyhole to 3,
            ArtVennSettingsIcons.Ban to 2,
            ArtVennSettingsIcons.ShieldCheck to 2,
            ArtVennSettingsIcons.UsersRound to 3,
            ArtVennSettingsIcons.UserRoundPlus to 4,
            ArtVennSettingsIcons.Mail to 2,
            ArtVennSettingsIcons.Smartphone to 2,
            ArtVennSettingsIcons.LogOut to 3,
            ArtVennSettingsIcons.Bookmark to 1,
            ArtVennSettingsIcons.Heart to 1,
        )
        for ((icon, shapes) in icons) {
            assertEquals(icon.name, 24.dp, icon.defaultWidth)
            assertEquals(icon.name, 24f, icon.viewportWidth)
            val paths = icon.root.filterIsInstance<VectorPath>()
            assertEquals(icon.name, shapes, paths.size)
            for (path in paths) {
                assertNull(icon.name, path.fill)
                assertNotNull(icon.name, path.stroke)
                assertEquals(icon.name, reference.strokeWidth, path.strokeLineWidth)
                assertEquals(icon.name, StrokeCap.Round, path.strokeLineCap)
                assertEquals(icon.name, StrokeJoin.Round, path.strokeLineJoin)
            }
        }
    }

    @Test
    fun circlesAndRectsBecomePathsAsTheGeneratorWritesThem() {
        // <circle cx="12" cy="12" r="10" /> and <rect x="2" y="4" width="20" height="16" rx="2" />.
        assertEquals("M2 12a10 10 0 1 0 20 0a10 10 0 1 0 -20 0Z", GeneratedArtVennIcons.ban.first().pathData)
        assertEquals("M4 4H20A2 2 0 0 1 22 6V18A2 2 0 0 1 20 20H4A2 2 0 0 1 2 18V6A2 2 0 0 1 4 4Z", GeneratedArtVennIcons.mail.last().pathData)
        // The palette circle of the generated file, by the same rule.
        assertEquals("M13 6.5a0.5 0.5 0 1 0 1 0a0.5 0.5 0 1 0 -1 0Z", GeneratedArtVennIcons.palette[1].pathData)
    }
}
