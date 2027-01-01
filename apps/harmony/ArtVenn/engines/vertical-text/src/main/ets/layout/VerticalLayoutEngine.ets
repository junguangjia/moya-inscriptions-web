import { HARMONY_TYPOGRAPHY } from '@artvenn/design-system';

export type VerticalGlyphKind =
  | 'cjk'
  | 'punctuation_rotate'
  | 'punctuation_corner'
  | 'tate_chu_yoko'
  | 'space';

export type VerticalGlyphTone = 'ink' | 'second' | 'seal';

export interface VerticalGlyphToken {
  readonly text: string;
  readonly kind: VerticalGlyphKind;
  readonly rotateDeg: number;
  readonly offsetXRatio: number;
  readonly offsetYRatio: number;
  readonly tone?: VerticalGlyphTone;
}

export interface VerticalColumn {
  readonly index: number;
  readonly indentTopChars: number;
  readonly tokens: ReadonlyArray<VerticalGlyphToken>;
  readonly stepVp?: number;
}

export interface VerticalLayoutConfig {
  readonly fontSizeFp: number;
  readonly columnWidthVp: number;
  readonly maxColumnHeightVp: number;
  readonly glyphStepVp: number;
  readonly showColumnRules: boolean;
  readonly indentTopChars: number;
  readonly showRuledFrame?: boolean;
  readonly firstColumnIndentPx?: number;
  readonly fillsColumns?: boolean;
}

export const DEFAULT_TRANSCRIPTION_VERTICAL_CONFIG: VerticalLayoutConfig = {
  fontSizeFp: 20,
  columnWidthVp: 36,
  maxColumnHeightVp: 420,
  glyphStepVp: 24,
  showColumnRules: true,
  indentTopChars: 0,
  showRuledFrame: true,
  fillsColumns: false
};

export const DEFAULT_COLOPHON_VERTICAL_CONFIG: VerticalLayoutConfig = {
  fontSizeFp: HARMONY_TYPOGRAPHY.colophonBodyFp,
  columnWidthVp: HARMONY_TYPOGRAPHY.colophonColumnVp,
  maxColumnHeightVp: 380,
  glyphStepVp: 25,
  showColumnRules: false,
  indentTopChars: 0,
  showRuledFrame: false,
  fillsColumns: true
};

export const DEFAULT_COLOPHON_REPLY_VERTICAL_CONFIG: VerticalLayoutConfig = {
  fontSizeFp: HARMONY_TYPOGRAPHY.colophonReplyFp,
  columnWidthVp: HARMONY_TYPOGRAPHY.colophonReplyColumnVp,
  maxColumnHeightVp: 336,
  glyphStepVp: 19,
  showColumnRules: false,
  indentTopChars: 2,
  showRuledFrame: false,
  fillsColumns: true
};

const ROTATED_PUNCTUATION: string = '「」『』《》〈〉（）【】〔〕“”‘’()—…－–—~～';
const UPPER_RIGHT_PUNCTUATION: string = '。，、｡､,.';
const COLON_SEMI_PUNCTUATION: string = '；：;:';
const CENTERED_END_PUNCTUATION: string = '！？!?';
const LINE_HEAD_FORBIDDEN: string = '。，、；：！？」』》〉）】〕”’).,;:!?';
const LINE_END_FORBIDDEN: string = '「『《〈（【〔“‘(';
const MAX_HUNG_MARKS_PER_COLUMN: number = 2;

function isAsciiDigit(code: number): boolean {
  return code >= 48 && code <= 57;
}

function isHighSurrogate(code: number): boolean {
  return code >= 0xD800 && code <= 0xDBFF;
}

function isLowSurrogate(code: number): boolean {
  return code >= 0xDC00 && code <= 0xDFFF;
}

/**
 * Tokenizes a single paragraph into surrogate-pair-safe vertical glyph cells,
 * grouping 1–2 digit Arabic numbers as tate-chu-yoko (`纵中横`).
 */
export function tokenizeVerticalParagraph(paragraph: string): VerticalGlyphToken[] {
  const tokens: VerticalGlyphToken[] = [];
  let i = 0;
  while (i < paragraph.length) {
    const code = paragraph.charCodeAt(i);

    // Group 1-2 consecutive ASCII digits into tate-chu-yoko when not part of a longer number.
    if (isAsciiDigit(code)) {
      let end = i + 1;
      while (end < paragraph.length && isAsciiDigit(paragraph.charCodeAt(end))) {
        end += 1;
      }
      const digitRun = paragraph.slice(i, end);
      if (digitRun.length <= 2) {
        tokens.push({
          text: digitRun,
          kind: 'tate_chu_yoko',
          rotateDeg: 0,
          offsetXRatio: 0,
          offsetYRatio: 0
        });
        i = end;
        continue;
      }
      for (let d = 0; d < digitRun.length; d++) {
        tokens.push({
          text: digitRun.charAt(d),
          kind: 'cjk',
          rotateDeg: 0,
          offsetXRatio: 0,
          offsetYRatio: 0
        });
      }
      i = end;
      continue;
    }

    let glyph: string;
    if (isHighSurrogate(code) && i + 1 < paragraph.length && isLowSurrogate(paragraph.charCodeAt(i + 1))) {
      glyph = paragraph.slice(i, i + 2);
      i += 2;
    } else {
      glyph = paragraph.charAt(i);
      i += 1;
    }

    if (glyph === ' ' || glyph === '\u3000' || glyph === '\t') {
      tokens.push({
        text: '',
        kind: 'space',
        rotateDeg: 0,
        offsetXRatio: 0,
        offsetYRatio: 0
      });
    } else if (ROTATED_PUNCTUATION.includes(glyph)) {
      tokens.push({
        text: glyph,
        kind: 'punctuation_rotate',
        rotateDeg: 90,
        offsetXRatio: 0,
        offsetYRatio: 0
      });
    } else if (UPPER_RIGHT_PUNCTUATION.includes(glyph)) {
      tokens.push({
        text: glyph,
        kind: 'punctuation_corner',
        rotateDeg: 0,
        offsetXRatio: 0.40,
        offsetYRatio: -0.38
      });
    } else if (COLON_SEMI_PUNCTUATION.includes(glyph)) {
      tokens.push({
        text: glyph,
        kind: 'punctuation_corner',
        rotateDeg: 0,
        offsetXRatio: 0.42,
        offsetYRatio: -0.32
      });
    } else if (CENTERED_END_PUNCTUATION.includes(glyph)) {
      tokens.push({
        text: glyph,
        kind: 'punctuation_corner',
        rotateDeg: 0,
        offsetXRatio: 0,
        offsetYRatio: 0
      });
    } else {
      tokens.push({
        text: glyph,
        kind: 'cjk',
        rotateDeg: 0,
        offsetXRatio: 0,
        offsetYRatio: 0
      });
    }
  }
  return tokens;
}

/**
 * Computes right-to-left classical vertical columns with strict kinsoku:
 * - Column 0 is the rightmost column.
 * - `LINE_HEAD_FORBIDDEN` marks never start a new column.
 * - `LINE_END_FORBIDDEN` opening brackets never sit alone at column bottom.
 */
export function layoutVerticalText(
  rawText: string,
  config: VerticalLayoutConfig = DEFAULT_TRANSCRIPTION_VERTICAL_CONFIG
): VerticalColumn[] {
  const normalized = rawText.replace(/\r\n?/g, '\n');
  const paragraphs = normalized.split('\n');
  const step = Math.max(12, config.glyphStepVp);
  const indent = Math.max(0, Math.floor(config.indentTopChars));
  const usableHeight = Math.max(step, config.maxColumnHeightVp - indent * step);
  let maxCharsPerColumn = Math.max(2, Math.floor(usableHeight / step));

  // Flush-bottom orphan avoidance solver (`fillsColumns`): adjust target chars/column by ±1
  // when a multi-column paragraph would otherwise leave a 1–2 character orphan on the final column.
  if (config.fillsColumns === true && rawText.length > maxCharsPerColumn) {
    const approxTokens = tokenizeVerticalParagraph(rawText.replace(/\r?\n/g, '')).length;
    const rem = approxTokens % maxCharsPerColumn;
    if (rem > 0 && rem < 3 && maxCharsPerColumn >= 6) {
      const minusRem = approxTokens % (maxCharsPerColumn - 1);
      if (minusRem === 0 || minusRem >= 3) {
        maxCharsPerColumn = maxCharsPerColumn - 1;
      } else {
        const plusRem = approxTokens % (maxCharsPerColumn + 1);
        if (plusRem === 0 || plusRem >= 3) {
          maxCharsPerColumn = maxCharsPerColumn + 1;
        }
      }
    }
  }

  const columns: VerticalColumn[] = [];
  let columnIndex = 0;

  for (let p = 0; p < paragraphs.length; p++) {
    const para = paragraphs[p];
    if (para.length === 0) {
      // Preserve intentional blank paragraph spacing as one empty breathing column.
      if (p > 0 && p < paragraphs.length - 1) {
        columns.push({ index: columnIndex, indentTopChars: indent, tokens: [] });
        columnIndex += 1;
      }
      continue;
    }

    const tokens = tokenizeVerticalParagraph(para);
    let current: VerticalGlyphToken[] = [];

    for (let t = 0; t < tokens.length; t++) {
      const glyph = tokens[t];
      if (current.length < maxCharsPerColumn) {
        current.push(glyph);
        continue;
      }

      // Strict kinsoku 1: never start the next column with closing/forbidden marks (capped to 2 hung marks to prevent overflow).
      if (glyph.text.length === 1 && LINE_HEAD_FORBIDDEN.includes(glyph.text)) {
        let hung = 1;
        current.push(glyph);
        while (
          hung < MAX_HUNG_MARKS_PER_COLUMN &&
          t + 1 < tokens.length &&
          tokens[t + 1].text.length === 1 &&
          LINE_HEAD_FORBIDDEN.includes(tokens[t + 1].text)
        ) {
          t += 1;
          hung += 1;
          current.push(tokens[t]);
        }
        columns.push({ index: columnIndex, indentTopChars: indent, tokens: current });
        columnIndex += 1;
        current = [];
        continue;
      }

      // Strict kinsoku 2: never leave an opening bracket orphaned at column bottom.
      const last = current[current.length - 1];
      if (last !== undefined && last.text.length === 1 && LINE_END_FORBIDDEN.includes(last.text)) {
        const carried = current.pop();
        columns.push({ index: columnIndex, indentTopChars: indent, tokens: current });
        columnIndex += 1;
        current = carried !== undefined ? [carried, glyph] : [glyph];
        continue;
      }

      columns.push({ index: columnIndex, indentTopChars: indent, tokens: current });
      columnIndex += 1;
      current = [glyph];
    }

    if (current.length > 0) {
      columns.push({ index: columnIndex, indentTopChars: indent, tokens: current });
      columnIndex += 1;
    }
  }

  return columns;
}

/** Groups columns into bounded chunks for virtualized 100k-character rendering. */
export function chunkVerticalColumns(
  columns: ReadonlyArray<VerticalColumn>,
  columnsPerChunk: number = 12
): VerticalColumn[][] {
  const safeSize = Math.max(1, Math.floor(columnsPerChunk));
  const chunks: VerticalColumn[][] = [];
  for (let i = 0; i < columns.length; i += safeSize) {
    chunks.push(columns.slice(i, i + safeSize));
  }
  return chunks;
}
