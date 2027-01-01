import {
  ArticleInlineColor,
  ArticleInlineContent,
  ArticleTextStyles,
  isSafeExternalLinkUrl
} from '@artvenn/core-model';
import { normalizeInlineRuns } from '@artvenn/article-editor';
import { HarmonyPalette } from '@artvenn/design-system';

export interface RichSpanDescriptor {
  readonly text: string;
  readonly bold: boolean;
  readonly italic: boolean;
  readonly underline: boolean;
  readonly textColor: ArticleInlineColor;
  readonly backgroundColor: ArticleInlineColor;
  readonly href: string | undefined;
}

export interface RawRichSpanReadback {
  readonly value: string;
  readonly fontWeight: number;
  readonly isItalic: boolean;
  readonly isUnderlined: boolean;
  readonly fontColorHex: string;
  readonly bgColorHex: string;
  readonly url: string;
}

/** Canonical hex color for BlockNote v1 `textColor` in Light/Dark ArtVenn palettes. */
export function resolveArticleTextColorHex(
  color: ArticleInlineColor | undefined,
  palette: HarmonyPalette,
  isDark: boolean
): string {
  if (color === 'red') {
    return palette.seal;
  }
  if (color === 'gray') {
    return palette.inkThird;
  }
  if (color === 'brown') {
    return isDark ? '#C49A76' : '#7A5438';
  }
  return palette.ink;
}

/** Canonical hex highlight background for BlockNote v1 `backgroundColor`. */
export function resolveArticleHighlightHex(
  color: ArticleInlineColor | undefined,
  palette: HarmonyPalette,
  isDark: boolean
): string {
  if (color === 'red') {
    return palette.sealWash;
  }
  if (color === 'gray') {
    return palette.slot;
  }
  if (color === 'brown') {
    return isDark ? '#3F3328' : '#EFE4D4';
  }
  return '#00000000';
}

function normalizeColorHex(raw: string): string {
  const s = raw.trim().toUpperCase();
  if (!s.startsWith('#')) {
    return '';
  }
  // HarmonyOS RichEditorTextStyleResult may return #AARRGGBB (8 hex digits) or #RRGGBB (6 hex digits)
  if (s.length === 9) {
    if (s.startsWith('#00')) {
      return '#00000000';
    }
    return `#${s.slice(3)}`;
  }
  if (s.length === 7) {
    return s;
  }
  return '';
}

/** Reverse-maps a HarmonyOS `RichEditor` span color string back to a canonical BlockNote v1 color token. */
export function matchArticleTextColorToken(
  rawColor: string,
  palette: HarmonyPalette,
  isDark: boolean
): ArticleInlineColor {
  const norm = normalizeColorHex(rawColor);
  if (norm.length === 0) {
    return 'default';
  }
  if (norm === normalizeColorHex(palette.seal) || norm === '#B34A32' || norm === '#CE6F54') {
    return 'red';
  }
  if (norm === normalizeColorHex(palette.inkThird) || norm === '#716A5F' || norm === '#91897D') {
    return 'gray';
  }
  if (norm === normalizeColorHex(isDark ? '#C49A76' : '#7A5438') || norm === '#7A5438' || norm === '#C49A76') {
    return 'brown';
  }
  return 'default';
}

/** Reverse-maps a HarmonyOS `RichEditor` span `textBackgroundStyle.color` back to a BlockNote v1 highlight token. */
export function matchArticleHighlightToken(
  rawColor: string,
  palette: HarmonyPalette,
  isDark: boolean
): ArticleInlineColor {
  const norm = normalizeColorHex(rawColor);
  if (norm.length === 0 || norm === '#00000000') {
    return 'default';
  }
  if (norm === normalizeColorHex(palette.sealWash) || norm === '#E8D5CC' || norm === '#5A3A31') {
    return 'red';
  }
  if (norm === normalizeColorHex(palette.slot) || norm === '#EAE4D8' || norm === '#38352F') {
    return 'gray';
  }
  if (norm === normalizeColorHex(isDark ? '#3F3328' : '#EFE4D4') || norm === '#EFE4D4' || norm === '#3F3328') {
    return 'brown';
  }
  return 'default';
}

/** Converts BlockNote v1 `ArticleInlineContent[]` into flat span descriptors for `RichEditor.addTextSpan`. */
export function blockContentToRichSpans(
  content: ReadonlyArray<ArticleInlineContent> | undefined
): RichSpanDescriptor[] {
  const out: RichSpanDescriptor[] = [];
  if (content === undefined) {
    return out;
  }
  for (let i = 0; i < content.length; i++) {
    const part = content[i];
    if (part.type === 'text') {
      if (part.text.length > 0) {
        out.push({
          text: part.text,
          bold: part.styles.bold === true,
          italic: part.styles.italic === true,
          underline: part.styles.underline === true,
          textColor: part.styles.textColor ?? 'default',
          backgroundColor: part.styles.backgroundColor ?? 'default',
          href: undefined
        });
      }
    } else if (part.type === 'link') {
      const safeHref = isSafeExternalLinkUrl(part.href) ? part.href : undefined;
      for (let j = 0; j < part.content.length; j++) {
        const sub = part.content[j];
        if (sub.text.length > 0) {
          out.push({
            text: sub.text,
            bold: sub.styles.bold === true,
            italic: sub.styles.italic === true,
            underline: true,
            textColor: sub.styles.textColor ?? 'red',
            backgroundColor: sub.styles.backgroundColor ?? 'default',
            href: safeHref
          });
        }
      }
    }
  }
  return out;
}

/** Converts read-back `RichEditor` spans losslessly into normalized BlockNote v1 `ArticleInlineContent[]`. */
export function richSpanReadbacksToBlockContent(
  spans: ReadonlyArray<RawRichSpanReadback>,
  palette: HarmonyPalette,
  isDark: boolean
): ArticleInlineContent[] {
  const rawContent: ArticleInlineContent[] = [];
  for (let i = 0; i < spans.length; i++) {
    const sp = spans[i];
    const cleanText = sp.value.replace(/\r?\n/g, '');
    if (cleanText.length === 0) {
      continue;
    }
    const stylesObj: Record<string, Object> = {};
    // Headings use Medium (500); explicit bold uses Bold (700) -> threshold 650 distinguishes both cleanly!
    if (sp.fontWeight >= 650) {
      stylesObj['bold'] = true;
    }
    if (sp.isItalic) {
      stylesObj['italic'] = true;
    }
    const safeUrl = sp.url.trim();
    const isLink = safeUrl.length > 0 && isSafeExternalLinkUrl(safeUrl);
    if (sp.isUnderlined && !isLink) {
      stylesObj['underline'] = true;
    }
    const textColor = matchArticleTextColorToken(sp.fontColorHex, palette, isDark);
    if (textColor !== 'default') {
      stylesObj['textColor'] = textColor;
    }
    const bgColor = matchArticleHighlightToken(sp.bgColorHex, palette, isDark);
    if (bgColor !== 'default') {
      stylesObj['backgroundColor'] = bgColor;
    }
    const styles = stylesObj as ArticleTextStyles;
    if (isLink) {
      rawContent.push({
        type: 'link',
        href: safeUrl,
        content: [{ type: 'text', text: cleanText, styles }]
      });
    } else {
      rawContent.push({
        type: 'text',
        text: cleanText,
        styles
      });
    }
  }
  return normalizeInlineRuns(rawContent);
}
