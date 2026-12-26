import { LengthMetricsUnit } from '@kit.ArkUI';
import {
  HarmonyPalette,
  resolveHarmonyPalette
} from '../tokens/GeneratedHarmonyTokens';
import { ArtVennFontRegistry } from '../typography/ArtVennFontRegistry';

export type ArtworkPlateStyle = 'rubbing_cliff' | 'scroll_ink' | 'rubbing_obsidian' | 'no_media';

function matchesPrefixList(target: string, prefixes: ReadonlyArray<string>): boolean {
  for (let i = 0; i < prefixes.length; i++) {
    if (target === prefixes[i] || target.startsWith(`${prefixes[i]}-`)) {
      return true;
    }
  }
  return false;
}

const CLIFF_ITEM_PREFIXES: ReadonlyArray<string> = [
  'qa-synthetic-shimen',
  'qa-synthetic-liqi',
  'qa-synthetic-xixia',
  'qa-synthetic-tl-shimen',
  'qa-synthetic-tl-liqi',
  'qa-synthetic-tl-yiying',
  'qa-synthetic-tl-shichen',
  'qa-synthetic-art-shimen',
  'qa-synthetic-col-han'
];

const CLIFF_MEDIA_PREFIXES: ReadonlyArray<string> = [
  'qa-m-shimen',
  'qa-m-liqi',
  'qa-m-xixia',
  'qa-m-art-shimen',
  'qa-m-col-han'
];

const OBSIDIAN_ITEM_PREFIXES: ReadonlyArray<string> = [
  'qa-synthetic-caocuan',
  'qa-synthetic-zhangmenglong',
  'qa-synthetic-jiuchenggong',
  'qa-synthetic-yanqinli',
  'qa-synthetic-tl-oracle',
  'qa-synthetic-tl-maogong',
  'qa-synthetic-tl-shigu',
  'qa-synthetic-tl-yishan',
  'qa-synthetic-tl-caocuan',
  'qa-synthetic-tl-zml',
  'qa-synthetic-tl-jcg',
  'qa-synthetic-tl-yan',
  'qa-synthetic-tl-jin',
  'qa-synthetic-art-exhibit',
  'qa-synthetic-art-rubbing',
  'qa-synthetic-col-rubbing',
  'qa-synthetic-adraft'
];

const OBSIDIAN_MEDIA_PREFIXES: ReadonlyArray<string> = [
  'qa-m-cao',
  'qa-m-zml',
  'qa-m-jcg',
  'qa-m-yan',
  'qa-m-oracle',
  'qa-m-maogong',
  'qa-m-shigu',
  'qa-m-yishan',
  'qa-m-jin',
  'qa-m-art-exhibit',
  'qa-m-art-rubbing',
  'qa-m-col-rubbing',
  'qa-m-ready-stele'
];

const SCROLL_ITEM_PREFIXES: ReadonlyArray<string> = [
  'qa-synthetic-lanting',
  'qa-synthetic-hanshi',
  'qa-synthetic-work',
  'qa-synthetic-tl-lanting',
  'qa-synthetic-tl-hanshi',
  'qa-synthetic-tl-zhao',
  'qa-synthetic-tl-wen',
  'qa-synthetic-tl-wu',
  'qa-synthetic-art-lanting',
  'qa-synthetic-art-pub',
  'qa-synthetic-col-jintang'
];

const SCROLL_MEDIA_PREFIXES: ReadonlyArray<string> = [
  'qa-m-lanting',
  'qa-m-hanshi',
  'qa-m-work',
  'qa-m-pub',
  'qa-m-draft',
  'qa-m-ready',
  'qa-m-bg',
  'qa-m-av',
  'qa-m-art-lanting',
  'qa-m-col-jintang',
  'qa-m-zhao',
  'qa-m-wen',
  'qa-m-wu'
];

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
  if (itemId === 'qa-synthetic-no-media' || mediaId === 'qa-m-no-media') {
    return 'no_media';
  }
  if (matchesPrefixList(itemId, CLIFF_ITEM_PREFIXES) || matchesPrefixList(mediaId, CLIFF_MEDIA_PREFIXES)) {
    return 'rubbing_cliff';
  }
  if (matchesPrefixList(itemId, OBSIDIAN_ITEM_PREFIXES) || matchesPrefixList(mediaId, OBSIDIAN_MEDIA_PREFIXES)) {
    return 'rubbing_obsidian';
  }
  if (matchesPrefixList(itemId, SCROLL_ITEM_PREFIXES) || matchesPrefixList(mediaId, SCROLL_MEDIA_PREFIXES)) {
    return 'scroll_ink';
  }
  return 'no_media';
}

interface RubbingInscriptionSpec {
  readonly seal: string;
  readonly zoomGlyph: string;
  readonly zoomCaption: string;
  readonly columns: ReadonlyArray<string>;
}

function resolveRubbingSpec(itemId: string, mediaId: string): RubbingInscriptionSpec {
  const key = `${itemId}:${mediaId}`;
  if (key.includes('liqi') || key.includes('yiying') || key.includes('shichen')) {
    return {
      seal: '魯相禮器',
      zoomGlyph: '禮',
      zoomCaption: '漢禮器碑 · 局部放大拓片',
      columns: [
        '惟永壽二年',
        '青龍在涒灘',
        '霜月之靈皇',
        '極之日魯相',
        '河南京韓君',
        '修造禮器碑'
      ]
    };
  }
  if (key.includes('zhangmenglong') || key.includes('zml')) {
    return {
      seal: '魏張猛龍',
      zoomGlyph: '龍',
      zoomCaption: '北魏張猛龍碑 · 局部精拓',
      columns: [
        '君諱猛龍字',
        '神囧南陽白',
        '水人也其氏',
        '族分興源流',
        '所出故已備',
        '正光三年立'
      ]
    };
  }
  if (key.includes('jiuchenggong') || key.includes('jcg')) {
    return {
      seal: '九成宮碑',
      zoomGlyph: '泉',
      zoomCaption: '唐九成宮醴泉銘 · 善拓',
      columns: [
        '九成宮醴泉',
        '銘秘書監檢',
        '校侍中鉅鹿',
        '郡公臣魏徵',
        '奉敕撰歐陽',
        '詢奉敕正書'
      ]
    };
  }
  if (key.includes('yanqinli') || key.includes('yan')) {
    return {
      seal: '唐顏勤禮',
      zoomGlyph: '顏',
      zoomCaption: '唐顏勤禮碑 · 局部精拓',
      columns: [
        '唐故秘書省',
        '著作郎夔州',
        '都督府長史',
        '護軍顏君碑',
        '曾孫魯郡公',
        '真卿撰並書'
      ]
    };
  }
  if (key.includes('oracle') || key.includes('maogong') || key.includes('shigu') || key.includes('yishan')) {
    return {
      seal: '吉金貞石',
      zoomGlyph: '鼎',
      zoomCaption: '商周秦刻辭 · 傳拓精影',
      columns: [
        '吉金貞石錄',
        '鐘鼎彝器款',
        '秦漢刻石文',
        '篆籀古意存',
        '金石永壽考',
        '觀碑閣珍藏'
      ]
    };
  }
  if (key.includes('cao') || key.includes('exhibit') || key.includes('rubbing')) {
    return {
      seal: '郃陽曹全',
      zoomGlyph: '全',
      zoomCaption: '漢曹全碑 · 明拓字口精影',
      columns: [
        '君諱全字景',
        '完敦煌效谷',
        '人也其先蓋',
        '周之胄武王',
        '秉乾之機福',
        '中平二年立'
      ]
    };
  }
  return {
    seal: '漢中石門',
    zoomGlyph: '命',
    zoomCaption: '漢石門頌 · 局部放大拓片',
    columns: [
      '惟坤靈定位',
      '川澤股躬澤',
      '有所注川有',
      '所通余谷之',
      '高祖受命興',
      '鑿通石門頌'
    ]
  };
}

interface ScrollInscriptionSpec {
  readonly topSeal: string;
  readonly bottomSeal: string;
  readonly columns: ReadonlyArray<string>;
}

function resolveScrollSpec(itemId: string, mediaId: string, slideIndex: number): ScrollInscriptionSpec {
  const key = `${itemId}:${mediaId}`;
  if (key.includes('hanshi')) {
    return {
      topSeal: '東坡',
      bottomSeal: '寒食珍賞',
      columns: slideIndex === 2
        ? [
            '臥聞海棠花',
            '泥污燕支雪',
            '闇中偷負去',
            '夜半真有力',
            '何殊病少年',
            '病起頭已白'
          ]
        : [
            '自我來黃州',
            '已過三寒食',
            '年年欲惜春',
            '春去不容惜',
            '今年又苦雨',
            '兩月秋蕭瑟'
          ]
    };
  }
  if (key.includes('shimen-copy') || key.includes('pub-1')) {
    return {
      topSeal: '褒斜',
      bottomSeal: '墨卿臨古',
      columns: slideIndex === 2
        ? [
            '褒谷危崖聳',
            '摩石紀漢功',
            '圓筆含篆意',
            '開張氣自雄',
            '墨卿燈下識'
          ]
        : [
            '臨池學漢隸',
            '石門最奇逸',
            '長槍大戟姿',
            '瘦勁見骨力',
            '冬夜試兼毫'
          ]
    };
  }
  if (key.includes('lanting-night') || key.includes('pub-2')) {
    return {
      topSeal: '右軍',
      bottomSeal: '春夜讀帖',
      columns: [
        '永和觴詠處',
        '群賢集竹林',
        '神龍傳妙墨',
        '牽絲映初心',
        '春夜展卷讀'
      ]
    };
  }
  if (
    key.includes('work-') ||
    key.includes('pub-') ||
    key.includes('draft-') ||
    key.includes('ready-') ||
    key.includes('bg-') ||
    key.includes('av-')
  ) {
    return {
      topSeal: '清風',
      bottomSeal: '清風齋印',
      columns: slideIndex === 2
        ? [
            '逆入平出勢',
            '萬毫齊力行',
            '不求雕飾美',
            '唯取石門神',
            '書友共賞析'
          ]
        : [
            '清風明月夜',
            '展卷臨漢隸',
            '逆鋒起筆健',
            '屋漏痕自見',
            '墨氣潤宣州'
          ]
    };
  }
  return {
    topSeal: '神龍',
    bottomSeal: '蘭亭珍賞',
    columns: slideIndex === 2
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
          ])
  };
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
    const spec = resolveRubbingSpec(this.itemId, this.mediaId);
    if (kind === 'rubbing_cliff') {
      this.drawStoneRubbing(w, h, '#22201D', '#2D2A25', '#DCD4C4', spec, this.mediaId.endsWith('-2'));
    } else if (kind === 'rubbing_obsidian') {
      this.drawStoneRubbing(w, h, '#1A1918', '#252320', '#E8E2D6', spec, this.mediaId.endsWith('-2'));
    } else if (kind === 'scroll_ink') {
      const slide = this.mediaId.endsWith('-2') ? 2 : (this.mediaId.endsWith('-3') ? 3 : 1);
      this.drawInkScroll(w, h, resolveScrollSpec(this.itemId, this.mediaId, slide));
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
    spec: RubbingInscriptionSpec,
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
      const glyphSize = Math.round(Math.min(w, h) * 0.5);
      c.fillStyle = inkHex;
      c.font = `${glyphSize}px serif`;
      c.textAlign = 'center';
      c.textBaseline = 'middle';
      c.fillText(spec.zoomGlyph, w * 0.5, h * 0.48);

      c.fillStyle = '#8C8477';
      c.font = `${Math.round(Math.min(w, h) * 0.045)}px serif`;
      c.fillText(spec.zoomCaption, w * 0.5, h * 0.84);
    } else {
      const cols = spec.columns;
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

    const sealSize = Math.min(w, h) * 0.095;
    this.drawSealStamp(padX * 1.3, h - padY * 1.3 - sealSize, sealSize, spec.seal.slice(0, 4));
  }

  private drawInkScroll(w: number, h: number, spec: ScrollInscriptionSpec): void {
    const c = this.ctx;
    c.fillStyle = '#D9CEB8';
    c.fillRect(0, 0, w, h);

    const mountX = w * 0.05;
    const mountY = h * 0.08;
    c.fillStyle = '#EFE6D2';
    c.fillRect(mountX, mountY, w - mountX * 2, h - mountY * 2);

    c.strokeStyle = '#C4B699';
    c.lineWidth = Math.max(1.5, w * 0.004);
    c.strokeRect(mountX, mountY, w - mountX * 2, h - mountY * 2);

    const cols = spec.columns;
    const leftSealMargin = w * 0.12;
    const innerW = w - mountX * 3.0 - leftSealMargin;
    const innerH = h - mountY * 2.6;
    const colStep = innerW / cols.length;
    const fontSize = Math.round(Math.min(colStep * 0.56, innerH / 7.2));

    c.strokeStyle = '#DDD1B8';
    c.lineWidth = 1;
    for (let i = 0; i <= cols.length; i++) {
      const gx = w - mountX * 1.6 - colStep * i;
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
      const x = w - mountX * 1.6 - colStep * (colIdx + 0.5);
      const chars = cols[colIdx];
      const rowStep = innerH / chars.length;
      for (let r = 0; r < chars.length; r++) {
        const y = mountY * 1.35 + rowStep * (r + 0.5);
        c.fillText(chars.charAt(r), x, y);
      }
    }

    this.drawSealStamp(w - mountX * 2.6, mountY * 1.35, Math.min(w, h) * 0.085, spec.topSeal.slice(0, 4));
    this.drawSealStamp(mountX * 1.4, h - mountY * 2.6, Math.min(w, h) * 0.095, spec.bottomSeal.slice(0, 4));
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
    const s = Math.max(18, size);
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
      if (text.length > 3) {
        c.fillText(text.charAt(3), x + s * 0.32, y + s * 0.7);
      }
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
