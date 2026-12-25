import {
  ArtVennFontRegistry,
  HarmonyPalette,
  resolveHarmonyPalette
} from '@artvenn/design-system';
import {
  DEFAULT_TRANSCRIPTION_VERTICAL_CONFIG,
  VerticalColumn,
  VerticalLayoutConfig,
  chunkVerticalColumns,
  layoutVerticalText
} from '../layout/VerticalLayoutEngine';

@ComponentV2
struct VerticalColumnChunkCanvas {
  @Param @Require columns: VerticalColumn[];
  @Param @Require config: VerticalLayoutConfig;
  @Param isDark: boolean = false;
  private readonly settings: RenderingContextSettings = new RenderingContextSettings(true);
  private readonly ctx: CanvasRenderingContext2D = new CanvasRenderingContext2D(this.settings);
  private canvasReady: boolean = false;

  @Monitor('isDark', 'columns')
  onRenderInputsChanged(): void {
    if (this.canvasReady) {
      this.drawColumns();
    }
  }

  private canvasWidthVp(): number {
    return Math.max(this.config.columnWidthVp, this.columns.length * this.config.columnWidthVp + 2);
  }

  private canvasHeightVp(): number {
    return this.config.maxColumnHeightVp + this.config.glyphStepVp * 2 + 24;
  }

  private drawColumns(): void {
    const palette: HarmonyPalette = resolveHarmonyPalette(this.isDark);
    const width = this.canvasWidthVp();
    const height = this.canvasHeightVp();
    this.ctx.clearRect(0, 0, width, height);

    const fontFamily = ArtVennFontRegistry.resolveFamily('editorial');
    const colW = this.config.columnWidthVp;
    const step = this.config.glyphStepVp;
    const fontSize = this.config.fontSizeFp;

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
        this.ctx.moveTo(rightEdgeX - colW, 8);
        this.ctx.lineTo(rightEdgeX - colW, height - 8);
        this.ctx.stroke();
      }

      const startY = 16 + col.indentTopChars * step + step / 2;
      this.ctx.fillStyle = palette.ink;

      for (let t = 0; t < col.tokens.length; t++) {
        const glyph = col.tokens[t];
        if (glyph.kind === 'space' || glyph.text.length === 0) {
          continue;
        }
        const y = startY + t * step;

        if (glyph.kind === 'tate_chu_yoko') {
          this.ctx.font = `${Math.round(fontSize * 0.78)}vp ${fontFamily}`;
          this.ctx.fillText(glyph.text, centerX, y);
        } else if (glyph.kind === 'punctuation_rotate') {
          this.ctx.save();
          this.ctx.translate(centerX, y);
          this.ctx.rotate((glyph.rotateDeg * Math.PI) / 180);
          this.ctx.font = `${fontSize}vp ${fontFamily}`;
          this.ctx.fillText(glyph.text, 0, 0);
          this.ctx.restore();
        } else {
          this.ctx.font = `${fontSize}vp ${fontFamily}`;
          const dx = glyph.offsetXRatio * fontSize;
          const dy = glyph.offsetYRatio * fontSize;
          this.ctx.fillText(glyph.text, centerX + dx, y + dy);
        }
      }
    }
  }

  build() {
    Canvas(this.ctx)
      .width(this.canvasWidthVp())
      .height(this.canvasHeightVp())
      .onReady(() => {
        this.canvasReady = true;
        this.drawColumns();
      })
  }
}

/**
 * Scrollable right-to-left classical vertical reading view.
 * Splits arbitrarily long transcriptions (up to 100k chars) into bounded
 * horizontal RTL column chunks so memory and frame times stay flat.
 */
@ComponentV2
export struct VerticalTextView {
  @Param @Require text: string;
  @Param config: VerticalLayoutConfig = DEFAULT_TRANSCRIPTION_VERTICAL_CONFIG;
  @Param isDark: boolean = false;
  @Param columnsPerChunk: number = 10;

  @Computed
  get columnChunks(): VerticalColumn[][] {
    const columns = layoutVerticalText(this.text, this.config);
    return chunkVerticalColumns(columns, this.columnsPerChunk);
  }

  build() {
    List({ space: 0 }) {
      ForEach(this.columnChunks, (chunk: VerticalColumn[], chunkIndex: number) => {
        ListItem() {
          VerticalColumnChunkCanvas({
            columns: chunk,
            config: this.config,
            isDark: this.isDark
          })
        }
      }, (chunk: VerticalColumn[], chunkIndex: number) => `vchunk_${chunkIndex}_${chunk.length}_${this.isDark ? 'd' : 'l'}`)
    }
    .listDirection(Axis.Horizontal)
    .direction(Direction.Rtl)
    .scrollBar(BarState.Off)
    .edgeEffect(EdgeEffect.Spring)
    .width('100%')
    .height(this.config.maxColumnHeightVp + this.config.glyphStepVp * 2 + 28)
  }
}
