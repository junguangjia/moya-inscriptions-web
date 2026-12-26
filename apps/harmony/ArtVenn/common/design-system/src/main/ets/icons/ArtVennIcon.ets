import { LengthMetricsUnit } from '@kit.ArkUI';
import {
  GENERATED_BRAND_MARK,
  GeneratedIconPart
} from './GeneratedArtVennIcons';

/**
 * Pure-native ArkUI vector icon rendering official 24 x 24 SVG paths from
 * `GENERATED_ARTVENN_ICONS` on an anti-aliased physical-pixel (`LengthMetricsUnit.PX`)
 * `Canvas` + `Path2D`. Scales to `ctx.width` / `ctx.height` directly so icons render
 * razor-sharp and full-size at every HarmonyOS DPI (Phone, Foldable, Tablet).
 */
@ComponentV2
export struct ArtVennIcon {
  @Param @Require parts: ReadonlyArray<GeneratedIconPart>;
  @Param color: string = '#27241F';
  @Param sizeVp: number = 22;

  private readonly settings: RenderingContextSettings = new RenderingContextSettings(true);
  private readonly ctx: CanvasRenderingContext2D = new CanvasRenderingContext2D(
    this.settings,
    LengthMetricsUnit.PX
  );
  private canvasReady: boolean = false;

  @Monitor('color', 'sizeVp', 'parts')
  onVisualPropsChanged(): void {
    if (this.canvasReady) {
      this.redraw();
    }
  }

  private redraw(): void {
    const w = this.ctx.width;
    const h = this.ctx.height;
    if (w <= 0 || h <= 0) {
      return;
    }
    const scale = Math.min(w, h) / 24.0;
    const offsetX = (w - 24.0 * scale) / 2.0;
    const offsetY = (h - 24.0 * scale) / 2.0;
    this.ctx.clearRect(0, 0, w, h);
    this.ctx.save();
    this.ctx.translate(offsetX, offsetY);
    this.ctx.scale(scale, scale);
    for (let i = 0; i < this.parts.length; i++) {
      const part = this.parts[i];
      const p = new Path2D(part.pathData, LengthMetricsUnit.PX);
      if (part.filled) {
        this.ctx.fillStyle = this.color;
        this.ctx.fill(p);
      }
      if (part.strokeWidth > 0) {
        this.ctx.strokeStyle = this.color;
        this.ctx.lineWidth = part.strokeWidth;
        this.ctx.lineCap = part.cap;
        this.ctx.lineJoin = part.join;
        this.ctx.stroke(p);
      }
    }
    this.ctx.restore();
  }

  build() {
    Canvas(this.ctx)
      .width(this.sizeVp)
      .height(this.sizeVp)
      .onReady(() => {
        this.canvasReady = true;
        this.redraw();
      })
  }
}

/**
 * Official ArtVenn (由于艺) vector brand mark rendered natively via anti-aliased
 * physical-pixel (`LengthMetricsUnit.PX`) `Canvas` + `Path2D`.
 */
@ComponentV2
export struct ArtVennBrandMark {
  @Param color: string = '#27241F';
  @Param accentColor: string = '#B34A32';
  @Param heightVp: number = 22;

  private readonly settings: RenderingContextSettings = new RenderingContextSettings(true);
  private readonly ctx: CanvasRenderingContext2D = new CanvasRenderingContext2D(
    this.settings,
    LengthMetricsUnit.PX
  );
  private canvasReady: boolean = false;

  @Monitor('color', 'accentColor', 'heightVp')
  onBrandPropsChanged(): void {
    if (this.canvasReady) {
      this.redraw();
    }
  }

  private computedWidthVp(): number {
    return Math.round(this.heightVp * (GENERATED_BRAND_MARK.viewWidth / GENERATED_BRAND_MARK.viewHeight));
  }

  private redraw(): void {
    const w = this.ctx.width;
    const h = this.ctx.height;
    if (w <= 0 || h <= 0) {
      return;
    }
    const scaleX = w / GENERATED_BRAND_MARK.viewWidth;
    const scaleY = h / GENERATED_BRAND_MARK.viewHeight;
    this.ctx.clearRect(0, 0, w, h);
    this.ctx.save();
    this.ctx.scale(scaleX, scaleY);
    this.ctx.translate(-GENERATED_BRAND_MARK.viewX, -GENERATED_BRAND_MARK.viewY);

    const arcPath = new Path2D(GENERATED_BRAND_MARK.arcData, LengthMetricsUnit.PX);
    this.ctx.strokeStyle = this.accentColor;
    this.ctx.lineWidth = GENERATED_BRAND_MARK.strokeWidth;
    this.ctx.lineCap = 'round';
    this.ctx.stroke(arcPath);

    const formPath = new Path2D(GENERATED_BRAND_MARK.formData, LengthMetricsUnit.PX);
    this.ctx.fillStyle = this.color;
    this.ctx.fill(formPath);

    this.ctx.restore();
  }

  build() {
    Canvas(this.ctx)
      .width(this.computedWidthVp())
      .height(this.heightVp)
      .onReady(() => {
        this.canvasReady = true;
        this.redraw();
      })
  }
}
