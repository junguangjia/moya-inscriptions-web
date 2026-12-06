package com.artvenn.reading.media

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

// Crop geometry for the profile background (B32) and the avatar (B31), ported from
// apps/web/features/authors/profile-cover.ts (COVER_ASPECT, REFERENCE_HEADERS, COVER_SAFE_RECT,
// deviceForWidth, coverWindow, guidesFor, isLowResolution, sameCoverArea), the zoom rules of
// apps/web/features/authors/crop-gestures.ts and the square check of
// apps/web/features/authors/avatar-image.ts (`avatarCanvas`). Header boxes are CSS pixels, read as
// dp; crop areas are percentages of the bounded source, as the Web's cropper reports them.

/** A rectangle in fractions (0–1) of the master or of a header window. */
public data class CoverRect(
    public val x: Double,
    public val y: Double,
    public val width: Double,
    public val height: Double,
)

/** A rectangle in pixels (dp) of a header box. */
public data class PixelRect(
    public val x: Double,
    public val y: Double,
    public val width: Double,
    public val height: Double,
)

/** The avatar circle of a header, [size] across. */
public data class HeaderAvatar(public val x: Double, public val y: Double, public val size: Double)

/** The display name's line box and font size. */
public data class HeaderName(public val x: Double, public val y: Double, public val size: Double)

/**
 * A profile header (the cover box) laid out with a photo; the other members are relative to its
 * top-left corner. [panelTop] is where the identity panel's fade starts; [controls] are the round
 * controls over the cover (top-bar icons and the owner's pencil).
 */
public data class HeaderBox(
    public val width: Double,
    public val height: Double,
    public val panelTop: Double,
    public val avatar: HeaderAvatar,
    public val name: HeaderName,
    public val controls: List<PixelRect>,
)

/** The cover preview tabs 手机 and 电脑. */
public enum class CoverDevice { PHONE, DESKTOP }

/** [window] is the master region a header shows; the rest are fractions of that header. */
public data class CoverGuides(
    public val window: CoverRect,
    public val panelTop: Double,
    public val avatar: CoverRect,
    public val name: HeaderName,
    public val controls: List<CoverRect>,
)

/** A crop as the cropper reports it, in percent (0–100) of the source. */
public data class CropArea(
    public val x: Double,
    public val y: Double,
    public val width: Double,
    public val height: Double,
) {
    public companion object {
        public val FULL: CropArea = CropArea(0.0, 0.0, 100.0, 100.0)
    }
}

/** A rectangle in source pixels: what an export draws from. */
public data class SourceRect(
    public val x: Double,
    public val y: Double,
    public val width: Double,
    public val height: Double,
)

public object CoverGeometry {
    /** COVER_ASPECT: the saved master is 4:3, top-anchored on every header. */
    public const val ASPECT: Double = 4.0 / 3.0

    /** COVER_LOW_RESOLUTION_WIDTH: below this many source pixels across, a wide screen upscales. */
    public const val LOW_RESOLUTION_WIDTH: Double = 1024.0

    /** Below this window width (dp) the default preview tab is 手机. */
    public const val DESKTOP_MIN_WIDTH: Double = 768.0

    /**
     * COVER_SAFE_RECT: visible, clear of the top-bar icons and the pencil, and above the identity
     * panel on every measured header.
     */
    public val SAFE_RECT: CoverRect = CoverRect(0.34, 0.16, 0.32, 0.23)

    /** REFERENCE_HEADERS.phone: the owner's header with a one-line bio at 390 × 844. */
    public val PHONE_HEADER: HeaderBox = HeaderBox(
        width = 390.0,
        height = 844.0,
        panelTop = 477.6,
        avatar = HeaderAvatar(16.0, 573.6, 80.0),
        name = HeaderName(108.0, 587.7, 24.0),
        controls = listOf(
            PixelRect(12.0, 4.0, 44.0, 44.0),
            PixelRect(334.0, 4.0, 44.0, 44.0),
            PixelRect(334.0, 56.0, 44.0, 44.0),
        ),
    )

    /** REFERENCE_HEADERS.desktop: 960 × 800, which the 电脑 tab always uses (A2b ruling 24). */
    public val DESKTOP_HEADER: HeaderBox = HeaderBox(
        width = 960.0,
        height = 800.0,
        panelTop = 433.6,
        avatar = HeaderAvatar(16.0, 529.6, 80.0),
        name = HeaderName(108.0, 538.9, 32.0),
        controls = listOf(PixelRect(904.0, 56.0, 44.0, 44.0)),
    )

    public fun referenceHeader(device: CoverDevice): HeaderBox = when (device) {
        CoverDevice.PHONE -> PHONE_HEADER
        CoverDevice.DESKTOP -> DESKTOP_HEADER
    }

    /** `deviceForWidth`: the default tab for a window [width] wide. */
    public fun deviceForWidth(width: Double): CoverDevice = if (width < DESKTOP_MIN_WIDTH) CoverDevice.PHONE else CoverDevice.DESKTOP

    /** `coverWindow`: the master region a header of [aspect] (width / height) shows. */
    public fun window(aspect: Double, master: Double = ASPECT): CoverRect {
        if (!(aspect > 0)) return CoverRect(0.0, 0.0, 1.0, 1.0)
        if (aspect <= master) {
            val width = aspect / master
            return CoverRect((1 - width) / 2, 0.0, width, 1.0)
        }
        return CoverRect(0.0, 0.0, 1.0, master / aspect)
    }

    /** `guidesFor`: the header as fractions of itself (sizes across are of its width). */
    public fun guidesFor(header: HeaderBox): CoverGuides {
        val width = header.width
        val height = header.height
        fun fraction(rect: PixelRect) = CoverRect(rect.x / width, rect.y / height, rect.width / width, rect.height / height)
        return CoverGuides(
            window = window(width / height),
            panelTop = header.panelTop / height,
            avatar = fraction(PixelRect(header.avatar.x, header.avatar.y, header.avatar.size, header.avatar.size)),
            name = HeaderName(header.name.x / width, header.name.y / height, header.name.size / width),
            controls = header.controls.map(::fraction),
        )
    }

    /** `isLowResolution`: the crop is narrower than [LOW_RESOLUTION_WIDTH] source pixels. */
    public fun isLowResolution(area: CropArea, sourceWidth: Double): Boolean =
        (area.width / 100) * sourceWidth < LOW_RESOLUTION_WIDTH

    /** `sameCoverArea`: the same crop within ±1 source pixel on every edge (cropper re-reports). */
    public fun sameArea(a: CropArea, b: CropArea, sourceWidth: Double, sourceHeight: Double): Boolean =
        abs(a.x - b.x) * sourceWidth <= 100 &&
            abs(a.width - b.width) * sourceWidth <= 100 &&
            abs(a.y - b.y) * sourceHeight <= 100 &&
            abs(a.height - b.height) * sourceHeight <= 100

    /**
     * The export's source rectangle (`exportProfileCover`): [area] mapped onto the bounded source
     * pixels, clamped at its edges; null (the export error) when less than one pixel remains.
     */
    public fun sourceRect(area: CropArea, sourceWidth: Double, sourceHeight: Double): SourceRect? {
        val rect = clampedRect(area, sourceWidth, sourceHeight)
        return rect.takeIf { it.width >= 1 && it.height >= 1 }
    }

    internal fun clampedRect(area: CropArea, sourceWidth: Double, sourceHeight: Double): SourceRect {
        val x = max(0.0, (area.x / 100) * sourceWidth)
        val y = max(0.0, (area.y / 100) * sourceHeight)
        return SourceRect(
            x = x,
            y = y,
            width = min(sourceWidth - x, (area.width / 100) * sourceWidth),
            height = min(sourceHeight - y, (area.height / 100) * sourceHeight),
        )
    }
}

public object AvatarCrop {
    /** The avatar export is a square PNG this many pixels across (A2b ruling 22). */
    public const val EXPORT_SIZE: Int = 512

    /**
     * `avatarCanvas`'s checks: the source rectangle of a square crop, allowing one pixel plus one
     * percent for the cropper's rounding; null means 「裁剪区域尚未就绪，请重试」.
     */
    public fun sourceRect(area: CropArea, sourceWidth: Double, sourceHeight: Double): SourceRect? {
        val values = listOf(area.x, area.y, area.width, area.height)
        if (!values.all(Double::isFinite) || !(sourceWidth > 0 && sourceHeight > 0) || area.width <= 0 || area.height <= 0) {
            return null
        }
        val rect = CoverGeometry.clampedRect(area, sourceWidth, sourceHeight)
        if (!(rect.width >= 1 && rect.height >= 1) || abs(rect.width - rect.height) > 1 + max(rect.width, rect.height) * 0.01) {
            return null
        }
        return rect
    }
}

/** The editors' keyboard fallbacks: `+`/`=`, `-`/`_` and `0`. */
public enum class CropKey { ZOOM_IN, ZOOM_OUT, RESET }

/**
 * The shared crop surface's position and zoom (`useCropGestures`): zoom from 1 to [maxZoom] with no
 * slider. Changes the author makes are refused while [blocked] (saving, or the caller holds the
 * frame); layout re-reports ([reported]) always apply. [x] and [y] are the cropper's offset.
 */
public data class CropFrame(
    public val x: Double = 0.0,
    public val y: Double = 0.0,
    public val zoom: Double = MIN_ZOOM,
    public val maxZoom: Double = MAX_ZOOM,
) {
    public companion object {
        public const val MIN_ZOOM: Double = 1.0

        /** CROP_MAX_ZOOM. */
        public const val MAX_ZOOM: Double = 3.0

        /** ZOOM_STEP of one key press. */
        public const val ZOOM_STEP: Double = 0.1

        /** The cropper's `keyboardStep`: one arrow press moves the photo this many pixels. */
        public const val KEYBOARD_STEP_PX: Double = 8.0
    }

    /** Centred at zoom 1 (`pristine`). */
    public val isPristine: Boolean get() = zoom == MIN_ZOOM && x == 0.0 && y == 0.0

    /** 「已放大到最大」 shows from the shared maximum on. */
    public val showsMaxZoomNote: Boolean get() = zoom >= MAX_ZOOM

    /** `changeZoom`: the author's zoom, clamped to 1…[maxZoom]. */
    public fun zoomedTo(value: Double, blocked: Boolean = false): CropFrame =
        if (blocked) this else copy(zoom = min(maxZoom, max(MIN_ZOOM, value)))

    /** The author's drag. */
    public fun movedTo(x: Double, y: Double, blocked: Boolean = false): CropFrame =
        if (blocked) this else copy(x = x, y = y)

    public fun key(key: CropKey, blocked: Boolean = false): CropFrame = when (key) {
        CropKey.ZOOM_IN -> zoomedTo(zoom + ZOOM_STEP, blocked)
        CropKey.ZOOM_OUT -> zoomedTo(zoom - ZOOM_STEP, blocked)
        CropKey.RESET -> reset(blocked)
    }

    /** 还原: back to the centre at zoom 1, unless blocked. */
    public fun reset(blocked: Boolean = false): CropFrame = if (blocked) this else restarted()

    /** A new photo, frame or aspect: centred at zoom 1, whatever the author's input may do now. */
    public fun restarted(): CropFrame = copy(x = 0.0, y = 0.0, zoom = MIN_ZOOM)

    /** The cropper's own re-report after layout; it applies while blocked too. */
    public fun reported(x: Double, y: Double, zoom: Double): CropFrame =
        copy(x = x, y = y, zoom = min(maxZoom, max(MIN_ZOOM, zoom)))
}
