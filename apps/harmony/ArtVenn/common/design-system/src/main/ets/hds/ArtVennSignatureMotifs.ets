import {
  HarmonyPalette,
  resolveHarmonyPalette
} from '../tokens/GeneratedHarmonyTokens';
import { ArtVennFontRegistry } from '../typography/ArtVennFontRegistry';
import { ArtVennHaptics } from '../haptics/ArtVennHaptics';
import { HdsSegmentOption, resolveSnappySpringCurve } from './HdsHarmonyPrimitives';

const CN_DIGITS: ReadonlyArray<string> = ['〇', '一', '二', '三', '四', '五', '六', '七', '八', '九'];

/** Formats positive integers into idiomatic classical Chinese numerals (`六`, `十二`, `二十三`). */
export function formatChineseCount(value: number): string {
  const n = Math.max(0, Math.floor(value));
  if (n === 0) {
    return '〇';
  }
  if (n < 10) {
    return CN_DIGITS[n];
  }
  if (n === 10) {
    return '十';
  }
  if (n < 20) {
    return `十${CN_DIGITS[n % 10]}`;
  }
  if (n < 100) {
    const tens = Math.floor(n / 10);
    const ones = n % 10;
    return ones === 0 ? `${CN_DIGITS[tens]}十` : `${CN_DIGITS[tens]}十${CN_DIGITS[ones]}`;
  }
  const str = `${n}`;
  let out = '';
  for (let i = 0; i < str.length; i++) {
    const code = str.charCodeAt(i) - 48;
    out += code >= 0 && code <= 9 ? CN_DIGITS[code] : str.charAt(i);
  }
  return out;
}

/** Formats ISO date strings into classical vertical colophon date tokens (`十二月廿五日`). */
export function formatVerticalChineseDate(iso: string): string {
  if (iso.length < 10) {
    return '今日';
  }
  const monthNum = parseInt(iso.slice(5, 7), 10);
  const dayNum = parseInt(iso.slice(8, 10), 10);
  if (!Number.isFinite(monthNum) || !Number.isFinite(dayNum) || monthNum < 1 || monthNum > 12 || dayNum < 1 || dayNum > 31) {
    return iso.slice(0, 10);
  }
  const monthStr = `${formatChineseCount(monthNum)}月`;
  let dayStr: string;
  if (dayNum === 20) {
    dayStr = '二十日';
  } else if (dayNum > 20 && dayNum < 30) {
    dayStr = `廿${CN_DIGITS[dayNum % 10]}日`;
  } else if (dayNum === 30) {
    dayStr = '三十日';
  } else if (dayNum === 31) {
    dayStr = '卅一日';
  } else {
    dayStr = `${formatChineseCount(dayNum)}日`;
  }
  return `${monthStr}${dayStr}`;
}

/** Formats ISO date strings into quiet feed date lines (`12月25日` or `2025年12月25日`). */
export function formatQuietFeedDate(iso: string): string {
  if (iso.length < 10) {
    return iso;
  }
  const year = iso.slice(0, 4);
  const month = parseInt(iso.slice(5, 7), 10);
  const day = parseInt(iso.slice(8, 10), 10);
  if (!Number.isFinite(month) || !Number.isFinite(day)) {
    return iso.slice(0, 10);
  }
  if (year === `${new Date().getFullYear()}`) {
    return `${month}月${day}日`;
  }
  return `${year}年${month}月${day}日`;
}

/** Normalizes province names for compact stage badges (drops trailing `省`, maps `台湾地区` -> `台湾`). */
export function formatProvinceStageBadge(rawProvince: string | undefined): string {
  if (rawProvince === undefined) {
    return '';
  }
  const trimmed = rawProvince.trim();
  if (trimmed.length === 0) {
    return '';
  }
  if (trimmed === '台湾地区') {
    return '台湾';
  }
  if (trimmed.endsWith('省') && trimmed.length > 1) {
    return trimmed.slice(0, trimmed.length - 1);
  }
  return trimmed;
}

/**
 * Traditional wooden studio plaque (`斋号`木牌):
 * - Fill `#B6997D` (light) / `#A98A6B` (dark), stroke `#795B40`, ink `#21150E`.
 * - Supports horizontal capsule pill (`PostHeader`, `Profile`, `CommentList`, `AnswerCard`)
 *   and vertical `18vp` column plaque (`题跋` 落款列).
 */
@ComponentV2
export struct ArtVennWoodenPlaque {
  @Param @Require studioName: string;
  @Param isDark: boolean = false;
  @Param vertical: boolean = false;
  @Param fontSizeFp: number = 11;

  private verticalChars(): string[] {
    return Array.from(this.studioName.trim());
  }

  build() {
    if (this.studioName.trim().length > 0) {
      if (this.vertical) {
        Column({ space: 1 }) {
          ForEach(this.verticalChars(), (ch: string, idx: number) => {
            Text(ch)
              .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
              .fontSize(this.fontSizeFp)
              .fontWeight(FontWeight.Medium)
              .fontColor('#21150E')
              .lineHeight(this.fontSizeFp + 2)
          }, (ch: string, idx: number) => `vp_${idx}_${ch}`)
        }
        .width(18)
        .padding({ top: 5, bottom: 5, left: 2, right: 2 })
        .alignItems(HorizontalAlign.Center)
        .backgroundColor(this.isDark ? '#A98A6B' : '#B6997D')
        .border({ width: 1.0, color: '#BF795B40' })
        .borderRadius(3)
      } else {
        Text(this.studioName.trim())
          .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
          .fontSize(this.fontSizeFp)
          .fontWeight(FontWeight.Medium)
          .fontColor('#21150E')
          .padding({ left: 6, right: 6, top: 2, bottom: 2 })
          .backgroundColor(this.isDark ? '#A98A6B' : '#B6997D')
          .border({ width: 0.8, color: '#BF795B40' })
          .borderRadius(3)
      }
    }
  }
}

/** Normalizes a studio name or nickname into a classic 4-char (`2x2`) or 9-char (`3x3`) RTL seal inscription. */
export function buildSealCarvingGlyphs(studioOrName: string): string[] {
  const raw = studioOrName.trim().replace(/\s+/g, '');
  const chars: string[] = Array.from(raw);
  if (chars.length === 0) {
    return ['游', '于', '艺', '印'];
  }
  if (chars.length === 1) {
    return [chars[0], '氏', '之', '印'];
  }
  if (chars.length === 2) {
    return [chars[0], chars[1], '之', '印'];
  }
  if (chars.length === 3) {
    return [chars[0], chars[1], chars[2], '印'];
  }
  if (chars.length === 4) {
    return chars;
  }
  const nine: string[] = chars.slice(0, 8);
  while (nine.length < 8) {
    nine.push('之');
  }
  nine.push('印');
  return nine;
}

/**
 * Carved vermilion personal seal (`个人篆印` Canvas):
 * - Right-to-left vertical white serif glyphs on `#B34A32` vermilion (`5%` corner radius)
 * - 26 deterministic weathered stone flecks so impressions on Xuan paper feel authentic.
 */
@ComponentV2
export struct ArtVennPersonalSeal {
  @Param @Require label: string;
  @Param sizeVp: number = 64;
  @Param isDark: boolean = false;
  @Param watermarkOpacity: number = 1.0;

  private readonly settings: RenderingContextSettings = new RenderingContextSettings(true);
  private readonly ctx: CanvasRenderingContext2D = new CanvasRenderingContext2D(this.settings);
  private ready: boolean = false;
  private lastSealSizeVp: number = -1;

  @Monitor('label', 'sizeVp', 'isDark', 'watermarkOpacity')
  onSealInputsChanged(): void {
    if (this.ready) {
      this.drawSeal();
    }
  }

  private drawSeal(): void {
    const s = Math.max(18, this.sizeVp);
    this.ctx.clearRect(0, 0, s, s);
    const radius = Math.max(2, s * 0.055);

    this.ctx.save();
    this.ctx.globalAlpha = Math.max(0.08, Math.min(1.0, this.watermarkOpacity));

    // Vermilion seal body
    this.ctx.fillStyle = '#B34A32';
    this.ctx.beginPath();
    this.ctx.moveTo(radius, 0);
    this.ctx.lineTo(s - radius, 0);
    this.ctx.quadraticCurveTo(s, 0, s, radius);
    this.ctx.lineTo(s, s - radius);
    this.ctx.quadraticCurveTo(s, s, s - radius, s);
    this.ctx.lineTo(radius, s);
    this.ctx.quadraticCurveTo(0, s, 0, s - radius);
    this.ctx.lineTo(0, radius);
    this.ctx.quadraticCurveTo(0, 0, radius, 0);
    this.ctx.closePath();
    this.ctx.fill();

    // Inner stone rim
    const pad = Math.max(1.5, s * 0.06);
    this.ctx.strokeStyle = '#FFF8F0';
    this.ctx.lineWidth = Math.max(0.8, s * 0.022);
    this.ctx.strokeRect(pad, pad, s - pad * 2, s - pad * 2);

    // Carved right-to-left vertical character grid (2x2 or 3x3)
    const glyphs = buildSealCarvingGlyphs(this.label);
    const gridN = glyphs.length > 4 ? 3 : 2;
    const inner = s - pad * 2.4;
    const cell = inner / gridN;
    const startOffset = pad * 1.2;
    const fontSize = Math.round(cell * 0.76);
    const family = ArtVennFontRegistry.resolveCanvasFamily('editorial');

    this.ctx.fillStyle = '#FFFDF8';
    this.ctx.font = `600 ${fontSize}vp ${family}`;
    this.ctx.textAlign = 'center';
    this.ctx.textBaseline = 'middle';

    for (let col = 0; col < gridN; col++) {
      // Right-to-left columns: col 0 is rightmost
      const cx = s - startOffset - col * cell - cell / 2;
      for (let row = 0; row < gridN; row++) {
        const idx = col * gridN + row;
        if (idx < glyphs.length) {
          const cy = startOffset + row * cell + cell / 2;
          this.ctx.fillText(glyphs[idx], cx, cy);
        }
      }
    }

    // 26 deterministic weathered stone flecks in warm Xuan paper color
    const paperFleck = this.isDark ? '#24231F' : '#F4F0E6';
    this.ctx.fillStyle = paperFleck;
    let seed = 2166136261;
    for (let i = 0; i < this.label.length; i++) {
      seed = Math.imul(seed ^ this.label.charCodeAt(i), 16777619) >>> 0;
    }
    for (let f = 0; f < 26; f++) {
      seed = (Math.imul(seed, 1664525) + 1013904223) >>> 0;
      const fx = ((seed & 0xFFFF) / 65535) * s;
      const fy = (((seed >>> 16) & 0xFFFF) / 65535) * s;
      const fr = Math.max(0.6, s * 0.014 * (0.6 + (f % 3) * 0.35));
      this.ctx.beginPath();
      this.ctx.arc(fx, fy, fr, 0, Math.PI * 2);
      this.ctx.fill();
    }

    this.ctx.restore();
  }

  build() {
    Canvas(this.ctx)
      .width(this.sizeVp)
      .height(this.sizeVp)
      .renderGroup(true)
      .onReady(() => {
        this.ready = true;
        this.lastSealSizeVp = this.sizeVp;
        this.drawSeal();
      })
      .onAreaChange((_oldArea: Area, newArea: Area) => {
        const w = Number(newArea.width);
        if (this.ready && Number.isFinite(w) && w > 0 && Math.abs(w - this.lastSealSizeVp) >= 2) {
          this.lastSealSizeVp = w;
          this.drawSeal();
        }
      })
  }
}

/**
 * HarmonyOS HDS Inline Tab Strip with Stretching `3vp` Vermilion Seal Indicator (`TabMark`):
 * - Supports `rightToLeft` ordering for Calligraphy Mode (`释文 ← 档案 ← 研究 ← 来源`).
 * - Tracks continuous swipe `progress` (`0 .. options.length - 1`): leading edge stretches
 *   ahead (`lead = min(t * 2, 1)`) while trailing edge catches up (`trail = max(t * 2 - 1, 0)`),
 *   and only the active/approaching tab reveals its `SymbolGlyph` so total width never jitters.
 */
@ComponentV2
export struct HdsStretchingTabStrip {
  @Param @Require options: ReadonlyArray<HdsSegmentOption>;
  @Param @Require selectedId: string;
  @Param progress: number = -1;
  @Param isDragging: boolean = false;
  @Param rightToLeft: boolean = false;
  @Param isDark: boolean = false;
  @Param reduceMotion: boolean = false;
  @Param itemWidthVp: number = 74;
  @Param onSelect: (id: string, logicalIndex: number) => void = () => {};

  @Computed
  get palette(): HarmonyPalette {
    return resolveHarmonyPalette(this.isDark);
  }

  @Computed
  get visualOptions(): HdsSegmentOption[] {
    const copy = this.options.slice();
    if (this.rightToLeft) {
      copy.reverse();
    }
    return copy;
  }

  private logicalSelectedIndex(): number {
    for (let i = 0; i < this.options.length; i++) {
      if (this.options[i].id === this.selectedId) {
        return i;
      }
    }
    return 0;
  }

  private effectiveLogicalProgress(): number {
    const count = this.options.length;
    if (count <= 1) {
      return 0;
    }
    if (this.progress >= 0 && Number.isFinite(this.progress)) {
      return Math.max(0, Math.min(count - 1, this.progress));
    }
    return this.logicalSelectedIndex();
  }

  private visualProgress(): number {
    const count = this.options.length;
    if (count <= 1) {
      return 0;
    }
    const lp = this.effectiveLogicalProgress();
    return this.rightToLeft ? (count - 1 - lp) : lp;
  }

  private nearWeightForVisualIndex(vIdx: number): number {
    const dist = Math.abs(this.visualProgress() - vIdx);
    return Math.max(0, Math.min(1, 1 - dist));
  }

  private indicatorLeftVp(): number {
    const count = this.options.length;
    if (count === 0) {
      return 0;
    }
    const vp = this.visualProgress();
    const fromIdx = Math.floor(vp);
    const toIdx = Math.min(count - 1, fromIdx + 1);
    const t = vp - fromIdx;
    const trail = Math.max(0, t * 2 - 1);
    const w = this.itemWidthVp;
    const restInset = w * 0.28;
    const leftEdge = (fromIdx + trail) * w + restInset;
    return Math.round(leftEdge * 10) / 10;
  }

  private indicatorWidthVp(): number {
    const count = this.options.length;
    if (count === 0) {
      return 0;
    }
    const vp = this.visualProgress();
    const fromIdx = Math.floor(vp);
    const t = vp - fromIdx;
    const lead = Math.min(1, t * 2);
    const trail = Math.max(0, t * 2 - 1);
    const w = this.itemWidthVp;
    const restWidth = Math.max(14, w * 0.44);
    const stretchExtra = Math.max(0, lead - trail) * w;
    return Math.round((restWidth + stretchExtra) * 10) / 10;
  }

  build() {
    Column({ space: 1 }) {
      Row({ space: 0 }) {
        ForEach(this.visualOptions, (opt: HdsSegmentOption, vIdx: number) => {
          Row({ space: 4 }) {
            if (opt.symbol !== undefined && this.nearWeightForVisualIndex(vIdx) > 0.15) {
              SymbolGlyph(opt.symbol)
                .fontSize(14)
                .fontColor([this.nearWeightForVisualIndex(vIdx) > 0.55 ? this.palette.seal : this.palette.inkThird])
                .opacity(this.nearWeightForVisualIndex(vIdx))
                .scale({
                  x: Math.max(0.4, this.nearWeightForVisualIndex(vIdx)),
                  y: Math.max(0.4, this.nearWeightForVisualIndex(vIdx))
                })
            }
            Text(opt.label)
              .fontFamily(ArtVennFontRegistry.resolveFamily('interface'))
              .fontSize(15.5)
              .minFontSize(10)
              .maxFontScale(1.35)
              .fontWeight(this.nearWeightForVisualIndex(vIdx) > 0.55 ? FontWeight.Bold : FontWeight.Medium)
              .fontColor(this.nearWeightForVisualIndex(vIdx) > 0.55 ? this.palette.ink : this.palette.inkThird)
              .maxLines(1)
          }
          .width(this.itemWidthVp)
          .height(34)
          .responseRegion({ x: 0, y: -5, width: this.itemWidthVp, height: 44 })
          .justifyContent(FlexAlign.Center)
          .alignItems(VerticalAlign.Center)
          .onClick(() => {
            const count = this.options.length;
            const logicalIdx = this.rightToLeft ? (count - 1 - vIdx) : vIdx;
            if (opt.id !== this.selectedId) {
              ArtVennHaptics.trigger('selection_tick');
            }
            this.onSelect(opt.id, logicalIdx);
          })
        }, (opt: HdsSegmentOption, vIdx: number) => `st_tab_${vIdx}_${opt.id}_${opt.label}`)
      }

      // 3vp stretching seal-red capsule indicator track:
      // 1:1 zero-lag finger tracking during active swipe (`isDragging`), crisp physical spring settle on tap/release!
      Stack({ alignContent: Alignment.TopStart }) {
        Row()
          .width(this.indicatorWidthVp())
          .height(3)
          .borderRadius(1.5)
          .backgroundColor(this.palette.seal)
          .translate({ x: this.indicatorLeftVp(), y: 0 })
          .animation(
            this.isDragging || this.reduceMotion
              ? { duration: 0, curve: Curve.Linear }
              : { curve: resolveSnappySpringCurve(false) }
          )
      }
      .width(this.options.length * this.itemWidthVp)
      .height(4)
    }
    .alignItems(HorizontalAlign.Start)
  }
}
