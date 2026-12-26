import { HARMONY_TYPOGRAPHY } from '../tokens/GeneratedHarmonyTokens';

export type ArtVennFontRole = 'editorial' | 'interface';

export interface EditorialFontDescriptor {
  readonly familyName: string;
  readonly familySrc: string;
  readonly licenseVerifiedCommercial: boolean;
  readonly hairlineBoldStrokeEm: number;
}

/**
 * Single-point editorial serif font descriptor (HD3, updated per explicit Owner instruction
 * to match iOS `京華老宋体` / `KingHwa_OldSong` v2.002).
 * `licenseVerifiedCommercial` remains false until separately confirmed prior to AppGallery release (`S3`/`S4`).
 */
export const DEFAULT_EDITORIAL_FONT: EditorialFontDescriptor = {
  familyName: 'KingHwa_OldSong',
  familySrc: 'rawfile/fonts/KingHwa_OldSong.ttf',
  licenseVerifiedCommercial: false,
  hairlineBoldStrokeEm: HARMONY_TYPOGRAPHY.hairlineBoldStrokeEm
};

export const FALLBACK_EDITORIAL_FONT_PATHS: ReadonlyArray<string> = [
  'rawfile/fonts/KingHwa_OldSong.ttf',
  'file:///system/fonts/ShuS-SC.ttf',
  'file:///system/fonts/NotoSerifCJK-Regular.ttc'
];

export const INTERFACE_FONT_FAMILY: string = 'HarmonyOS Sans';

export class ArtVennFontRegistry {
  private static activeEditorial: EditorialFontDescriptor = DEFAULT_EDITORIAL_FONT;
  private static registeredOnSystem: boolean = false;

  static getEditorialFont(): EditorialFontDescriptor {
    return ArtVennFontRegistry.activeEditorial;
  }

  static resolveFamily(role: ArtVennFontRole): string {
    if (role === 'interface') {
      return INTERFACE_FONT_FAMILY;
    }
    return ArtVennFontRegistry.registeredOnSystem
      ? ArtVennFontRegistry.activeEditorial.familyName
      : 'serif';
  }

  /**
   * Formats the resolved family stack for W3C CSS Canvas `ctx.font` assignments,
   * quoting multi-word or CJK family names (e.g. `"书宋-简"`, `"Noto Serif CJK JP"`).
   */
  static resolveCanvasFamily(role: ArtVennFontRole): string {
    const raw = ArtVennFontRegistry.resolveFamily(role);
    const parts = raw.split(',');
    const formatted: string[] = [];
    for (let i = 0; i < parts.length; i++) {
      const familyEntry = parts[i].trim().replace(/^["']+|["']+$/g, '');
      if (familyEntry.length === 0) {
        continue;
      }
      const isGeneric =
        familyEntry === 'serif' || familyEntry === 'sans-serif' || familyEntry === 'monospace';
      const needsQuotes = !isGeneric && !/^[A-Za-z0-9_-]+$/.test(familyEntry);
      formatted.push(needsQuotes ? `"${familyEntry}"` : familyEntry);
    }
    return formatted.length > 0 ? formatted.join(', ') : 'serif';
  }

  /**
   * Computes the hairline stroke width (vp/fp) matching the 0.003em emphasis
   * rule so editorial titles gain crisp calligraphic weight without synthetic
   * heavy bolding.
   */
  static computeHairlineStrokeFp(fontSizeFp: number): number {
    if (!Number.isFinite(fontSizeFp) || fontSizeFp <= 0) {
      return 0;
    }
    return Math.round(fontSizeFp * ArtVennFontRegistry.activeEditorial.hairlineBoldStrokeEm * 10000) / 10000;
  }

  /**
   * Builds a subtle horizontal 0.003em stroke-spread ShadowOptions for SongBold
   * display titles (zero blur radius, sub-pixel horizontal ink spread).
   */
  static computeHairlineShadow(fontSizeFp: number, colorHex: string): ShadowOptions {
    const pxOffset = Math.max(0.2, Math.round(ArtVennFontRegistry.computeHairlineStrokeFp(fontSizeFp) * 3.125 * 100) / 100);
    return {
      radius: 0.1,
      color: colorHex,
      offsetX: pxOffset,
      offsetY: 0
    };
  }

  static setEditorialFontOverride(descriptor: EditorialFontDescriptor): void {
    ArtVennFontRegistry.activeEditorial = descriptor;
    ArtVennFontRegistry.registeredOnSystem = false;
  }

  static markRegistered(registered: boolean): void {
    ArtVennFontRegistry.registeredOnSystem = registered;
  }

  static resetToDefault(): void {
    ArtVennFontRegistry.activeEditorial = DEFAULT_EDITORIAL_FONT;
    ArtVennFontRegistry.registeredOnSystem = false;
  }
}
