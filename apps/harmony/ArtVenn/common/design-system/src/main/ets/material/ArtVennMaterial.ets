import {
  HARMONY_MATERIAL,
  HarmonyPalette,
  resolveHarmonyPalette
} from '../tokens/GeneratedHarmonyTokens';

export type MaterialDegradationTier = 'BLUR' | 'FALLBACK' | 'HIGH_CONTRAST';
export type GlassElevationLevel = 'subtle' | 'regular' | 'prominent';

export interface MaterialEnvironmentFlags {
  readonly isDark: boolean;
  readonly highContrastEnabled: boolean;
  readonly reducedTransparency: boolean;
  readonly lowRamDevice: boolean;
  readonly glassBlurAllowed: boolean;
}

export interface ResolvedGlassSurface {
  readonly tier: MaterialDegradationTier;
  readonly blurRadiusVp: number;
  readonly backgroundColor: string;
  readonly borderColor: string;
  readonly surfaceOpacity: number;
}

/**
 * Three-tier HDS material degradation policy (HD11):
 * HIGH_CONTRAST -> opaque raised surface + strong hairline border (>=4.5:1)
 * FALLBACK      -> opaque raised surface + subtle rule border (low-RAM / budget / reduced transparency)
 * BLUR          -> HDS translucent backdrop blur using canonical blur/opacity tokens
 */
export function resolveMaterialTier(flags: MaterialEnvironmentFlags): MaterialDegradationTier {
  if (flags.highContrastEnabled) {
    return 'HIGH_CONTRAST';
  }
  if (flags.reducedTransparency || flags.lowRamDevice || !flags.glassBlurAllowed) {
    return 'FALLBACK';
  }
  return 'BLUR';
}

export function resolveGlassSurface(
  level: GlassElevationLevel,
  flags: MaterialEnvironmentFlags
): ResolvedGlassSurface {
  const palette: HarmonyPalette = resolveHarmonyPalette(flags.isDark);
  const tier: MaterialDegradationTier = resolveMaterialTier(flags);

  if (tier === 'HIGH_CONTRAST') {
    return {
      tier,
      blurRadiusVp: 0,
      backgroundColor: palette.raised,
      borderColor: palette.borderStrong,
      surfaceOpacity: 1.0
    };
  }

  if (tier === 'FALLBACK') {
    return {
      tier,
      blurRadiusVp: 0,
      backgroundColor: palette.raised,
      borderColor: palette.borderRule,
      surfaceOpacity: 1.0
    };
  }

  if (level === 'subtle') {
    return {
      tier,
      blurRadiusVp: HARMONY_MATERIAL.blurSubtleVp,
      backgroundColor: palette.raised,
      borderColor: palette.borderRule,
      surfaceOpacity: HARMONY_MATERIAL.opacitySubtle
    };
  }
  if (level === 'prominent') {
    return {
      tier,
      blurRadiusVp: HARMONY_MATERIAL.blurProminentVp,
      backgroundColor: palette.raised,
      borderColor: palette.borderDefault,
      surfaceOpacity: HARMONY_MATERIAL.opacityProminent
    };
  }
  return {
    tier,
    blurRadiusVp: HARMONY_MATERIAL.blurRegularVp,
    backgroundColor: palette.raised,
    borderColor: palette.borderRule,
    surfaceOpacity: HARMONY_MATERIAL.opacityRegular
  };
}
