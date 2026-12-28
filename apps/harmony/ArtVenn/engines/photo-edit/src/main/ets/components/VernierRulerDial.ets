import {
  ArtVennHaptics,
  HarmonyPalette,
  resolveHarmonyPalette
} from '@artvenn/design-system';

/**
 * Tactile native HarmonyOS graduated Vernier ruler dial for precision photo adjustments
 * (straighten angle, keystone tilt, 7 lighting channels, and rubbing look strength).
 * - Smooth 1-finger horizontal drag with magnetic zero-snap & crisp tick haptics.
 * - Double-tap anywhere on the ruler to smoothly reset to `resetValue`.
 * - Draws directly via a lightweight `Canvas` only when `value` or size changes (0 idle work).
 */
@ComponentV2
export struct VernierRulerDial {
  @Param value: number = 0;
  @Param min: number = -100;
  @Param max: number = 100;
  @Param step: number = 1;
  @Param majorEvery: number = 10;
  @Param resetValue: number = 0;
  @Param unitSuffix: string = '';
  @Param label: string = '';
  @Param isDark: boolean = false;
  @Param onDialStart: () => void = () => {};
  @Param onChangeLive: (nextVal: number) => void = () => {};
  @Param onCommit: (finalVal: number) => void = () => {};

  @Local private dragging: boolean = false;
  @Local private liveValue: number = 0;

  private readonly settings: RenderingContextSettings = new RenderingContextSettings(true);
  private readonly ctx: CanvasRenderingContext2D = new CanvasRenderingContext2D(this.settings);
  private dragStartVal: number = 0;
  private lastTickUnit: number = 0;
  private measuredW: number = 280;

  @Computed
  get palette(): HarmonyPalette {
    return resolveHarmonyPalette(this.isDark);
  }

  aboutToAppear(): void {
    this.liveValue = this.value;
    this.lastTickUnit = Math.round(this.value / Math.max(0.1, this.step));
  }

  @Monitor('value', 'isDark')
  onValuePropChanged(): void {
    if (!this.dragging) {
      this.liveValue = this.value;
    }
    this.drawRuler();
  }

  private clampAndQuantize(raw: number): number {
    const safeStep = this.step > 0 ? this.step : 1;
    let v = Math.max(this.min, Math.min(this.max, raw));
    if (this.min < this.resetValue && this.max > this.resetValue && Math.abs(v - this.resetValue) <= safeStep * 0.45) {
      v = this.resetValue;
    }
    const q = Math.round(v / safeStep) * safeStep;
    return Math.round(q * 100) / 100;
  }

  private displayText(): string {
    const v = this.dragging ? this.liveValue : this.value;
    const rounded = this.step < 1 ? v.toFixed(1) : `${Math.round(v)}`;
    const prefix = v > 0 && this.min < 0 ? '+' : '';
    return `${prefix}${rounded}${this.unitSuffix}`;
  }

  private drawRuler(): void {
    const w = this.ctx.width;
    const h = this.ctx.height;
    if (w <= 8 || h <= 8) {
      return;
    }
    this.measuredW = w;
    this.ctx.clearRect(0, 0, w, h);

    const cur = this.dragging ? this.liveValue : this.value;
    const span = Math.max(1, this.max - this.min);
    const pxPerUnit = Math.max(3.2, Math.min(11.0, (w * 0.76) / Math.min(span, 60)));
    const centerX = w * 0.5;
    const tickSpacing = Math.max(this.step, span > 120 ? 4 : (span > 60 ? 2 : 1));
    const baseLineY = h - 6;

    const minVisible = Math.max(this.min, Math.floor((cur - (centerX / pxPerUnit)) / tickSpacing) * tickSpacing);
    const maxVisible = Math.min(this.max, Math.ceil((cur + (centerX / pxPerUnit)) / tickSpacing) * tickSpacing);

    for (let u = minVisible; u <= maxVisible + 1e-4; u += tickSpacing) {
      const roundedU = Math.round(u * 100) / 100;
      const x = centerX + (roundedU - cur) * pxPerUnit;
      if (x < 6 || x > w - 6) {
        continue;
      }
      const distNorm = Math.min(1, Math.abs(x - centerX) / (w * 0.48));
      const alpha = Math.max(0.12, 1.0 - distNorm * distNorm * 0.85);
      const isZero = Math.abs(roundedU - this.resetValue) < 1e-3;
      const isMajor = isZero || Math.abs(roundedU % this.majorEvery) < 1e-3;

      const tickH = isZero ? 17 : (isMajor ? 14 : 8);
      this.ctx.beginPath();
      this.ctx.moveTo(x, baseLineY - tickH);
      this.ctx.lineTo(x, baseLineY);
      this.ctx.lineWidth = isZero ? 1.8 : (isMajor ? 1.2 : 0.9);
      this.ctx.strokeStyle = isZero
        ? this.palette.seal
        : (this.isDark
          ? `rgba(231, 225, 214, ${(alpha * (isMajor ? 0.72 : 0.36)).toFixed(2)})`
          : `rgba(39, 36, 31, ${(alpha * (isMajor ? 0.65 : 0.30)).toFixed(2)})`);
      this.ctx.stroke();

      if (isZero) {
        this.ctx.beginPath();
        this.ctx.arc(x, baseLineY - tickH - 4, 2.0, 0, Math.PI * 2);
        this.ctx.fillStyle = this.palette.seal;
        this.ctx.fill();
      }
    }

    // Center fixed seal-red needle indicator
    this.ctx.beginPath();
    this.ctx.moveTo(centerX, 3);
    this.ctx.lineTo(centerX, baseLineY + 2);
    this.ctx.lineWidth = 2.2;
    this.ctx.strokeStyle = this.palette.seal;
    this.ctx.stroke();
  }

  build() {
    Column({ space: 4 }) {
      Row({ space: 8 }) {
        if (this.label.length > 0) {
          Text(this.label)
            .fontSize(12)
            .fontColor(this.palette.inkSecond)
            .maxLines(1)
        }
        Blank()
        Text(this.displayText())
          .fontSize(12)
          .fontWeight(FontWeight.Medium)
          .fontColor(Math.abs((this.dragging ? this.liveValue : this.value) - this.resetValue) > 1e-3 ? this.palette.seal : this.palette.inkThird)
          .padding({ left: 8, right: 8, top: 2, bottom: 2 })
          .borderRadius(10)
          .backgroundColor(this.palette.grouped)
          .onClick(() => {
            if (Math.abs(this.value - this.resetValue) > 1e-3) {
              ArtVennHaptics.trigger('selection_tick');
              this.liveValue = this.resetValue;
              this.onDialStart();
              this.onChangeLive(this.resetValue);
              this.onCommit(this.resetValue);
              this.drawRuler();
            }
          })
      }
      .width('100%')

      Canvas(this.ctx)
        .width('100%')
        .height(38)
        .onReady(() => {
          this.drawRuler();
        })
        .onAreaChange(() => {
          this.drawRuler();
        })
        .gesture(
          GestureGroup(
            GestureMode.Exclusive,
            TapGesture({ count: 2 })
              .onAction(() => {
                ArtVennHaptics.trigger('selection_tick');
                this.liveValue = this.resetValue;
                this.onDialStart();
                this.onChangeLive(this.resetValue);
                this.onCommit(this.resetValue);
                this.drawRuler();
              }),
            PanGesture({ direction: PanDirection.Horizontal, distance: 2 })
              .onActionStart(() => {
                this.dragging = true;
                this.dragStartVal = this.value;
                this.liveValue = this.value;
                this.lastTickUnit = Math.round(this.value / Math.max(0.1, this.step));
                this.onDialStart();
              })
              .onActionUpdate((e: GestureEvent) => {
                const span = Math.max(1, this.max - this.min);
                const pxPerUnit = Math.max(3.2, Math.min(11.0, (this.measuredW * 0.76) / Math.min(span, 60)));
                const nextVal = this.clampAndQuantize(this.dragStartVal - e.offsetX / pxPerUnit);
                if (Math.abs(nextVal - this.liveValue) >= 1e-3) {
                  const unitIdx = Math.round(nextVal / Math.max(0.1, this.step));
                  if (unitIdx !== this.lastTickUnit && (Math.abs(nextVal - this.resetValue) < 1e-3 || Math.abs(unitIdx - this.lastTickUnit) >= 2)) {
                    this.lastTickUnit = unitIdx;
                    ArtVennHaptics.trigger('selection_tick');
                  }
                  this.liveValue = nextVal;
                  this.onChangeLive(nextVal);
                  this.drawRuler();
                }
              })
              .onActionEnd(() => {
                const finalVal = this.liveValue;
                this.dragging = false;
                this.onCommit(finalVal);
                this.drawRuler();
              })
              .onActionCancel(() => {
                const finalVal = this.liveValue;
                this.dragging = false;
                this.onCommit(finalVal);
                this.drawRuler();
              })
          )
        )
    }
    .width('100%')
  }
}
