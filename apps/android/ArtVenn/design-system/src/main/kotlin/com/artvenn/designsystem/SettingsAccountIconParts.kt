// Hand-written, not generated: the Settings account icons of A2b (列表隐私, 已屏蔽账户, 账号与安全,
// 切换账号, 添加账号, the 邮箱 and 手机号 factor rows, 退出登录 and 退出所有账号, the guest
// 登录后管理账户设置 row, and the 列表隐私 rows). scripts/android-assets.mjs generates
// GeneratedArtVennIcons from a fixed list (SETTINGS_ICONS) and lies outside the Android paths of
// this increment, so these parts were produced with that script's own readSettingsIcon (the same
// circle, rect and line to path conversion and number format) from
// apps/web/features/settings/settings-icons.tsx, in the GeneratedIconPart form. When the script's
// list gains these names, delete this file and point ArtVennSettingsIcons at the generated parts.
//
// The icons carry the notice of their source:
//
// Lucide static SVG subset, vendored solely for settings.
// Upstream: https://github.com/lucide-icons/lucide/tree/5a92b9ba262de5bf10e864219883267672c05db8
// Geometry is unchanged; presentation uses the current ArtVenn color/line weight.
//
// ISC License
//
// Copyright (c) 2026 Lucide Icons and Contributors
//
// Permission to use, copy, modify, and/or distribute this software for any
// purpose with or without fee is hereby granted, provided that the above
// copyright notice and this permission notice appear in all copies.
//
// THE SOFTWARE IS PROVIDED "AS IS" AND THE AUTHOR DISCLAIMS ALL WARRANTIES
// WITH REGARD TO THIS SOFTWARE INCLUDING ALL IMPLIED WARRANTIES OF
// MERCHANTABILITY AND FITNESS. IN NO EVENT SHALL THE AUTHOR BE LIABLE FOR
// ANY SPECIAL, DIRECT, INDIRECT, OR CONSEQUENTIAL DAMAGES OR ANY DAMAGES
// WHATSOEVER RESULTING FROM LOSS OF USE, DATA OR PROFITS, WHETHER IN AN
// ACTION OF CONTRACT, NEGLIGENCE OR OTHER TORTIOUS ACTION, ARISING OUT OF
// OR IN CONNECTION WITH THE USE OR PERFORMANCE OF THIS SOFTWARE.
//
// ---
//
// The following Lucide icons are derived from the Feather project:
//
// airplay, alert-circle, alert-octagon, alert-triangle, aperture, arrow-down-circle, arrow-down-left, arrow-down-right, arrow-down, arrow-left-circle, arrow-left, arrow-right-circle, arrow-right, arrow-up-circle, arrow-up-left, arrow-up-right, arrow-up, at-sign, calendar, cast, check, chevron-down, chevron-left, chevron-right, chevron-up, chevrons-down, chevrons-left, chevrons-right, chevrons-up, circle, clipboard, clock, code, columns, command, compass, corner-down-left, corner-down-right, corner-left-down, corner-left-up, corner-right-down, corner-right-up, corner-up-left, corner-up-right, crosshair, database, divide-circle, divide-square, dollar-sign, download, external-link, feather, frown, hash, headphones, help-circle, info, italic, key, layout, life-buoy, link-2, link, loader, lock, log-in, log-out, maximize, meh, minimize, minimize-2, minus-circle, minus-square, minus, monitor, moon, more-horizontal, more-vertical, move, music, navigation-2, navigation, octagon, pause-circle, percent, plus-circle, plus-square, plus, power, radio, rss, search, server, share, shopping-bag, sidebar, smartphone, smile, square, table-2, tablet, target, terminal, trash-2, trash, triangle, tv, type, upload, x-circle, x-octagon, x-square, x, zoom-in, zoom-out
//
// The MIT License (MIT) (for the icons listed above)
//
// Copyright (c) 2013-present Cole Bemis
//
// Permission is hereby granted, free of charge, to any person obtaining a copy
// of this software and associated documentation files (the "Software"), to deal
// in the Software without restriction, including without limitation the rights
// to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
// copies of the Software, and to permit persons to whom the Software is
// furnished to do so, subject to the following conditions:
//
// The above copyright notice and this permission notice shall be included in all
// copies or substantial portions of the Software.
//
// THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
// IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
// FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
// AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
// LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
// OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
// SOFTWARE.
package com.artvenn.designsystem

import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin

internal object SettingsAccountIconParts {
    /** apps/web/features/settings/settings-icons.tsx (lock-keyhole) */
    val lockKeyhole: List<GeneratedIconPart> =
        listOf(
            GeneratedIconPart("M11 16a1 1 0 1 0 2 0a1 1 0 1 0 -2 0Z", filled = false, strokeWidth = 1.75f, cap = StrokeCap.Round, join = StrokeJoin.Round),
            GeneratedIconPart("M5 10H19A2 2 0 0 1 21 12V20A2 2 0 0 1 19 22H5A2 2 0 0 1 3 20V12A2 2 0 0 1 5 10Z", filled = false, strokeWidth = 1.75f, cap = StrokeCap.Round, join = StrokeJoin.Round),
            GeneratedIconPart("M7 10V7a5 5 0 0 1 10 0v3", filled = false, strokeWidth = 1.75f, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )

    /** apps/web/features/settings/settings-icons.tsx (ban) */
    val ban: List<GeneratedIconPart> =
        listOf(
            GeneratedIconPart("M2 12a10 10 0 1 0 20 0a10 10 0 1 0 -20 0Z", filled = false, strokeWidth = 1.75f, cap = StrokeCap.Round, join = StrokeJoin.Round),
            GeneratedIconPart("M4.929 4.929 19.07 19.071", filled = false, strokeWidth = 1.75f, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )

    /** apps/web/features/settings/settings-icons.tsx (shield-check) */
    val shieldCheck: List<GeneratedIconPart> =
        listOf(
            GeneratedIconPart("M20 13c0 5-3.5 7.5-7.66 8.95a1 1 0 0 1-.67-.01C7.5 20.5 4 18 4 13V6a1 1 0 0 1 1-1c2 0 4.5-1.2 6.24-2.72a1.17 1.17 0 0 1 1.52 0C14.51 3.81 17 5 19 5a1 1 0 0 1 1 1z", filled = false, strokeWidth = 1.75f, cap = StrokeCap.Round, join = StrokeJoin.Round),
            GeneratedIconPart("m9 12 2 2 4-4", filled = false, strokeWidth = 1.75f, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )

    /** apps/web/features/settings/settings-icons.tsx (users-round) */
    val usersRound: List<GeneratedIconPart> =
        listOf(
            GeneratedIconPart("M18 21a8 8 0 0 0-16 0", filled = false, strokeWidth = 1.75f, cap = StrokeCap.Round, join = StrokeJoin.Round),
            GeneratedIconPart("M5 8a5 5 0 1 0 10 0a5 5 0 1 0 -10 0Z", filled = false, strokeWidth = 1.75f, cap = StrokeCap.Round, join = StrokeJoin.Round),
            GeneratedIconPart("M22 20c0-3.37-2-6.5-4-8a5 5 0 0 0-.45-8.3", filled = false, strokeWidth = 1.75f, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )

    /** apps/web/features/settings/settings-icons.tsx (user-round-plus) */
    val userRoundPlus: List<GeneratedIconPart> =
        listOf(
            GeneratedIconPart("M2 21a8 8 0 0 1 13.292-6", filled = false, strokeWidth = 1.75f, cap = StrokeCap.Round, join = StrokeJoin.Round),
            GeneratedIconPart("M5 8a5 5 0 1 0 10 0a5 5 0 1 0 -10 0Z", filled = false, strokeWidth = 1.75f, cap = StrokeCap.Round, join = StrokeJoin.Round),
            GeneratedIconPart("M19 16v6", filled = false, strokeWidth = 1.75f, cap = StrokeCap.Round, join = StrokeJoin.Round),
            GeneratedIconPart("M22 19h-6", filled = false, strokeWidth = 1.75f, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )

    /** apps/web/features/settings/settings-icons.tsx (mail) */
    val mail: List<GeneratedIconPart> =
        listOf(
            GeneratedIconPart("m22 7-8.991 5.727a2 2 0 0 1-2.009 0L2 7", filled = false, strokeWidth = 1.75f, cap = StrokeCap.Round, join = StrokeJoin.Round),
            GeneratedIconPart("M4 4H20A2 2 0 0 1 22 6V18A2 2 0 0 1 20 20H4A2 2 0 0 1 2 18V6A2 2 0 0 1 4 4Z", filled = false, strokeWidth = 1.75f, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )

    /** apps/web/features/settings/settings-icons.tsx (smartphone) */
    val smartphone: List<GeneratedIconPart> =
        listOf(
            GeneratedIconPart("M7 2H17A2 2 0 0 1 19 4V20A2 2 0 0 1 17 22H7A2 2 0 0 1 5 20V4A2 2 0 0 1 7 2Z", filled = false, strokeWidth = 1.75f, cap = StrokeCap.Round, join = StrokeJoin.Round),
            GeneratedIconPart("M12 18h.01", filled = false, strokeWidth = 1.75f, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )

    /** apps/web/features/settings/settings-icons.tsx (log-out) */
    val logOut: List<GeneratedIconPart> =
        listOf(
            GeneratedIconPart("m16 17 5-5-5-5", filled = false, strokeWidth = 1.75f, cap = StrokeCap.Round, join = StrokeJoin.Round),
            GeneratedIconPart("M21 12H9", filled = false, strokeWidth = 1.75f, cap = StrokeCap.Round, join = StrokeJoin.Round),
            GeneratedIconPart("M9 21H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h4", filled = false, strokeWidth = 1.75f, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )

    /** apps/web/features/settings/settings-icons.tsx (bookmark) */
    val bookmark: List<GeneratedIconPart> =
        listOf(
            GeneratedIconPart("M17 3a2 2 0 0 1 2 2v15a1 1 0 0 1-1.496.868l-4.512-2.578a2 2 0 0 0-1.984 0l-4.512 2.578A1 1 0 0 1 5 20V5a2 2 0 0 1 2-2z", filled = false, strokeWidth = 1.75f, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )

    /** apps/web/features/settings/settings-icons.tsx (heart) */
    val heart: List<GeneratedIconPart> =
        listOf(
            GeneratedIconPart("M2 9.5a5.5 5.5 0 0 1 9.591-3.676.56.56 0 0 0 .818 0A5.49 5.49 0 0 1 22 9.5c0 2.29-1.5 4-3 5.5l-5.492 5.313a2 2 0 0 1-3 .019L5 15c-1.5-1.5-3-3.2-3-5.5", filled = false, strokeWidth = 1.75f, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
}
