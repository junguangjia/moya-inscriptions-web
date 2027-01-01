import {
  ArtVennFontRegistry,
  HarmonyPalette,
  resolveHarmonyPalette
} from '@artvenn/design-system';
import {
  DEFAULT_TRANSCRIPTION_VERTICAL_CONFIG,
  VerticalColumn,
  VerticalGlyphTone,
  VerticalGlyphToken,
  VerticalLayoutConfig,
  chunkVerticalColumns,
  layoutVerticalText,
  tokenizeVerticalParagraph
} from '../layout/VerticalLayoutEngine';

function drawVerticalGlyphToken(
  ctx: CanvasRenderingContext2D,
  glyph: VerticalGlyphToken,
  centerX: number,
  y: number,
  fontSize: number,
  fontFamily: string,
  fillColor: string
): void {
  if (glyph.kind === 'space' || glyph.text.length === 0) {
    return;
  }
  ctx.fillStyle = fillColor;
  if (glyph.kind === 'tate_chu_yoko') {
    ctx.font = `${Math.round(fontSize * 0.78)}vp ${fontFamily}`;
    ctx.fillText(glyph.text, centerX, y);
  } else if (glyph.kind === 'punctuation_rotate') {
    ctx.save();
    ctx.translate(centerX, y);
    ctx.rotate((glyph.rotateDeg * Math.PI) / 180);
    ctx.font = `${fontSize}vp ${fontFamily}`;
    ctx.fillText(glyph.text, 0, 0);
    ctx.restore();
  } else {
    ctx.font = `${fontSize}vp ${fontFamily}`;
    const dx = glyph.offsetXRatio * fontSize;
    const dy = glyph.offsetYRatio * fontSize;
    ctx.fillText(glyph.text, centerX + dx, y + dy);
    if (fontSize >= 20 && glyph.kind === 'cjk') {
      const spread = ArtVennFontRegistry.computeHairlineStrokeFp(fontSize);
      if (spread > 0) {
        ctx.fillText(glyph.text, centerX + dx + spread, y + dy);
      }
    }
  }
}

@ComponentV2
struct VerticalColumnChunkCanvas {
  @Param @Require columns: VerticalColumn[];
  @Param @Require config: VerticalLayoutConfig;
  @Param isDark: boolean = false;
  private readonly settings: RenderingContextSettings = new RenderingContextSettings(true);
  private readonly ctx: CanvasRenderingContext2D = new CanvasRenderingContext2D(this.settings);
  private canvasReady: boolean = false;
  private lastDrawnWidthVp: number = -1;
  private lastDrawnHeightVp: number = -1;

  @Monitor('isDark', 'columns', 'config')
  onRenderInputsChanged(): void {
    if (this.canvasReady) {
      this.drawColumns();
    }
  }

  private canvasWidthVp(): number {
    return Math.max(this.config.columnWidthVp, this.columns.length * this.config.columnWidthVp + 2);
  }

  private canvasHeightVp(): number {
    return this.config.maxColumnHeightVp + this.config.glyphStepVp * 2 + 28;
  }

  private drawColumns(): void {
    const palette: HarmonyPalette = resolveHarmonyPalette(this.isDark);
    const width = this.canvasWidthVp();
    const height = this.canvasHeightVp();
    this.ctx.clearRect(0, 0, width, height);

    const fontFamily = ArtVennFontRegistry.resolveCanvasFamily('editorial');
    const colW = this.config.columnWidthVp;
    const step = this.config.glyphStepVp;
    const fontSize = this.config.fontSizeFp;
    const ruledFrame = this.config.showRuledFrame === true;

    // Classical double `界栏` top & bottom rules (`Paper.ruled`) exclusively for Catalog `释文` & `档案`
    if (ruledFrame) {
      this.ctx.strokeStyle = palette.borderStrong;
      this.ctx.lineWidth = 1.1;
      this.ctx.beginPath();
      this.ctx.moveTo(0, 5);
      this.ctx.lineTo(width, 5);
      this.ctx.moveTo(0, height - 5);
      this.ctx.lineTo(width, height - 5);
      this.ctx.stroke();

      this.ctx.strokeStyle = palette.borderRule;
      this.ctx.lineWidth = 0.6;
      this.ctx.beginPath();
      this.ctx.moveTo(0, 8);
      this.ctx.lineTo(width, 8);
      this.ctx.moveTo(0, height - 8);
      this.ctx.lineTo(width, height - 8);
      this.ctx.stroke();
    }

    this.ctx.textAlign = 'center';
    this.ctx.textBaseline = 'middle';

    // Column 0 of this chunk is drawn at the right edge, advancing leftward (RTL).
    for (let c = 0; c < this.columns.length; c++) {
      const col = this.columns[c];
      const rightEdgeX = width - c * colW;
      const centerX = rightEdgeX - colW / 2;

      if (this.config.showColumnRules) {
        this.ctx.strokeStyle = palette.borderRule;
        this.ctx.lineWidth = 0.6;
        this.ctx.beginPath();
        this.ctx.moveTo(rightEdgeX - colW, ruledFrame ? 8 : 8);
        this.ctx.lineTo(rightEdgeX - colW, ruledFrame ? height - 8 : height - 8);
        this.ctx.stroke();
      }

      const startY = 18 + col.indentTopChars * step + step / 2;

      for (let t = 0; t < col.tokens.length; t++) {
        const glyph = col.tokens[t];
        const y = startY + t * step;
        drawVerticalGlyphToken(this.ctx, glyph, centerX, y, fontSize, fontFamily, palette.ink);
      }
    }
  }

  build() {
    Canvas(this.ctx)
      .width(this.canvasWidthVp())
      .height(this.canvasHeightVp())
      .renderGroup(true)
      .onReady(() => {
        this.canvasReady = true;
        this.lastDrawnWidthVp = this.canvasWidthVp();
        this.lastDrawnHeightVp = this.canvasHeightVp();
        this.drawColumns();
      })
      .onAreaChange((_oldArea: Area, newArea: Area) => {
        const w = Number(newArea.width);
        const h = Number(newArea.height);
        if (
          this.canvasReady &&
          Number.isFinite(w) &&
          Number.isFinite(h) &&
          (Math.abs(w - this.lastDrawnWidthVp) >= 2 || Math.abs(h - this.lastDrawnHeightVp) >= 2)
        ) {
          this.lastDrawnWidthVp = w;
          this.lastDrawnHeightVp = h;
          this.drawColumns();
        }
      })
  }
}

/**
 * Scrollable right-to-left classical vertical reading view (`释文` / `档案`):
 * - Places chunks in physical reversed order inside a horizontal `Scroll` anchored
 *   at `Edge.End` (rightmost edge!) so reading always starts at the right and
 *   glides smoothly right-to-left (`从右往左滑`) on HarmonyOS.
 */
@ComponentV2
export struct VerticalTextView {
  @Param @Require text: string;
  @Param config: VerticalLayoutConfig = DEFAULT_TRANSCRIPTION_VERTICAL_CONFIG;
  @Param isDark: boolean = false;
  @Param columnsPerChunk: number = 10;

  private readonly rtlScroller: Scroller = new Scroller();
  private anchorTimerId: number = -1;
  private lastLayoutSignature: string = '';

  private buildLayoutSignature(): string {
    const c = this.config;
    return `${this.text.length}|${this.text.slice(0, 12)}|${this.text.slice(-12)}|${c.fontSizeFp}|${c.columnWidthVp}|${c.maxColumnHeightVp}|${c.glyphStepVp}|${c.indentTopChars}|${c.showRuledFrame === true ? '1' : '0'}`;
  }

  private clearAnchorTimer(): void {
    if (this.anchorTimerId >= 0) {
      clearTimeout(this.anchorTimerId);
      this.anchorTimerId = -1;
    }
  }

  private scheduleEndAnchor(): void {
    this.clearAnchorTimer();
    this.anchorTimerId = setTimeout(() => {
      this.anchorTimerId = -1;
      this.rtlScroller.scrollEdge(Edge.End);
    }, 16);
  }

  aboutToAppear(): void {
    this.lastLayoutSignature = this.buildLayoutSignature();
  }

  aboutToDisappear(): void {
    this.clearAnchorTimer();
  }

  @Computed
  get reversedChunks(): VerticalColumn[][] {
    const columns = layoutVerticalText(this.text, this.config);
    const chunks = chunkVerticalColumns(columns, this.columnsPerChunk);
    const rev: VerticalColumn[][] = [];
    for (let i = chunks.length - 1; i >= 0; i--) {
      rev.push(chunks[i]);
    }
    return rev;
  }

  @Monitor('text', 'config')
  onTextChanged(): void {
    const nextSig = this.buildLayoutSignature();
    if (nextSig !== this.lastLayoutSignature) {
      this.lastLayoutSignature = nextSig;
      this.scheduleEndAnchor();
    }
  }

  build() {
    Scroll(this.rtlScroller) {
      Row({ space: 0 }) {
        ForEach(this.reversedChunks, (chunk: VerticalColumn[], visualIdx: number) => {
          VerticalColumnChunkCanvas({
            columns: chunk,
            config: this.config,
            isDark: this.isDark
          })
        }, (chunk: VerticalColumn[], visualIdx: number) => `vchunk_${visualIdx}_${chunk.length}_${this.text.length}_${this.text.slice(0, 4)}_${this.config.maxColumnHeightVp}`)
      }
      .justifyContent(FlexAlign.End)
      .constraintSize({ minWidth: '100%' })
    }
    .scrollable(ScrollDirection.Horizontal)
    .scrollBar(BarState.Off)
    .edgeEffect(EdgeEffect.Spring)
    .nestedScroll({
      scrollForward: NestedScrollMode.SELF_FIRST,
      scrollBackward: NestedScrollMode.SELF_FIRST
    })
    .width('100%')
    .height(this.config.maxColumnHeightVp + this.config.glyphStepVp * 2 + 30)
    .onAppear(() => {
      this.scheduleEndAnchor();
    })
  }
}

interface PositionedColophonToken {
  readonly glyph: VerticalGlyphToken;
  readonly tone: VerticalGlyphTone;
  readonly fontScale: number;
}

interface PositionedColophonColumn {
  readonly topOffsetVp: number;
  readonly tokens: ReadonlyArray<PositionedColophonToken>;
}

/**
 * Self-sized right-to-left vertical calligraphy block canvas for:
 * - Full `题跋` root & reply entries (first column crowned under circular avatar,
 *   secondary-ink author lead, optional seal-red `"回复某某："` prefix, plain paper)
 * - Inline `发现` `题跋` preview columns (`maxColumns` + `"全文"` tail mark)
 * - `发现` `WordsStage` text-only vertical calligraphy cards
 * - `Inscribe` live vertical writing paper with horizontal seal-red pill caret (`showCaret`)
 */
@ComponentV2
export struct VerticalBlockCanvas {
  @Param @Require text: string;
  @Param authorPrefix: string = '';
  @Param sealPrefix: string = '';
  @Param placeholderText: string = '';
  @Param fontSizeFp: number = 22;
  @Param columnWidthVp: number = 42;
  @Param columnHeightVp: number = 360;
  @Param glyphStepVp: number = 25;
  @Param firstColumnTopInsetVp: number = 0;
  @Param maxColumns: number = 0;
  @Param minColumns: number = 1;
  @Param showCaret: boolean = false;
  @Param caretVisible: boolean = true;
  @Param isDark: boolean = false;

  private readonly settings: RenderingContextSettings = new RenderingContextSettings(true);
  private readonly ctx: CanvasRenderingContext2D = new CanvasRenderingContext2D(this.settings);
  private ready: boolean = false;
  private lastBlockWidthVp: number = -1;
  private lastBlockHeightVp: number = -1;

  @Monitor(
    'text',
    'authorPrefix',
    'sealPrefix',
    'placeholderText',
    'fontSizeFp',
    'columnWidthVp',
    'columnHeightVp',
    'glyphStepVp',
    'firstColumnTopInsetVp',
    'maxColumns',
    'minColumns',
    'showCaret',
    'caretVisible',
    'isDark'
  )
  onBlockInputsChanged(): void {
    if (this.ready) {
      this.drawBlock();
    }
  }

  private buildColumns(): PositionedColophonColumn[] {
    const step = Math.max(14, this.glyphStepVp);
    const allTokens: PositionedColophonToken[] = [];

    if (this.authorPrefix.length > 0) {
      const aToks = tokenizeVerticalParagraph(this.authorPrefix);
      for (let i = 0; i < aToks.length; i++) {
        allTokens.push({ glyph: aToks[i], tone: 'second', fontScale: 0.72 });
      }
      allTokens.push({
        glyph: { text: '', kind: 'space', rotateDeg: 0, offsetXRatio: 0, offsetYRatio: 0 },
        tone: 'second',
        fontScale: 1.0
      });
    }

    if (this.sealPrefix.length > 0) {
      const sToks = tokenizeVerticalParagraph(this.sealPrefix);
      for (let i = 0; i < sToks.length; i++) {
        allTokens.push({ glyph: sToks[i], tone: 'seal', fontScale: 0.94 });
      }
    }

    const bodySource = this.text.length > 0 ? this.text : '';
    const paragraphs = bodySource.replace(/\r\n?/g, '\n').split('\n');
    const cols: PositionedColophonColumn[] = [];
    let current: PositionedColophonToken[] = [];
    let colTop = Math.max(4, this.firstColumnTopInsetVp);

    const maxForTop = (topVp: number): number => {
      return Math.max(2, Math.floor((this.columnHeightVp - topVp - 8) / step));
    };

    let limit = maxForTop(colTop);
    for (let i = 0; i < allTokens.length; i++) {
      if (current.length >= limit) {
        cols.push({ topOffsetVp: colTop, tokens: current });
        colTop = 6;
        limit = maxForTop(colTop);
        current = [];
      }
      current.push(allTokens[i]);
    }

    const blockLineHeadForbidden = '。，、；：！？」』》〉）】〕”’).,;:!?';
    const blockLineEndForbidden = '「『《〈（【〔“‘(';

    for (let p = 0; p < paragraphs.length; p++) {
      const pText = paragraphs[p];
      if (p > 0) {
        // Explicit newline always commits the previous column (including blank breathing columns & trailing Enter).
        cols.push({ topOffsetVp: colTop, tokens: current });
        colTop = 6;
        limit = maxForTop(colTop);
        current = [];
      }
      const bToks = tokenizeVerticalParagraph(pText);
      for (let t = 0; t < bToks.length; t++) {
        const g = bToks[t];
        if (current.length >= limit) {
          if (g.text.length === 1 && blockLineHeadForbidden.includes(g.text) && current.length < limit + 1) {
            current.push({ glyph: g, tone: 'ink', fontScale: 1.0 });
            cols.push({ topOffsetVp: colTop, tokens: current });
            colTop = 6;
            limit = maxForTop(colTop);
            current = [];
            continue;
          }
          const prev = current[current.length - 1];
          if (prev !== undefined && prev.glyph.text.length === 1 && blockLineEndForbidden.includes(prev.glyph.text)) {
            const carried = current.pop();
            cols.push({ topOffsetVp: colTop, tokens: current });
            colTop = 6;
            limit = maxForTop(colTop);
            current = carried !== undefined ? [carried] : [];
          } else {
            cols.push({ topOffsetVp: colTop, tokens: current });
            colTop = 6;
            limit = maxForTop(colTop);
            current = [];
          }
        }
        current.push({ glyph: g, tone: 'ink', fontScale: 1.0 });
      }
    }

    if (current.length > 0 || cols.length === 0 || (this.showCaret && bodySource.endsWith('\n'))) {
      cols.push({ topOffsetVp: colTop, tokens: current });
    } else if (this.showCaret && cols.length > 0) {
      // Advance caret into a fresh column once the last column reaches its capacity so caret never overlaps the last glyph.
      const lastCol = cols[cols.length - 1];
      const lastLimit = maxForTop(lastCol.topOffsetVp);
      if (lastCol.tokens.length >= lastLimit) {
        cols.push({ topOffsetVp: 6, tokens: [] });
      }
    }

    if (this.maxColumns > 0 && cols.length > this.maxColumns) {
      const sliced = cols.slice(0, this.maxColumns);
      const lastIdx = sliced.length - 1;
      const lastToks = sliced[lastIdx].tokens.slice();
      if (lastToks.length >= 2) {
        lastToks[lastToks.length - 2] = {
          glyph: { text: '全', kind: 'cjk', rotateDeg: 0, offsetXRatio: 0, offsetYRatio: 0 },
          tone: 'seal',
          fontScale: 0.78
        };
        lastToks[lastToks.length - 1] = {
          glyph: { text: '文', kind: 'cjk', rotateDeg: 0, offsetXRatio: 0, offsetYRatio: 0 },
          tone: 'seal',
          fontScale: 0.78
        };
      }
      sliced[lastIdx] = { topOffsetVp: sliced[lastIdx].topOffsetVp, tokens: lastToks };
      return sliced;
    }

    return cols;
  }

  @Computed
  get resolvedColumns(): PositionedColophonColumn[] {
    return this.buildColumns();
  }

  private canvasWidthVp(): number {
    const colCount = Math.max(this.minColumns, this.resolvedColumns.length);
    return colCount * this.columnWidthVp;
  }

  private drawBlock(): void {
    const palette: HarmonyPalette = resolveHarmonyPalette(this.isDark);
    const cols = this.resolvedColumns;
    const width = this.canvasWidthVp();
    const height = this.columnHeightVp;
    this.ctx.clearRect(0, 0, width, height);

    const fontFamily = ArtVennFontRegistry.resolveCanvasFamily('editorial');
    const colW = this.columnWidthVp;
    const step = Math.max(14, this.glyphStepVp);

    this.ctx.textAlign = 'center';
    this.ctx.textBaseline = 'middle';

    // Empty placeholder when writing on blank vertical paper
    if (this.text.length === 0 && this.authorPrefix.length === 0 && this.sealPrefix.length === 0 && this.placeholderText.length > 0) {
      const phTokens = tokenizeVerticalParagraph(this.placeholderText);
      const centerX = width - colW / 2;
      const topVp = Math.max(8, this.firstColumnTopInsetVp);
      for (let i = 0; i < phTokens.length; i++) {
        const y = topVp + step / 2 + i * step;
        drawVerticalGlyphToken(this.ctx, phTokens[i], centerX, y, this.fontSizeFp, fontFamily, palette.inkThird);
      }
      if (this.showCaret && this.caretVisible) {
        this.drawHorizontalSealCaret(centerX, topVp + 2, palette.seal);
      }
      return;
    }

    for (let c = 0; c < cols.length; c++) {
      const col = cols[c];
      const rightEdgeX = width - c * colW;
      const centerX = rightEdgeX - colW / 2;
      const startY = col.topOffsetVp + step / 2;

      for (let t = 0; t < col.tokens.length; t++) {
        const item = col.tokens[t];
        const y = startY + t * step;
        const color = item.tone === 'seal'
          ? palette.seal
          : (item.tone === 'second' ? palette.inkSecond : palette.ink);
        const fSize = Math.round(this.fontSizeFp * item.fontScale);
        drawVerticalGlyphToken(this.ctx, item.glyph, centerX, y, fSize, fontFamily, color);
      }

      // Draw live horizontal seal-red pill caret (`20 x 2.4vp`) at end of last column
      if (this.showCaret && this.caretVisible && c === cols.length - 1) {
        const caretY = Math.min(height - 6, col.topOffsetVp + col.tokens.length * step + 2);
        this.drawHorizontalSealCaret(centerX, caretY, palette.seal);
      }
    }
  }

  private drawHorizontalSealCaret(centerX: number, y: number, sealColor: string): void {
    const w = Math.min(20, this.columnWidthVp * 0.56);
    const h = 2.4;
    this.ctx.fillStyle = sealColor;
    this.ctx.fillRect(centerX - w / 2, y, w, h);
  }

  build() {
    Canvas(this.ctx)
      .width(this.canvasWidthVp())
      .height(this.columnHeightVp)
      .renderGroup(!this.showCaret)
      .onReady(() => {
        this.ready = true;
        this.lastBlockWidthVp = this.canvasWidthVp();
        this.lastBlockHeightVp = this.columnHeightVp;
        this.drawBlock();
      })
      .onAreaChange((_oldArea: Area, newArea: Area) => {
        const w = Number(newArea.width);
        const h = Number(newArea.height);
        if (
          this.ready &&
          Number.isFinite(w) &&
          Number.isFinite(h) &&
          (Math.abs(w - this.lastBlockWidthVp) >= 2 || Math.abs(h - this.lastBlockHeightVp) >= 2)
        ) {
          this.lastBlockWidthVp = w;
          this.lastBlockHeightVp = h;
          this.drawBlock();
        }
      })
  }
}
