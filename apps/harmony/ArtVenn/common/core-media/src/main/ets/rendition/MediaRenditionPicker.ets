import {
  CatalogMediaItem,
  MediaRendition,
  mediaCacheIdentity,
  resolveBackendMediaUrl
} from '@artvenn/core-model';

export type MediaSlotPurpose =
  | 'feed_thumb'
  | 'feed_stage'
  | 'grid_card'
  | 'viewer_fit'
  | 'viewer_zoom';

export interface SelectedMediaRendition {
  readonly resolvedUrl: string;
  readonly cacheKey: string;
  readonly width: number;
  readonly height: number;
  readonly isFullOriginal: boolean;
}

/**
 * Picks the tightest safe rendition covering `targetWidthPx` under HP4 and HD6:
 * - Feed / grid / fitted viewer slots NEVER pick the full original `media.src`
 *   when backend renditions exist.
 * - Under slow-network degradation, feed/grid slots drop to the smallest rendition.
 * - Only `viewer_zoom` promotes to the largest rendition / original `full` source.
 */
export function pickRenditionForSlot(
  media: CatalogMediaItem,
  targetWidthPx: number,
  purpose: MediaSlotPurpose,
  slowNetworkDegraded: boolean,
  backendOrigin: string,
  allowLoopbackHttp: boolean
): SelectedMediaRendition | null {
  const safeTarget = Math.max(120, Math.round(targetWidthPx));
  const sorted = media.renditions.slice().sort((a: MediaRendition, b: MediaRendition) => a.width - b.width);

  if (purpose === 'viewer_zoom') {
    const resolvedFull = resolveBackendMediaUrl(media.src, backendOrigin, allowLoopbackHttp);
    if (resolvedFull !== null) {
      return {
        resolvedUrl: resolvedFull,
        cacheKey: mediaCacheIdentity(resolvedFull),
        width: media.width,
        height: media.height,
        isFullOriginal: true
      };
    }
    if (sorted.length > 0) {
      const largest = sorted[sorted.length - 1];
      const resolvedLargest = resolveBackendMediaUrl(largest.src, backendOrigin, allowLoopbackHttp);
      if (resolvedLargest !== null) {
        return {
          resolvedUrl: resolvedLargest,
          cacheKey: mediaCacheIdentity(resolvedLargest),
          width: largest.width,
          height: largest.height,
          isFullOriginal: true
        };
      }
    }
    return null;
  }

  if (sorted.length > 0) {
    let chosen: MediaRendition = sorted[sorted.length - 1];
    if (slowNetworkDegraded && (purpose === 'feed_thumb' || purpose === 'feed_stage' || purpose === 'grid_card')) {
      chosen = sorted[0];
    } else {
      for (let i = 0; i < sorted.length; i++) {
        if (sorted[i].width >= safeTarget) {
          chosen = sorted[i];
          break;
        }
      }
    }
    const resolved = resolveBackendMediaUrl(chosen.src, backendOrigin, allowLoopbackHttp);
    if (resolved !== null) {
      return {
        resolvedUrl: resolved,
        cacheKey: mediaCacheIdentity(resolved),
        width: chosen.width,
        height: chosen.height,
        isFullOriginal: false
      };
    }
  }

  // Fallback when Backend returned only `src` without a rendition list.
  const fallback = resolveBackendMediaUrl(media.src, backendOrigin, allowLoopbackHttp);
  if (fallback === null) {
    return null;
  }
  return {
    resolvedUrl: fallback,
    cacheKey: mediaCacheIdentity(fallback),
    width: media.width,
    height: media.height,
    isFullOriginal: false
  };
}

/**
 * HD2 Discover calligraphy-mode stage rule: image height follows the first
 * picture, clamped to a height/width ratio of 1.0..1.25.
 */
export function clampDiscoverStageAspectRatio(mediaWidth: number, mediaHeight: number): number {
  if (!Number.isFinite(mediaWidth) || !Number.isFinite(mediaHeight) || mediaWidth <= 0 || mediaHeight <= 0) {
    return 1.0;
  }
  const heightOverWidth = mediaHeight / mediaWidth;
  if (heightOverWidth < 1.0) {
    return 1.0;
  }
  if (heightOverWidth > 1.25) {
    return 1.25;
  }
  return heightOverWidth;
}
