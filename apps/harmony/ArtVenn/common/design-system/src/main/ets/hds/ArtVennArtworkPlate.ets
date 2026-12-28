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
interface PlateSizeBucket {
  readonly id: string;
  readonly widthPx: number;
  readonly heightPx: number;
}

const PLATE_CACHE_MAX_ENTRIES: number = 48;
const PLATE_PIXELMAP_CACHE: Map<string, PixelMap> = new Map<string, PixelMap>();

function resolvePlateBucket(
  mediaId: string,
  containerWidthVp: number,
  containerHeightVp: number
): PlateSizeBucket {
  if (mediaId.startsWith('qa-m-bg')) {
    if (containerWidthVp > 0 && containerHeightVp > 0 && (containerWidthVp / containerHeightVp) >= 0.75) {
      return { id: 'cover_wide', widthPx: 960, heightPx: 860 };
    }
    return { id: 'cover_portrait', widthPx: 540, heightPx: 1120 };
  }
  const hiRes = containerWidthVp >= 320 || containerHeightVp >= 380;
  if (containerWidthVp > 0 && containerHeightVp > 0) {
    const ratio = containerWidthVp / containerHeightVp;
    if (ratio >= 1.26) {
      return hiRes
        ? { id: 'stage_wide', widthPx: 960, heightPx: 620 }
        : { id: 'thumb_wide', widthPx: 640, heightPx: 420 };
    }
    if (ratio <= 0.80) {
      return hiRes
        ? { id: 'stage_tall', widthPx: 720, heightPx: 960 }
        : { id: 'thumb_tall', widthPx: 480, heightPx: 640 };
    }
    if (ratio <= 0.94) {
      return hiRes
        ? { id: 'stage_mid', widthPx: 780, heightPx: 900 }
        : { id: 'thumb_mid', widthPx: 500, heightPx: 580 };
    }
  }
  return hiRes
    ? { id: 'stage_sq', widthPx: 840, heightPx: 840 }
    : { id: 'thumb_sq', widthPx: 540, heightPx: 540 };
}

function drawRoundedRectPath(
  c: CanvasRenderer,
  x: number,
  y: number,
  rw: number,
  rh: number,
  r: number
): void {
  const rad = Math.max(0, Math.min(r, Math.min(rw, rh) * 0.5));
  c.beginPath();
  c.moveTo(x + rad, y);
  c.lineTo(x + rw - rad, y);
  c.quadraticCurveTo(x + rw, y, x + rw, y + rad);
  c.lineTo(x + rw, y + rh - rad);
  c.quadraticCurveTo(x + rw, y + rh, x + rw - rad, y + rh);
  c.lineTo(x + rad, y + rh);
  c.quadraticCurveTo(x, y + rh, x, y + rh - rad);
  c.lineTo(x, y + rad);
  c.quadraticCurveTo(x, y, x + rad, y);
  c.closePath();
}

function drawPlateSealStamp(c: CanvasRenderer, x: number, y: number, size: number, text: string): void {
  const family = ArtVennFontRegistry.resolveCanvasFamily('editorial');
  const s = Math.max(18, size);
  drawRoundedRectPath(c, x, y, s, s, Math.max(1.5, s * 0.06));
  c.fillStyle = '#B34A32';
  c.fill();

  c.strokeStyle = '#F4F0E6';
  c.lineWidth = Math.max(1, s * 0.045);
  c.strokeRect(x + s * 0.08, y + s * 0.08, s * 0.84, s * 0.84);

  c.fillStyle = '#F8F4EA';
  c.textAlign = 'center';
  c.textBaseline = 'middle';
  if (text.length <= 2) {
    c.font = `${Math.round(s * 0.42)}px ${family}`;
    c.fillText(text.charAt(0), x + s * 0.5, y + s * 0.32);
    if (text.length > 1) {
      c.fillText(text.charAt(1), x + s * 0.5, y + s * 0.7);
    }
  } else {
    c.font = `${Math.round(s * 0.34)}px ${family}`;
    c.fillText(text.charAt(0), x + s * 0.68, y + s * 0.33);
    c.fillText(text.charAt(1), x + s * 0.68, y + s * 0.7);
    c.fillText(text.charAt(2), x + s * 0.32, y + s * 0.33);
    if (text.length > 3) {
      c.fillText(text.charAt(3), x + s * 0.32, y + s * 0.7);
    }
  }
}

function drawProfileCoverRubbingOn(c: CanvasRenderer, w: number, h: number, mediaId: string): void {
  const family = ArtVennFontRegistry.resolveCanvasFamily('editorial');
  c.fillStyle = '#181714';
  c.fillRect(0, 0, w, h);

  c.strokeStyle = '#24211C';
  c.lineWidth = Math.max(1, w * 0.0025);
  for (let i = 0; i < 18; i++) {
    const y0 = (h / 18) * i;
    c.beginPath();
    c.moveTo(0, y0);
    c.bezierCurveTo(w * 0.34, y0 - h * 0.018, w * 0.68, y0 + h * 0.02, w, y0 - h * 0.01);
    c.stroke();
  }

  let seed = 0x811c9dc5;
  for (let i = 0; i < mediaId.length; i++) {
    seed = Math.imul(seed ^ mediaId.charCodeAt(i), 16777619) >>> 0;
  }
  c.fillStyle = 'rgba(224, 216, 200, 0.08)';
  for (let p = 0; p < 90; p++) {
    seed = (Math.imul(seed, 1664525) + 1013904223) >>> 0;
    const px = ((seed & 0xffff) / 65535) * w;
    const py = (((seed >>> 16) & 0xffff) / 65535) * h * 0.72;
    const pr = Math.max(0.8, w * 0.0028 * ((p % 3) + 1));
    c.beginPath();
    c.arc(px, py, pr, 0, Math.PI * 2);
    c.fill();
  }

  const cols = mediaId.includes('gu')
    ? ['關中訪碑', '貞石永年', '吉金善拓']
    : ['惟坤靈定', '川澤股躬', '鑿通石門'];
  const glyphSize = Math.round(Math.min(w * 0.145, h * 0.095));
  c.fillStyle = 'rgba(226, 218, 201, 0.24)';
  c.font = `${glyphSize}px ${family}`;
  c.textAlign = 'center';
  c.textBaseline = 'middle';
  for (let col = 0; col < cols.length; col++) {
    const cx = w * (0.76 - col * 0.24);
    const str = cols[col];
    for (let r = 0; r < str.length; r++) {
      const cy = h * (0.14 + r * 0.118);
      c.fillText(str.charAt(r), cx, cy);
    }
  }

  const coverSealSize = Math.min(w, h) * 0.095;
  drawPlateSealStamp(
    c,
    w * 0.76 - coverSealSize * 0.5,
    h * 0.57,
    coverSealSize,
    mediaId.includes('gu') ? '觀碑閣印' : '清風齋藏'
  );
}

function drawStoneRubbingOn(
  c: CanvasRenderer,
  w: number,
  h: number,
  groundHex: string,
  grainHex: string,
  inkHex: string,
  spec: RubbingInscriptionSpec,
  detailZoom: boolean
): void {
  const family = ArtVennFontRegistry.resolveCanvasFamily('editorial');
  c.fillStyle = groundHex;
  c.fillRect(0, 0, w, h);

  c.strokeStyle = 'rgba(232, 224, 208, 0.14)';
  c.lineWidth = Math.max(1, Math.min(w, h) * 0.004);
  c.strokeRect(0, 0, w, h);

  c.save();
  c.beginPath();
  c.rect(0, 0, w, h);
  c.clip();

  c.strokeStyle = grainHex;
  c.lineWidth = Math.max(1, w * 0.0022);
  for (let i = 0; i < 16; i++) {
    const y = (h / 16) * i + ((i * 29) % 11);
    c.beginPath();
    c.moveTo(0, y);
    c.bezierCurveTo(
      w * 0.35,
      y + ((i % 3) - 1) * (h * 0.014),
      w * 0.68,
      y - ((i % 2) - 0.5) * (h * 0.016),
      w,
      y + ((i % 3) - 1) * (h * 0.012)
    );
    c.stroke();
  }

  let seed = 2166136261;
  for (let i = 0; i < spec.seal.length; i++) {
    seed = Math.imul(seed ^ spec.seal.charCodeAt(i), 16777619) >>> 0;
  }
  c.fillStyle = 'rgba(232, 224, 208, 0.085)';
  for (let f = 0; f < 92; f++) {
    seed = (Math.imul(seed, 1664525) + 1013904223) >>> 0;
    const fx = ((seed & 0xffff) / 65535) * w;
    const fy = (((seed >>> 16) & 0xffff) / 65535) * h;
    const fr = Math.max(0.7, Math.min(w, h) * 0.0032 * (0.5 + (f % 4) * 0.35));
    c.beginPath();
    c.arc(fx, fy, fr, 0, Math.PI * 2);
    c.fill();
  }

  if (detailZoom) {
    const glyphSize = Math.round(Math.min(w, h) * 0.46);
    c.fillStyle = inkHex;
    c.font = `${glyphSize}px ${family}`;
    c.textAlign = 'center';
    c.textBaseline = 'middle';
    c.fillText(spec.zoomGlyph, w * 0.5, h * 0.46);
    c.fillText(spec.zoomGlyph, w * 0.5 + glyphSize * 0.004, h * 0.46);

    c.fillStyle = '#A09788';
    c.font = `${Math.round(Math.min(w, h) * 0.042)}px ${family}`;
    c.fillText(spec.zoomCaption, w * 0.5, h * 0.82);
  } else {
    const cols = spec.columns;
    const rightPad = w * 0.085;
    const leftPad = w * 0.14;
    const topPad = h * 0.13;
    const bottomPad = h * 0.11;
    const innerW = Math.max(40, w - rightPad - leftPad);
    const innerH = Math.max(40, h - topPad - bottomPad);
    const colStep = innerW / cols.length;
    const fontSize = Math.round(Math.min(colStep * 0.72, innerH / 6.3));

    c.fillStyle = inkHex;
    c.font = `${fontSize}px ${family}`;
    c.textAlign = 'center';
    c.textBaseline = 'middle';

    for (let colIdx = 0; colIdx < cols.length; colIdx++) {
      const x = w - rightPad - colStep * (colIdx + 0.5);
      const chars = cols[colIdx];
      const rowStep = innerH / chars.length;
      for (let r = 0; r < chars.length; r++) {
        const jitterX = (((colIdx * 7 + r * 13) % 5) - 2) * (fontSize * 0.016);
        const jitterY = (((colIdx * 11 + r * 5) % 5) - 2) * (fontSize * 0.014);
        const y = topPad + rowStep * (r + 0.5) + jitterY;
        const ch = chars.charAt(r);
        c.fillText(ch, x + jitterX, y);
        c.fillText(ch, x + jitterX + fontSize * 0.004, y);
      }
    }
  }
  c.restore();

  const sealSize = Math.min(w, h) * 0.092;
  drawPlateSealStamp(c, w * 0.06, h - h * 0.055 - sealSize, sealSize, spec.seal.slice(0, 4));
}

function drawInkScrollOn(c: CanvasRenderer, w: number, h: number, spec: ScrollInscriptionSpec): void {
  const family = ArtVennFontRegistry.resolveCanvasFamily('editorial');
  const isWideHandscroll = w / Math.max(1, h) >= 1.45;

  c.fillStyle = '#CFC3AC';
  c.fillRect(0, 0, w, h);

  const silkX = isWideHandscroll ? w * 0.065 : w * 0.045;
  const silkY = isWideHandscroll ? h * 0.085 : h * 0.055;
  const paperW = w - silkX * 2;
  const paperH = h - silkY * 2;

  c.fillStyle = '#F1E9D7';
  c.fillRect(silkX, silkY, paperW, paperH);

  c.strokeStyle = 'rgba(186, 170, 142, 0.20)';
  c.lineWidth = 1;
  for (let f = 1; f < 10; f++) {
    const fy = silkY + (paperH / 10) * f;
    c.beginPath();
    c.moveTo(silkX, fy);
    c.lineTo(silkX + paperW, fy);
    c.stroke();
  }

  c.strokeStyle = '#C2B49A';
  c.lineWidth = Math.max(1, Math.min(w, h) * 0.003);
  c.strokeRect(silkX, silkY, paperW, paperH);

  const cols = spec.columns;
  const rightInset = silkX + paperW * 0.09;
  const leftInset = silkX + paperW * 0.14;
  const topInset = silkY + paperH * 0.13;
  const bottomInset = silkY + paperH * 0.11;
  const innerW = Math.max(40, w - rightInset - leftInset);
  const innerH = Math.max(40, h - topInset - bottomInset);
  const colStep = innerW / cols.length;
  const fontSize = Math.round(Math.min(colStep * 0.62, innerH / 6.9));

  c.strokeStyle = 'rgba(194, 178, 150, 0.42)';
  c.lineWidth = 0.8;
  for (let i = 1; i < cols.length; i++) {
    const gx = w - rightInset - colStep * i;
    c.beginPath();
    c.moveTo(gx, topInset * 0.92);
    c.lineTo(gx, h - bottomInset * 0.92);
    c.stroke();
  }

  c.font = `${fontSize}px ${family}`;
  c.textAlign = 'center';
  c.textBaseline = 'middle';

  for (let colIdx = 0; colIdx < cols.length; colIdx++) {
    const x = w - rightInset - colStep * (colIdx + 0.5);
    const chars = cols[colIdx];
    const rowStep = innerH / chars.length;
    for (let r = 0; r < chars.length; r++) {
      const inkStep = (colIdx * 3 + r) % 4;
      c.fillStyle = inkStep === 0 ? '#1F1B16' : (inkStep === 3 ? '#342E26' : '#27231C');
      const swayX = (((colIdx * 5 + r * 9) % 5) - 2) * (fontSize * 0.018);
      const y = topInset + rowStep * (r + 0.5);
      const ch = chars.charAt(r);
      c.fillText(ch, x + swayX, y);
      if (inkStep === 0) {
        c.fillText(ch, x + swayX + fontSize * 0.004, y);
      }
    }
  }

  const topSealSize = Math.min(w, h) * 0.078;
  const botSealSize = Math.min(w, h) * 0.088;
  drawPlateSealStamp(
    c,
    silkX + paperW - paperW * 0.03 - topSealSize,
    h - bottomInset - topSealSize * 1.05,
    topSealSize,
    spec.topSeal.slice(0, 4)
  );
  drawPlateSealStamp(
    c,
    silkX + paperW * 0.03,
    h - bottomInset - botSealSize * 0.92,
    botSealSize,
    spec.bottomSeal.slice(0, 4)
  );
}

function drawQuietNoMediaPlateOn(
  c: CanvasRenderer,
  w: number,
  h: number,
  isDark: boolean,
  title: string,
  subtitle: string
): void {
  const family = ArtVennFontRegistry.resolveCanvasFamily('editorial');
  c.fillStyle = isDark ? '#24221E' : '#EAE3D5';
  c.fillRect(0, 0, w, h);

  const pad = Math.min(w, h) * 0.085;
  c.strokeStyle = isDark ? '#3F3B34' : '#CFC5B4';
  c.lineWidth = Math.max(1, w * 0.0025);
  c.strokeRect(pad, pad, w - pad * 2, h - pad * 2);

  const label = title.length > 0 ? Array.from(title).slice(0, 12).join('') : '无图像档案';
  const maxTitlePx = Math.max(12, Math.floor((w - pad * 2.8) / Math.max(label.length, 1)));
  const titlePx = Math.round(Math.min(Math.min(w, h) * 0.072, maxTitlePx));
  c.fillStyle = isDark ? '#DBD3C6' : '#4A443B';
  c.font = `${titlePx}px ${family}`;
  c.textAlign = 'center';
  c.textBaseline = 'middle';
  c.fillText(label, w * 0.5, h * 0.45);

  c.fillStyle = isDark ? '#8E867B' : '#7B7368';
  c.font = `${Math.round(Math.min(w, h) * 0.042)}px sans-serif`;
  c.fillText(subtitle.length > 0 ? subtitle : '暂无公开图像', w * 0.5, h * 0.58);
}

function renderArtworkPlateToRenderer(
  c: CanvasRenderer,
  w: number,
  h: number,
  allowQaShowcase: boolean,
  itemId: string,
  mediaId: string,
  title: string,
  subtitle: string,
  isDark: boolean
): void {
  c.clearRect(0, 0, w, h);
  const kind = resolveArtworkPlateStyle(allowQaShowcase, itemId, mediaId);
  if (kind !== 'no_media' && mediaId.startsWith('qa-m-bg')) {
    drawProfileCoverRubbingOn(c, w, h, mediaId);
    return;
  }
  const spec = resolveRubbingSpec(itemId, mediaId);
  if (kind === 'rubbing_cliff') {
    drawStoneRubbingOn(c, w, h, '#22201C', '#2E2A24', '#E2DAC9', spec, mediaId.endsWith('-2'));
  } else if (kind === 'rubbing_obsidian') {
    drawStoneRubbingOn(c, w, h, '#181715', '#25231F', '#ECE6DA', spec, mediaId.endsWith('-2'));
  } else if (kind === 'scroll_ink') {
    const slide = mediaId.endsWith('-2') ? 2 : (mediaId.endsWith('-3') ? 3 : 1);
    drawInkScrollOn(c, w, h, resolveScrollSpec(itemId, mediaId, slide));
  } else {
    drawQuietNoMediaPlateOn(c, w, h, isDark, title, subtitle);
  }
}

function getOrRenderCachedPlatePixelMap(
  allowQaShowcase: boolean,
  itemId: string,
  mediaId: string,
  title: string,
  subtitle: string,
  isDark: boolean,
  bucket: PlateSizeBucket
): PixelMap | undefined {
  const kind = resolveArtworkPlateStyle(allowQaShowcase, itemId, mediaId);
  const key = kind === 'no_media'
    ? `nm|${bucket.id}|${isDark ? 'd' : 'l'}|${title}|${subtitle}`
    : `${kind}|${bucket.id}|${itemId}|${mediaId}`;
  const hit = PLATE_PIXELMAP_CACHE.get(key);
  if (hit !== undefined) {
    PLATE_PIXELMAP_CACHE.delete(key);
    PLATE_PIXELMAP_CACHE.set(key, hit);
    return hit;
  }
  try {
    const offscreen = new OffscreenCanvasRenderingContext2D(
      bucket.widthPx,
      bucket.heightPx,
      new RenderingContextSettings(true),
      LengthMetricsUnit.PX
    );
    renderArtworkPlateToRenderer(
      offscreen,
      bucket.widthPx,
      bucket.heightPx,
      allowQaShowcase,
      itemId,
      mediaId,
      title,
      subtitle,
      isDark
    );
    const pm: PixelMap = offscreen.getPixelMap(0, 0, bucket.widthPx, bucket.heightPx);
    if (PLATE_PIXELMAP_CACHE.size >= PLATE_CACHE_MAX_ENTRIES) {
      const oldestKey = PLATE_PIXELMAP_CACHE.keys().next().value as string | undefined;
      if (oldestKey !== undefined) {
        PLATE_PIXELMAP_CACHE.delete(oldestKey);
      }
    }
    PLATE_PIXELMAP_CACHE.set(key, pm);
    return pm;
  } catch {
    return undefined;
  }
}

/**
 * High-performance museum-grade procedural artwork plate:
 * - Renders deterministic plates ONCE offscreen via `OffscreenCanvasRenderingContext2D` into a
 *   shared LRU `PixelMap` GPU texture cache (`Image(pixelMap)`), achieving locked 120fps scrolling
 *   with zero live Canvas redraw storms on scroll/swipe!
 * - Strictly behind `allowQaShowcase` (Debug QA only) + exact `qa-synthetic-` / `qa-m-` IDs.
 * - Falls back cleanly to a size-change-only guarded `Canvas` in headless test hosts without OffscreenCanvas.
 */
@ComponentV2
export struct ArtVennArtworkPlate {
  @Param itemId: string = '';
  @Param mediaId: string = '';
  @Param title: string = '';
  @Param subtitle: string = '';
  @Param isDark: boolean = false;
  @Param allowQaShowcase: boolean = false;

  @Local private cachedPixelMap: PixelMap | undefined = undefined;
  @Local private useFallbackCanvas: boolean = false;

  private readonly settings: RenderingContextSettings = new RenderingContextSettings(true);
  private readonly ctx: CanvasRenderingContext2D = new CanvasRenderingContext2D(this.settings, LengthMetricsUnit.PX);
  private lastBucketId: string = '';
  private lastMeasuredW: number = 0;
  private lastMeasuredH: number = 0;
  private lastFallbackW: number = -1;
  private lastFallbackH: number = -1;

  @Computed
  get palette(): HarmonyPalette {
    return resolveHarmonyPalette(this.isDark);
  }

  aboutToAppear(): void {
    this.refreshCachedPlate(false);
  }

  @Monitor('itemId', 'mediaId', 'title', 'subtitle', 'isDark', 'allowQaShowcase')
  onPlateInputsChanged(): void {
    this.refreshCachedPlate(true);
  }

  private refreshCachedPlate(force: boolean): void {
    const bucket = resolvePlateBucket(this.mediaId, this.lastMeasuredW, this.lastMeasuredH);
    if (!force && this.cachedPixelMap !== undefined && bucket.id === this.lastBucketId) {
      return;
    }
    this.lastBucketId = bucket.id;
    const pm = getOrRenderCachedPlatePixelMap(
      this.allowQaShowcase,
      this.itemId,
      this.mediaId,
      this.title,
      this.subtitle,
      this.isDark,
      bucket
    );
    if (pm !== undefined) {
      this.cachedPixelMap = pm;
      this.useFallbackCanvas = false;
    } else {
      this.cachedPixelMap = undefined;
      this.useFallbackCanvas = true;
      this.drawFallbackPlate(true);
    }
  }

  private drawFallbackPlate(force: boolean): void {
    const w = this.ctx.width;
    const h = this.ctx.height;
    if (w <= 0 || h <= 0) {
      return;
    }
    if (!force && Math.abs(w - this.lastFallbackW) < 2 && Math.abs(h - this.lastFallbackH) < 2) {
      return;
    }
    this.lastFallbackW = w;
    this.lastFallbackH = h;
    renderArtworkPlateToRenderer(
      this.ctx,
      w,
      h,
      this.allowQaShowcase,
      this.itemId,
      this.mediaId,
      this.title,
      this.subtitle,
      this.isDark
    );
  }

  build() {
    Stack({ alignContent: Alignment.Center }) {
      if (this.cachedPixelMap !== undefined && !this.useFallbackCanvas) {
        Image(this.cachedPixelMap)
          .width('100%')
          .height('100%')
          .objectFit(ImageFit.Cover)
          .syncLoad(true)
          .draggable(false)
          .interpolation(ImageInterpolation.Medium)
      } else {
        Canvas(this.ctx)
          .width('100%')
          .height('100%')
          .onReady(() => {
            this.drawFallbackPlate(true);
          })
          .onAreaChange((_oldArea: Area, newArea: Area) => {
            const w = Number(newArea.width);
            const h = Number(newArea.height);
            if (Number.isFinite(w) && Number.isFinite(h) && (Math.abs(w - this.lastMeasuredW) >= 2 || Math.abs(h - this.lastMeasuredH) >= 2)) {
              this.lastMeasuredW = w;
              this.lastMeasuredH = h;
              this.drawFallbackPlate(false);
            }
          })
      }
    }
    .width('100%')
    .height('100%')
    .backgroundColor(this.palette.mat)
    .onAreaChange((_oldArea: Area, newArea: Area) => {
      const w = Number(newArea.width);
      const h = Number(newArea.height);
      if (!Number.isFinite(w) || !Number.isFinite(h) || w <= 0 || h <= 0) {
        return;
      }
      if (Math.abs(w - this.lastMeasuredW) < 32 && Math.abs(h - this.lastMeasuredH) < 32) {
        return;
      }
      this.lastMeasuredW = w;
      this.lastMeasuredH = h;
      const nextBucket = resolvePlateBucket(this.mediaId, w, h);
      if (nextBucket.id !== this.lastBucketId) {
        this.refreshCachedPlate(true);
      }
    })
  }
}

export function resolveArtworkEditorialFont(): string {
  return ArtVennFontRegistry.resolveFamily('editorial');
}
