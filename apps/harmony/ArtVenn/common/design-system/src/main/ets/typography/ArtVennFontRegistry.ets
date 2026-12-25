import { HARMONY_TYPOGRAPHY } from '../tokens/GeneratedHarmonyTokens';

export type ArtVennFontRole = 'editorial' | 'interface';

export interface EditorialFontDescriptor {
  readonly familyName: string;
  readonly familySrc: string;
  readonly licenseVerifiedCommercial: boolean;
  readonly hairlineBoldStrokeEm: number;
}

/**
 * Single-point editorial serif font descriptor (HD3).
 * Defaults to free-commercial Source Han Serif SC; if a commercial license for
 * another serif typeface is later confirmed by the Owner, swap here once.
 */
export const DEFAULT_EDITORIAL_FONT: EditorialFontDescriptor = {
  familyName: 'ArtVennSourceHanSerifSC',
  familySrc: 'rawfile/fonts/SourceHanSerifSC-Regular.otf',
  licenseVerifiedCommercial: true,
  hairlineBoldStrokeEm: HARMONY_TYPOGRAPHY.hairlineBoldStrokeEm
};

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
