import { LengthMetricsUnit } from '@kit.ArkUI';
import {
  HarmonyPalette,
  resolveHarmonyPalette
} from '../tokens/GeneratedHarmonyTokens';
import { ArtVennFontRegistry } from '../typography/ArtVennFontRegistry';

export type ArtworkPlateStyle = 'rubbing_cliff' | 'scroll_ink' | 'rubbing_obsidian' | 'no_media';

/**
 * Resolves the procedural plate style strictly behind Debug QA showcase mode AND
 * exact synthetic `qa-synthetic-` / `qa-m-` IDs. In Release builds (`allowQaShowcase = false`)
 * or for any real Catalog/Timeline record lacking media, ALWAYS returns `'no_media'` so
 * fabricated demonstration rubbings/scrolls can never appear on a real record.
 */
export function resolveArtworkPlateStyle(
  allowQaShowcase: boolean,
  itemId: string,
  mediaId: string
): ArtworkPlateStyle {
  if (!allowQaShowcase) {
    return 'no_media';
  }
  const hasQaPrefix = itemId.startsWith('qa-synthetic-') || mediaId.startsWith('qa-m-');
  if (!hasQaPrefix) {
    return 'no_media';
  }
  if (itemId === 'qa-synthetic-shimen' || mediaId.startsWith('qa-m-shimen-')) {
    return 'rubbing_cliff';
  }
  if (itemId === 'qa-synthetic-lanting' || mediaId.startsWith('qa-m-lanting-')) {
    return 'scroll_ink';
  }
  if (itemId === 'qa-synthetic-caocuan' || mediaId.startsWith('qa-m-cao-')) {
    return 'rubbing_obsidian';
  }
  return 'no_media';
}

/**
 * Museum-grade procedural artwork plate rendered via `LengthMetricsUnit.PX` Canvas:
 * - Strictly behind `allowQaShowcase` (Debug QA only) + exact `qa-synthetic-` / `qa-m-` IDs:
 *   authentic Han cliff/obsidian stone rubbings and antique Tang silk/Xuan-paper scrolls.
 * - Release builds and all real records missing media: quiet Xuan-paper `暂无公开图像` plate.
 */
@ComponentV2
export struct ArtVennArtworkPlate {
  @Param itemId: string = '';
  @Param mediaId: string = '';
  @Param title: string = '';
  @Param subtitle: string = '';
  @Param isDark: boolean = false;
  @Param allowQaShowcase: boolean = false;

  private readonly settings: RenderingContextSettings = new RenderingContextSettings(true);
  private readonly ctx: CanvasRenderingContext2D = new CanvasRenderingContext2D(this.settings, LengthMetricsUnit.PX);

  @Computed
  get palette(): HarmonyPalette {
    return resolveHarmonyPalette(this.isDark);
  }

  @Monitor('itemId', 'mediaId', 'title', 'subtitle', 'isDark', 'allowQaShowcase')
  onPlateInputsChanged(): void {
    this.drawPlate();
  }

  private plateStyle(): ArtworkPlateStyle {
    return resolveArtworkPlateStyle(this.allowQaShowcase, this.itemId, this.mediaId);
  }

  private drawPlate(): void {
    const w = this.ctx.width;
    const h = this.ctx.height;
    if (w <= 0 || h <= 0) {
      return;
    }
    this.ctx.clearRect(0, 0, w, h);
    const kind = this.plateStyle();
    if (kind === 'rubbing_cliff') {
      this.drawStoneRubbing(w, h, '#22201D', '#2D2A25', '#DCD4C4', '漢中石門', this.mediaId.endsWith('-2'));
    } else if (kind === 'rubbing_obsidian') {
      this.drawStoneRubbing(w, h, '#1A1918', '#252320', '#E8E2D6', '郃陽曹全', false);
    } else if (kind === 'scroll_ink') {
      this.drawInkScroll(w, h, this.mediaId.endsWith('-2') ? 2 : (this.mediaId.endsWith('-3') ? 3 : 1));
    } else {
      this.drawQuietNoMediaPlate(w, h);
    }
  }

  private drawStoneRubbing(
    w: number,
    h: number,
    groundHex: string,
    grainHex: string,
    inkHex: string,
    sealText: string,
    detailZoom: boolean
  ): void {
    const c = this.ctx;
    c.fillStyle = groundHex;
    c.fillRect(0, 0, w, h);

    // Subtle stone texture striations & weathered mineral speckles
    c.strokeStyle = grainHex;
    c.lineWidth = Math.max(1, w * 0.002);
    for (let i = 0; i < 24; i++) {
      const y = (h / 24) * i + ((i * 37) % 13);
      c.beginPath();
      c.moveTo(0, y);
      c.lineTo(w, y + ((i % 3) - 1) * (h * 0.015));
      c.stroke();
    }

    // Fine rubbing frame margin
    const padX = w * 0.07;
    const padY = h * 0.07;
    c.strokeStyle = '#3F3A33';
    c.lineWidth = Math.max(1, w * 0.003);
    c.strokeRect(padX, padY, w - padX * 2, h - padY * 2);

    if (detailZoom) {
      // Enlarged single-character rubbing detail («命» / «頌»)
      const glyphSize = Math.round(Math.min(w, h) * 0.52);
      c.fillStyle = inkHex;
      c.font = `${glyphSize}px serif`;
      c.textAlign = 'center';
      c.textBaseline = 'middle';
      c.fillText('命', w * 0.5, h * 0.48);

      c.fillStyle = '#8C8477';
      c.font = `${Math.round(Math.min(w, h) * 0.045)}px serif`;
      c.fillText('漢石門頌 · 局部放大拓片', w * 0.5, h * 0.84);
    } else {
      // Classical vertical right-to-left inscription columns
      const cols: ReadonlyArray<string> = sealText === '漢中石門'
        ? [
            '惟坤靈定位',
            '川澤股躬澤',
            '有所注川有',
            '所通余谷之',
            '高祖受命興',
            '鑿通石門頌'
          ]
        : [
            '君諱全字景',
            '完敦煌效谷',
            '人也其先蓋',
            '周之胄武王',
            '秉乾之機福',
            '中平二年立'
          ];
      const leftSealMargin = w * 0.14;
      const innerW = w - padX * 2.4 - leftSealMargin;
      const innerH = h - padY * 2.6;
      const colStep = innerW / cols.length;
      const fontSize = Math.round(Math.min(colStep * 0.66, innerH / 6.2));
      c.fillStyle = inkHex;
      c.font = `${fontSize}px serif`;
      c.textAlign = 'center';
      c.textBaseline = 'middle';

      for (let colIdx = 0; colIdx < cols.length; colIdx++) {
        const x = w - padX * 1.2 - colStep * (colIdx + 0.5);
        // Hairline rubbing column guide
        c.strokeStyle = '#33302B';
        c.lineWidth = 1;
        c.beginPath();
        c.moveTo(x + colStep * 0.48, padY * 1.25);
        c.lineTo(x + colStep * 0.48, h - padY * 1.25);
        c.stroke();

        const chars = cols[colIdx];
        const rowStep = innerH / chars.length;
        for (let r = 0; r < chars.length; r++) {
          const y = padY * 1.35 + rowStep * (r + 0.5);
          c.fillText(chars.charAt(r), x, y);
        }
      }
    }

    // Authentic vermilion collector seal stamp in the dedicated quiet lower-left rubbing margin
    const sealSize = Math.min(w, h) * 0.095;
    this.drawSealStamp(padX * 1.3, h - padY * 1.3 - sealSize, sealSize, sealText.slice(0, 4));
  }

  private drawInkScroll(w: number, h: number, slideIndex: number): void {
    const c = this.ctx;
    // Silk mounting border
    c.fillStyle = '#D9CEB8';
    c.fillRect(0, 0, w, h);

    // Antique Xuan-paper scroll body
    const mountX = w * 0.05;
    const mountY = h * 0.08;
    c.fillStyle = '#EFE6D2';
    c.fillRect(mountX, mountY, w - mountX * 2, h - mountY * 2);

    // Subtle silk brocade edge rule
    c.strokeStyle = '#C4B699';
    c.lineWidth = Math.max(1.5, w * 0.004);
    c.strokeRect(mountX, mountY, w - mountX * 2, h - mountY * 2);

    const cols: ReadonlyArray<string> = slideIndex === 2
      ? [
          '此地有崇山峻嶺',
          '茂林修竹又有清',
          '流激湍映帶左右',
          '引以為流觴曲水',
          '列坐其次一觴詠'
        ]
      : (slideIndex === 3
        ? [
            '仰觀宇宙之大',
            '俯察品類之盛',
            '所以游目騁懷',
            '足以極視聽娛',
            '信可樂也永和'
          ]
        : [
            '永和九年歲在癸',
            '丑暮春之初會于',
            '會稽山陰之蘭亭',
            '修禊事也群賢畢',
            '至少長咸集兰亭'
          ]);

    const innerW = w - mountX * 3.4;
    const innerH = h - mountY * 2.6;
    const colStep = innerW / cols.length;
    const fontSize = Math.round(Math.min(colStep * 0.56, innerH / 7.2));

    // Soft vertical 乌丝栏 ruling
    c.strokeStyle = '#DDD1B8';
    c.lineWidth = 1;
    for (let i = 0; i <= cols.length; i++) {
      const gx = w - mountX * 1.7 - colStep * i;
      c.beginPath();
      c.moveTo(gx, mountY * 1.25);
      c.lineTo(gx, h - mountY * 1.25);
      c.stroke();
    }

    c.fillStyle = '#25211B';
    c.font = `${fontSize}px serif`;
    c.textAlign = 'center';
    c.textBaseline = 'middle';

    for (let colIdx = 0; colIdx < cols.length; colIdx++) {
      const x = w - mountX * 1.7 - colStep * (colIdx + 0.5);
      const chars = cols[colIdx];
      const rowStep = innerH / chars.length;
      for (let r = 0; r < chars.length; r++) {
        const y = mountY * 1.35 + rowStep * (r + 0.5);
        c.fillText(chars.charAt(r), x, y);
      }
    }

    // Imperial `神龍` vermilion half-seal at upper right & collector seal at lower left
    this.drawSealStamp(w - mountX * 2.6, mountY * 1.35, Math.min(w, h) * 0.085, '神龍');
    this.drawSealStamp(mountX * 1.5, h - mountY * 2.6, Math.min(w, h) * 0.095, '蘭亭珍賞');
  }

  private drawQuietNoMediaPlate(w: number, h: number): void {
    const c = this.ctx;
    c.fillStyle = this.isDark ? '#24221E' : '#EAE3D5';
    c.fillRect(0, 0, w, h);

    const pad = Math.min(w, h) * 0.09;
    c.strokeStyle = this.isDark ? '#3F3B34' : '#CFC5B4';
    c.lineWidth = Math.max(1, w * 0.003);
    c.strokeRect(pad, pad, w - pad * 2, h - pad * 2);

    const label = this.title.length > 0 ? this.title.slice(0, 12) : '无图像档案';
    const maxTitlePx = Math.max(12, Math.floor((w - pad * 2.8) / Math.max(label.length, 1)));
    const titlePx = Math.round(Math.min(Math.min(w, h) * 0.068, maxTitlePx));
    c.fillStyle = this.isDark ? '#CFC7BA' : '#524C43';
    c.font = `${titlePx}px serif`;
    c.textAlign = 'center';
    c.textBaseline = 'middle';
    c.fillText(label, w * 0.5, h * 0.46);

    c.fillStyle = this.isDark ? '#8E867B' : '#7B7368';
    c.font = `${Math.round(Math.min(w, h) * 0.045)}px sans-serif`;
    c.fillText(this.subtitle.length > 0 ? this.subtitle : '暂无公开图像', w * 0.5, h * 0.58);
  }

  private drawSealStamp(x: number, y: number, size: number, text: string): void {
    const c = this.ctx;
    const s = Math.max(22, size);
    c.fillStyle = '#B34A32';
    c.fillRect(x, y, s, s);
    c.strokeStyle = '#F4F0E6';
    c.lineWidth = Math.max(1, s * 0.05);
    c.strokeRect(x + s * 0.08, y + s * 0.08, s * 0.84, s * 0.84);

    c.fillStyle = '#F8F4EA';
    c.textAlign = 'center';
    c.textBaseline = 'middle';
    if (text.length <= 2) {
      c.font = `${Math.round(s * 0.42)}px serif`;
      c.fillText(text.charAt(0), x + s * 0.5, y + s * 0.32);
      if (text.length > 1) {
        c.fillText(text.charAt(1), x + s * 0.5, y + s * 0.7);
      }
    } else {
      c.font = `${Math.round(s * 0.34)}px serif`;
      c.fillText(text.charAt(0), x + s * 0.68, y + s * 0.33);
      c.fillText(text.charAt(1), x + s * 0.68, y + s * 0.7);
      c.fillText(text.charAt(2), x + s * 0.32, y + s * 0.33);
      c.fillText(text.charAt(3), x + s * 0.32, y + s * 0.7);
    }
  }

  build() {
    Stack({ alignContent: Alignment.Center }) {
      Canvas(this.ctx)
        .width('100%')
        .height('100%')
        .onReady(() => {
          this.drawPlate();
        })
        .onAreaChange(() => {
          this.drawPlate();
        })
    }
    .width('100%')
    .height('100%')
    .backgroundColor(this.palette.mat)
  }
}

export function resolveArtworkEditorialFont(): string {
  return ArtVennFontRegistry.resolveFamily('editorial');
}
