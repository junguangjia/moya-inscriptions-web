import BuildProfile from 'BuildProfile';
import {
  CatalogDetail,
  CatalogFilterOptions,
  CatalogKind,
  CatalogSummaryItem,
  DiscoverInterestOption,
  DiscoverItem,
  QA_SYNTHETIC_ID_PREFIX,
  isQaSyntheticId
} from '@artvenn/core-model';

export type QaScenarioId =
  | 'live_backend'
  | 'visual'
  | 'small_populated'
  | 'empty'
  | 'unavailable'
  | 'unexpected_error'
  | 'calligraphy_ink_empty'
  | 'calligraphy_rubbing_empty';

export interface QaScenarioOption {
  readonly id: QaScenarioId;
  readonly label: string;
  readonly description: string;
}

export const QA_SCENARIO_OPTIONS: ReadonlyArray<QaScenarioOption> = [
  { id: 'live_backend', label: 'Live Development API', description: '连接本地 Development 后端（127.0.0.1:3001）' },
  { id: 'visual', label: 'Visual (Synthetic)', description: '合成碑帖与法书样本（含缺图、多图与完整释文）' },
  { id: 'small_populated', label: 'Small populated', description: '少量合成条目，验证留白与翻页末态' },
  { id: 'empty', label: 'Empty', description: '诚实空态展示' },
  { id: 'unavailable', label: 'Unavailable', description: '网络不可用与手动重试' },
  { id: 'unexpected_error', label: 'Unexpected error', description: '异常响应诚实提示' },
  { id: 'calligraphy_ink_empty', label: 'Calligraphy 墨迹 empty', description: '验证书帖墨迹诚实空态' },
  { id: 'calligraphy_rubbing_empty', label: 'Calligraphy 拓本 empty', description: '验证书帖拓本诚实空态' }
];

/**
 * Constitution §4 & HM15: QA fixtures and UI are strictly locked out of Release
 * builds (`BuildProfile.DEBUG === false`) AND Production environments.
 * Every synthetic record ID carries the `qa-synthetic-` prefix so a real
 * CatalogId can never be mixed with synthetic titles, copy, or media.
 */
export function isQaEnabledForEnvironment(
  environment: string,
  isDebugBuild: boolean = BuildProfile.DEBUG
): boolean {
  return isDebugBuild && environment === 'development';
}

export function getQaScenarioOptions(
  environment: string = 'development',
  isDebugBuild: boolean = BuildProfile.DEBUG
): ReadonlyArray<QaScenarioOption> {
  if (!isQaEnabledForEnvironment(environment, isDebugBuild)) {
    return [];
  }
  return QA_SCENARIO_OPTIONS;
}

const QA_SYNTHETIC_DETAILS: ReadonlyArray<CatalogDetail> = [
  {
    id: `${QA_SYNTHETIC_ID_PREFIX}shimen`,
    kind: 'inscription',
    title: '石门颂（合成样例）',
    aliases: ['故司隶校尉楗为杨君颂'],
    contributors: [
      { name: '王升', role: 'textAuthor', traditionallyAttributed: false }
    ],
    periodLabel: '东汉 · 建和二年（148年）',
    dynasty: '东汉',
    dateText: '148年',
    province: '陕西',
    prefecture: '汉中',
    county: '褒城',
    currentLocation: '汉中市博物馆',
    currentCustodian: '汉中市博物馆',
    scriptStyle: '隶书',
    summary: '东汉摩崖隶书极品，结体舒放奇肆，逆锋起笔与圆转行笔兼具篆籀之意，历来与《郙阁颂》《西狭颂》并称汉三颂。',
    description: undefined,
    transcription: '惟坤灵定位，川泽股躬。泽有所注，川有所通。余谷之川，其泽南隆。八方所达，益域为充。高祖受命，兴于汉中。道由子午，出散入秦。建定帝位，以汉诋焉。后以子午涂路涩难，更随围谷，复通堂光。凡此四道，垓鬲尤艰。至于永平，其有四年，诏书开余，凿通石门。中遭元二，西夷虐残，桥梁断绝，子午复循。上则县峻，屈曲流颠；下则入冥，廎写输渊。平阿凉泥，常荫鲜晏，木石相距，利磨确磐。临危枪砀，履尾心寒，空舆轻骑，遰碍弗前。恶虫弊狩，虵蛭毒蟃，未秋截霜，稼苗夭残。终年不登，匮馁之患。卑者楚恶，尊者弗安，愁苦之难，焉可具言。',
    historicalContext: '褒斜道石门凿通于东汉永平年间，建和二年汉中太守王升刻此摩崖以纪故司隶校尉杨孟文请修石门旧道之功。',
    scholarlyResearch: '清代康有为赞为「神品」，近代碑学尤重其摩崖自然凿刻之趣，与平整碑石异轨。',
    sourceCitations: [
      { label: '汉中石门十三品图录（合成引文）', citation: '仅用于本地开发态 QA 视觉校验，非正式馆藏数据。', url: undefined, appliesTo: ['record', 'transcription'] }
    ],
    representativeMedia: {
      id: 'qa-m-shimen-1',
      src: '',
      alt: '石门颂合成拓片展板',
      width: 1000,
      height: 1220,
      placeholderColor: '#2B2925',
      renditions: [],
      zoom: undefined,
      feed: { fit: 'contain', y: 0.5 },
      live: false
    },
    media: [
      {
        id: 'qa-m-shimen-1',
        src: '',
        alt: '石门颂全纸拓片（合成图 1）',
        width: 1000,
        height: 1220,
        placeholderColor: '#2B2925',
        renditions: [],
        zoom: undefined,
        feed: undefined,
        live: false
      },
      {
        id: 'qa-m-shimen-2',
        src: '',
        alt: '石门颂「命」字局部（合成图 2）',
        width: 1080,
        height: 1080,
        placeholderColor: '#34312C',
        renditions: [],
        zoom: undefined,
        feed: undefined,
        live: false
      }
    ]
  },
  {
    id: `${QA_SYNTHETIC_ID_PREFIX}lanting`,
    kind: 'calligraphy',
    title: '兰亭序·神龙本（合成样例）',
    aliases: ['兰亭集序', '冯承素摹兰亭'],
    contributors: [
      { name: '王羲之', role: 'calligrapher', traditionallyAttributed: true },
      { name: '冯承素', role: 'calligrapher', traditionallyAttributed: true }
    ],
    periodLabel: '东晋 · 永和九年（唐摹）',
    dynasty: '东晋',
    dateText: '353年',
    province: '浙江',
    prefecture: '绍兴',
    county: '会稽',
    currentLocation: '北京',
    currentCustodian: '故宫博物院',
    scriptStyle: '行书',
    summary: '双钩廓填精摹本，笔锋牵丝映带宛然，为历代研习晋人行书之津梁。',
    description: undefined,
    transcription: '永和九年，岁在癸丑，暮春之初，会于会稽山阴之兰亭，修禊事也。群贤毕至，少长咸集。此地有崇山峻岭，茂林修竹；又有清流激湍，映带左右，引以为流觞曲水，列坐其次。虽无丝竹管弦之盛，一觞一咏，亦足以畅叙幽情。是日也，天朗气清，惠风和畅，仰观宇宙之大，俯察品类之盛，所以游目骋怀，足以极视听之娱，信可乐也。',
    historicalContext: '永和九年三月初三，王羲之与谢安、孙绰等四十一人修禊兰亭，赋诗成集，羲之挥毫作序。',
    scholarlyResearch: '神龙本因卷首钤有唐中宗「神龙」半印得名，摹写精妙，最得原作神理。',
    sourceCitations: [
      { label: '历代法书集萃（合成引文）', citation: '开发态合成校验引文。', url: undefined, appliesTo: ['record', 'description', 'transcription'] }
    ],
    representativeMedia: {
      id: 'qa-m-lanting-1',
      src: '',
      alt: '兰亭序合成长卷展板',
      width: 1400,
      height: 920,
      placeholderColor: '#DCD4C3',
      renditions: [],
      zoom: undefined,
      feed: { fit: 'contain', y: 0.5 },
      live: false
    },
    media: [
      {
        id: 'qa-m-lanting-1',
        src: '',
        alt: '兰亭序首段（合成图 1）',
        width: 1400,
        height: 920,
        placeholderColor: '#DCD4C3',
        renditions: [],
        zoom: undefined,
        feed: undefined,
        live: false
      },
      {
        id: 'qa-m-lanting-2',
        src: '',
        alt: '兰亭序中段（合成图 2）',
        width: 1200,
        height: 1100,
        placeholderColor: '#D6CEBC',
        renditions: [],
        zoom: undefined,
        feed: undefined,
        live: false
      },
      {
        id: 'qa-m-lanting-3',
        src: '',
        alt: '兰亭序尾段（合成图 3）',
        width: 1200,
        height: 1200,
        placeholderColor: '#CFC6B2',
        renditions: [],
        zoom: undefined,
        feed: undefined,
        live: false
      }
    ]
  },
  {
    id: `${QA_SYNTHETIC_ID_PREFIX}caocuan`,
    kind: 'inscription',
    title: '曹全碑（合成样例）',
    aliases: ['汉郃阳令曹全碑'],
    contributors: [],
    periodLabel: '东汉 · 中平二年（185年）',
    dynasty: '东汉',
    dateText: '185年',
    province: '陕西',
    prefecture: '渭南',
    county: '合阳',
    currentLocation: '西安碑林博物馆',
    currentCustodian: '西安碑林博物馆',
    scriptStyle: '隶书',
    summary: '汉隶秀美一路代表作，波磔分明，蚕头燕尾婀娜舒展，明万历年间出土，石花稀少。',
    description: undefined,
    transcription: '君讳全，字景完，敦煌效谷人也。其先盖周之胄。武王秉乾之机，翦伐殷商，既定尔勋，福禄攸同。',
    historicalContext: '明万历初年出土于陕西合阳县莘里村，后移藏西安碑林。',
    scholarlyResearch: '字口完好，为初学汉隶最常见范本之一。',
    sourceCitations: [],
    representativeMedia: {
      id: 'qa-m-cao-1',
      src: '',
      alt: '曹全碑合成拓片',
      width: 900,
      height: 1180,
      placeholderColor: '#2E2B26',
      renditions: [],
      zoom: undefined,
      feed: { fit: 'contain', y: 0.5 },
      live: false
    },
    media: [
      {
        id: 'qa-m-cao-1',
        src: '',
        alt: '曹全碑全拓（合成图 1）',
        width: 900,
        height: 1180,
        placeholderColor: '#2E2B26',
        renditions: [],
        zoom: undefined,
        feed: undefined,
        live: false
      }
    ]
  },
  {
    id: `${QA_SYNTHETIC_ID_PREFIX}no-media`,
    kind: 'inscription',
    title: '北魏造像题记（缺图合成样例）',
    aliases: [],
    contributors: [],
    periodLabel: '北魏 · 景明三年',
    dynasty: '北魏',
    dateText: '502年',
    province: '河南',
    prefecture: '洛阳',
    county: undefined,
    currentLocation: '龙门石窟',
    currentCustodian: '龙门石窟研究院',
    scriptStyle: '魏碑',
    summary: '用于验证无图像条目在发现流与作品页中的诚实无图展陈态。',
    description: undefined,
    transcription: '景明三年岁次壬午，弟子敬造石像一区，愿国祚永隆，法界众生咸同斯福。',
    historicalContext: undefined,
    scholarlyResearch: undefined,
    sourceCitations: [],
    representativeMedia: undefined,
    media: []
  }
];

function detailToDiscoverItem(detail: CatalogDetail): DiscoverItem {
  return {
    target: { type: 'catalog', id: detail.id },
    title: detail.title,
    kind: detail.kind,
    periodLabel: detail.periodLabel,
    province: detail.province,
    scriptStyle: detail.scriptStyle,
    excerpt: detail.summary,
    excerptSource: 'summary',
    aliases: detail.aliases,
    contributors: detail.contributors,
    authorId: undefined,
    firstPublishedAt: undefined,
    media: detail.representativeMedia,
    gallery: detail.media,
    mediaCount: detail.media.length,
    live: false
  };
}

function detailToCatalogSummary(detail: CatalogDetail): CatalogSummaryItem {
  return {
    id: detail.id,
    kind: detail.kind,
    title: detail.title,
    aliases: detail.aliases,
    contributors: detail.contributors,
    periodLabel: detail.periodLabel,
    province: detail.province,
    scriptStyle: detail.scriptStyle,
    summary: detail.summary,
    excerpt: detail.summary,
    excerptSource: 'summary',
    representativeMedia: detail.representativeMedia
  };
}

export function buildQaDiscoverItems(
  scenario: QaScenarioId,
  isDebugBuild: boolean = BuildProfile.DEBUG
): DiscoverItem[] {
  if (!isDebugBuild || scenario === 'empty' || scenario === 'unavailable' || scenario === 'unexpected_error') {
    return [];
  }
  const source = scenario === 'small_populated'
    ? QA_SYNTHETIC_DETAILS.slice(0, 2)
    : QA_SYNTHETIC_DETAILS;
  const out: DiscoverItem[] = [];
  for (let i = 0; i < source.length; i++) {
    out.push(detailToDiscoverItem(source[i]));
  }
  return out;
}

export function buildQaCatalogItems(
  scenario: QaScenarioId,
  kind?: CatalogKind,
  isDebugBuild: boolean = BuildProfile.DEBUG
): CatalogSummaryItem[] {
  if (!isDebugBuild || scenario === 'empty' || scenario === 'unavailable' || scenario === 'unexpected_error') {
    return [];
  }
  const source = scenario === 'small_populated'
    ? QA_SYNTHETIC_DETAILS.slice(0, 2)
    : QA_SYNTHETIC_DETAILS;
  const out: CatalogSummaryItem[] = [];
  for (let i = 0; i < source.length; i++) {
    const item = source[i];
    if (kind === undefined || kind === 'unknown' || item.kind === kind) {
      out.push(detailToCatalogSummary(item));
    }
  }
  return out;
}

export function buildQaCatalogDetail(
  catalogId: string,
  isDebugBuild: boolean = BuildProfile.DEBUG
): CatalogDetail | undefined {
  if (!isDebugBuild || !isQaSyntheticId(catalogId)) {
    return undefined;
  }
  for (let i = 0; i < QA_SYNTHETIC_DETAILS.length; i++) {
    if (QA_SYNTHETIC_DETAILS[i].id === catalogId) {
      return QA_SYNTHETIC_DETAILS[i];
    }
  }
  return undefined;
}

export function buildQaFilterOptions(isDebugBuild: boolean = BuildProfile.DEBUG): CatalogFilterOptions {
  if (!isDebugBuild) {
    return {
      dynasty: { values: [], unknownCount: 0, unsuppliedCount: 0 },
      script: { values: [], unknownCount: 0, unsuppliedCount: 0 },
      originalRegion: { values: [], unknownCount: 0, unsuppliedCount: 0 },
      calligrapher: { values: [], unknownCount: 0, unsuppliedCount: 0 },
      textAuthor: { values: [], unknownCount: 0, unsuppliedCount: 0 }
    };
  }
  return {
    dynasty: { values: ['东汉', '东晋', '北魏', '唐', '北宋'], unknownCount: 1, unsuppliedCount: 0 },
    script: { values: ['隶书', '行书', '楷书', '魏碑', '草书'], unknownCount: 0, unsuppliedCount: 1 },
    originalRegion: { values: ['陕西', '浙江', '河南', '山东'], unknownCount: 0, unsuppliedCount: 0 },
    calligrapher: { values: ['王羲之', '颜真卿', '苏轼'], unknownCount: 2, unsuppliedCount: 1 },
    textAuthor: { values: ['王升'], unknownCount: 1, unsuppliedCount: 2 }
  };
}

export function buildQaInterestOptions(isDebugBuild: boolean = BuildProfile.DEBUG): DiscoverInterestOption[] {
  if (!isDebugBuild) {
    return [];
  }
  return [
    { dimension: 'script', value: '隶书', label: '隶书', count: 18 },
    { dimension: 'script', value: '行书', label: '行书', count: 26 },
    { dimension: 'script', value: '楷书', label: '楷书', count: 31 },
    { dimension: 'script', value: '魏碑', label: '魏碑', count: 14 },
    { dimension: 'era', value: '东汉', label: '东汉', count: 19 },
    { dimension: 'era', value: '东晋', label: '东晋', count: 9 },
    { dimension: 'era', value: '唐', label: '唐', count: 34 },
    { dimension: 'category', value: 'inscription', label: '摩崖碑刻', count: 42 },
    { dimension: 'category', value: 'calligraphy', label: '法书墨迹', count: 29 }
  ];
}
