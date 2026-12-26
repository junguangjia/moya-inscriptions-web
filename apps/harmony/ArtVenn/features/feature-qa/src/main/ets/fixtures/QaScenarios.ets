import BuildProfile from 'BuildProfile';
import {
  CatalogActiveFilters,
  CatalogDetail,
  CatalogFilterOptions,
  CatalogKind,
  CatalogMediaItem,
  CatalogSummaryItem,
  DiscoverInterestOption,
  DiscoverItem,
  PublishedWorkItem,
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

export const QA_SYNTHETIC_ACCOUNT_PREFIX: string = 'qa-synthetic-user-';

export function isQaSyntheticAccountId(accountId: string): boolean {
  return accountId.startsWith(QA_SYNTHETIC_ACCOUNT_PREFIX);
}

export const QA_SCENARIO_OPTIONS: ReadonlyArray<QaScenarioOption> = [
  { id: 'live_backend', label: 'Live Development API', description: '连接本地 Development 后端（127.0.0.1:3001）' },
  { id: 'visual', label: 'Visual (全量模拟)', description: '全功能合成碑帖、社区作品、时间轴、近闻、话题、题跋、双账号与创作草稿' },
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
    description: '通高二百六十一厘米，宽二百零五厘米，凡二十二行，行三十、三十一字不等，摩崖凿刻于褒斜栈道石门内壁。',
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
      { name: '王羲之', role: 'calligrapher', traditionallyAttributed: true, attribution: 'traditional' },
      { name: '冯承素', role: 'calligrapher', traditionallyAttributed: true, attribution: 'traditional' }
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
    description: '白麻纸本墨迹卷，纵二十四点五厘米，横六十九点九厘米，凡二十八行，三百二十四字。',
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
    description: '碑阳二十行，行四十五字；碑阴五列，记门生故吏捐资题名。',
    transcription: '君讳全，字景完，敦煌效谷人也。其先盖周之胄。武王秉乾之机，翦伐殷商，既定尔勋，福禄攸同。封弟叔振铎于曹国，因氏焉。秦汉之际，曹参夹辅王室，世履忠孝。',
    historicalContext: '明万历初年出土于陕西合阳县莘里村，后移藏西安碑林。',
    scholarlyResearch: '字口完好，为研习汉隶阴柔俊逸一路之首选范本。',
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
    id: `${QA_SYNTHETIC_ID_PREFIX}liqi`,
    kind: 'inscription',
    title: '礼器碑（合成样例）',
    aliases: ['汉鲁相韩敕造孔庙礼器碑'],
    contributors: [
      { name: '韩敕', role: 'textAuthor', traditionallyAttributed: false }
    ],
    periodLabel: '东汉 · 永寿二年（156年）',
    dynasty: '东汉',
    dateText: '156年',
    province: '山东',
    prefecture: '济宁',
    county: '曲阜',
    currentLocation: '曲阜汉魏碑刻陈列馆',
    currentCustodian: '曲阜孔庙',
    scriptStyle: '隶书',
    summary: '瘦劲如铁，寓奇险于平正，清人翁方纲推为汉隶第一，细线如钢丝而气格清超。',
    description: '碑阳十六行，满行三十六字，四侧皆有题名刻字。',
    transcription: '惟永寿二年，青龙在涒滩，霜月之灵，皇极之日。鲁相河南京韩君，追惟太古，华胥生皇雄，颜育空桑，伊尹佐殷，兹圣人之宿烈也。',
    historicalContext: '鲁相韩敕主持修造孔庙礼器车舆，立碑纪事并录资助者姓名。',
    scholarlyResearch: '用笔方圆兼备，主笔挺拔劲峭，与《曹全碑》之腴润秀美恰成对照。',
    sourceCitations: [],
    representativeMedia: {
      id: 'qa-m-liqi-1',
      src: '',
      alt: '礼器碑合成拓片',
      width: 940,
      height: 1240,
      placeholderColor: '#252320',
      renditions: [],
      zoom: undefined,
      feed: { fit: 'contain', y: 0.5 },
      live: false
    },
    media: [
      {
        id: 'qa-m-liqi-1',
        src: '',
        alt: '礼器碑碑阳整拓（合成图 1）',
        width: 940,
        height: 1240,
        placeholderColor: '#252320',
        renditions: [],
        zoom: undefined,
        feed: undefined,
        live: false
      },
      {
        id: 'qa-m-liqi-2',
        src: '',
        alt: '礼器碑「礼」字放大拓影（合成图 2）',
        width: 1080,
        height: 1080,
        placeholderColor: '#2C2925',
        renditions: [],
        zoom: undefined,
        feed: undefined,
        live: false
      }
    ]
  },
  {
    id: `${QA_SYNTHETIC_ID_PREFIX}zhangmenglong`,
    kind: 'inscription',
    title: '张猛龙碑（合成样例）',
    aliases: ['魏鲁郡太守张府君清颂之碑'],
    contributors: [],
    periodLabel: '北魏 · 正光三年（522年）',
    dynasty: '北魏',
    dateText: '522年',
    province: '山东',
    prefecture: '济宁',
    county: '曲阜',
    currentLocation: '曲阜汉魏碑刻陈列馆',
    currentCustodian: '曲阜孔庙',
    scriptStyle: '魏碑',
    summary: '北魏方笔碑楷典范，刀锋峻利而结字内擫奇正相生，康有为列为「精品上」。',
    description: '碑额正书十二字，碑阳二十六行，行四十六字。',
    transcription: '君讳猛龙，字神囧，南阳白水人也。其氏族分兴，源流所出，故已备详世录，不复具载。君体履仁方，少怀雅操。',
    historicalContext: '北魏正光三年立于鲁郡学堂，颂鲁郡太守张猛龙兴学尊儒之政绩。',
    scholarlyResearch: '兼有斩钉截铁之方折与中宫紧收、四面开张之险绝章法。',
    sourceCitations: [],
    representativeMedia: {
      id: 'qa-m-zml-1',
      src: '',
      alt: '张猛龙碑合成拓片',
      width: 920,
      height: 1200,
      placeholderColor: '#1E1D1B',
      renditions: [],
      zoom: undefined,
      feed: { fit: 'contain', y: 0.5 },
      live: false
    },
    media: [
      {
        id: 'qa-m-zml-1',
        src: '',
        alt: '张猛龙碑整纸乌金拓（合成图 1）',
        width: 920,
        height: 1200,
        placeholderColor: '#1E1D1B',
        renditions: [],
        zoom: undefined,
        feed: undefined,
        live: false
      }
    ]
  },
  {
    id: `${QA_SYNTHETIC_ID_PREFIX}jiuchenggong`,
    kind: 'inscription',
    title: '九成宫醴泉铭（合成样例）',
    aliases: ['九成宫碑'],
    contributors: [
      { name: '欧阳询', role: 'calligrapher', traditionallyAttributed: false },
      { name: '魏徵', role: 'textAuthor', traditionallyAttributed: false }
    ],
    periodLabel: '唐 · 贞观六年（632年）',
    dynasty: '唐',
    dateText: '632年',
    province: '陕西',
    prefecture: '宝鸡',
    county: '麟游',
    currentLocation: '麟游县博物馆',
    currentCustodian: '九成宫遗址保护所',
    scriptStyle: '楷书',
    summary: '欧阳询晚年楷书法度极则，森严险劲，平正中见峭拔，为唐楷第一典范。',
    description: '二十四行，行四十九字，碑首螭首圭额篆书阳文。',
    transcription: '九成宫醴泉铭。秘书监检校侍中钜鹿郡公臣魏徵奉敕撰，欧阳询奉敕书。维贞观六年孟夏之月，皇帝避暑乎九成之宫，此则隋之仁寿宫也。',
    historicalContext: '唐太宗避暑九成宫偶得甘泉，诏魏徵撰铭、欧阳询书丹勒石。',
    scholarlyResearch: '宋拓李琪本等善拓犹存欧书戈戟森然、温润内敛之真貌。',
    sourceCitations: [],
    representativeMedia: {
      id: 'qa-m-jcg-1',
      src: '',
      alt: '九成宫醴泉铭合成拓片',
      width: 900,
      height: 1220,
      placeholderColor: '#201E1B',
      renditions: [],
      zoom: undefined,
      feed: { fit: 'contain', y: 0.5 },
      live: false
    },
    media: [
      {
        id: 'qa-m-jcg-1',
        src: '',
        alt: '九成宫醴泉铭善拓（合成图 1）',
        width: 900,
        height: 1220,
        placeholderColor: '#201E1B',
        renditions: [],
        zoom: undefined,
        feed: undefined,
        live: false
      }
    ]
  },
  {
    id: `${QA_SYNTHETIC_ID_PREFIX}yanqinli`,
    kind: 'inscription',
    title: '颜勤礼碑（合成样例）',
    aliases: ['唐故秘书省著作郎夔州都督府长史颜君神道碑'],
    contributors: [
      { name: '颜真卿', role: 'calligrapher', traditionallyAttributed: false },
      { name: '颜真卿', role: 'textAuthor', traditionallyAttributed: false }
    ],
    periodLabel: '唐 · 大历十四年（779年）',
    dynasty: '唐',
    dateText: '779年',
    province: '陕西',
    prefecture: '西安',
    county: '长安',
    currentLocation: '西安碑林博物馆',
    currentCustodian: '西安碑林博物馆',
    scriptStyle: '楷书',
    summary: '颜真卿七十一岁为其曾祖颜勤礼撰书神道碑，宽博雄浑，蚕头鼠尾，元气淋漓。',
    description: '民国十一年长安出土，久埋土中未经椎拓，锋颖完好如新。',
    transcription: '唐故秘书省著作郎夔州都督府长史护军颜君神道碑。曾孙鲁郡公真卿撰并书。君讳勤礼，字敬，琅邪临沂人。高祖讳见远，齐御史中丞。',
    historicalContext: '大历十四年颜真卿追述颜氏家学渊源而立此碑。',
    scholarlyResearch: '因出土较晚，字口未经后人重开，最能窥见颜体晚年藏锋浑厚之笔意。',
    sourceCitations: [],
    representativeMedia: {
      id: 'qa-m-yan-1',
      src: '',
      alt: '颜勤礼碑合成拓片',
      width: 960,
      height: 1240,
      placeholderColor: '#211F1C',
      renditions: [],
      zoom: undefined,
      feed: { fit: 'contain', y: 0.5 },
      live: false
    },
    media: [
      {
        id: 'qa-m-yan-1',
        src: '',
        alt: '颜勤礼碑碑阳拓片（合成图 1）',
        width: 960,
        height: 1240,
        placeholderColor: '#211F1C',
        renditions: [],
        zoom: undefined,
        feed: undefined,
        live: false
      },
      {
        id: 'qa-m-yan-2',
        src: '',
        alt: '颜勤礼碑「颜」字特写（合成图 2）',
        width: 1080,
        height: 1080,
        placeholderColor: '#2B2823',
        renditions: [],
        zoom: undefined,
        feed: undefined,
        live: false
      }
    ]
  },
  {
    id: `${QA_SYNTHETIC_ID_PREFIX}hanshi`,
    kind: 'calligraphy',
    title: '黄州寒食诗帖（合成样例）',
    aliases: ['寒食帖', '苏轼寒食诗卷'],
    contributors: [
      { name: '苏轼', role: 'calligrapher', traditionallyAttributed: false },
      { name: '苏轼', role: 'textAuthor', traditionallyAttributed: false }
    ],
    periodLabel: '北宋 · 元丰五年（1082年）',
    dynasty: '北宋',
    dateText: '1082年',
    province: '湖北',
    prefecture: '黄冈',
    county: '黄州',
    currentLocation: '台北',
    currentCustodian: '台北故宫博物院',
    scriptStyle: '行书',
    summary: '天下第三行书，字形由小渐大、笔势由缓渐急，浓墨沉着痛快，卷后附黄庭坚名跋。',
    description: '纸本墨迹卷，纵三十四点二厘米，横一百九十九点五厘米，诗十七行一百二十九字。',
    transcription: '自我来黄州，已过三寒食。年年欲惜春，春去不容惜。今年又苦雨，两月秋萧瑟。卧闻海棠花，泥污燕支雪。暗中偷负去，夜半真有力。何殊病少年，病起头已白。春江欲入户，雨势来不已。小屋如渔舟，濛濛水云里。空庖煮寒菜，破灶烧湿苇。那知是寒食，但见乌衔纸。君门深九重，坟墓在万里。也拟哭途穷，死灰吹不起。',
    historicalContext: '苏轼谪居黄州第三年寒食日感怀赋诗二首，后书成此卷。',
    scholarlyResearch: '黄庭坚题跋叹曰：「东坡此诗似李太白，犹恐太白有未到处；此书兼颜鲁公、杨少师、李西台笔意，试使东坡复为之，未必及此。」',
    sourceCitations: [],
    representativeMedia: {
      id: 'qa-m-hanshi-1',
      src: '',
      alt: '黄州寒食诗帖合成手卷',
      width: 1440,
      height: 900,
      placeholderColor: '#DED5C3',
      renditions: [],
      zoom: undefined,
      feed: { fit: 'contain', y: 0.5 },
      live: false
    },
    media: [
      {
        id: 'qa-m-hanshi-1',
        src: '',
        alt: '寒食帖前首（合成图 1）',
        width: 1440,
        height: 900,
        placeholderColor: '#DED5C3',
        renditions: [],
        zoom: undefined,
        feed: undefined,
        live: false
      },
      {
        id: 'qa-m-hanshi-2',
        src: '',
        alt: '寒食帖次首与跋尾（合成图 2）',
        width: 1360,
        height: 960,
        placeholderColor: '#D7CEBB',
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

export function getQaSyntheticCatalogDetails(
  isDebugBuild: boolean = BuildProfile.DEBUG
): ReadonlyArray<CatalogDetail> {
  if (!isDebugBuild) {
    return [];
  }
  return QA_SYNTHETIC_DETAILS;
}

export function catalogDetailToDiscoverItem(detail: CatalogDetail): DiscoverItem {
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

export function publishedWorkToDiscoverItem(work: PublishedWorkItem): DiscoverItem {
  const gallery: CatalogMediaItem[] = [];
  for (let i = 0; i < work.media.length; i++) {
    const wm = work.media[i];
    gallery.push({
      id: wm.id,
      src: wm.src,
      alt: work.title,
      width: wm.width,
      height: wm.height,
      placeholderColor: wm.placeholderColor,
      renditions: wm.renditions,
      zoom: undefined,
      feed: wm.feed ?? { fit: 'contain', y: 0.5 },
      live: wm.motionSrc !== undefined
    });
  }
  const authorDisplay = work.authorStudioName !== undefined && work.authorStudioName.length > 0
    ? `${work.authorName} · ${work.authorStudioName}`
    : work.authorName;
  return {
    target: { type: 'work', id: work.id },
    title: work.title,
    kind: 'calligraphy',
    periodLabel: work.authorship?.referenceTitle !== undefined
      ? `临习 / 考读 · ${work.authorship.referenceTitle}`
      : '社区创作',
    province: undefined,
    scriptStyle: undefined,
    excerpt: work.text,
    excerptSource: 'description',
    aliases: [],
    contributors: [
      { name: authorDisplay, role: 'calligrapher', traditionallyAttributed: false }
    ],
    authorId: work.authorId,
    firstPublishedAt: work.firstPublishedAt,
    media: gallery.length > 0 ? gallery[0] : undefined,
    gallery,
    mediaCount: gallery.length,
    live: false
  };
}

export function detailToCatalogSummary(detail: CatalogDetail): CatalogSummaryItem {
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

function matchesDetailFilters(detail: CatalogDetail, filters: CatalogActiveFilters | undefined): boolean {
  if (filters === undefined) {
    return true;
  }
  if (filters.dynasty.length > 0) {
    if (detail.dynasty === undefined || filters.dynasty.indexOf(detail.dynasty) < 0) {
      return false;
    }
  }
  if (filters.script.length > 0) {
    if (detail.scriptStyle === undefined || filters.script.indexOf(detail.scriptStyle) < 0) {
      return false;
    }
  }
  if (filters.originalRegion.length > 0) {
    if (detail.province === undefined || filters.originalRegion.indexOf(detail.province) < 0) {
      return false;
    }
  }
  if (filters.calligrapher.length > 0) {
    let matchedCalligrapher = false;
    for (let i = 0; i < detail.contributors.length; i++) {
      const c = detail.contributors[i];
      if (c.role === 'calligrapher' && filters.calligrapher.indexOf(c.name) >= 0) {
        matchedCalligrapher = true;
        break;
      }
    }
    if (!matchedCalligrapher) {
      return false;
    }
  }
  if (filters.textAuthor.length > 0) {
    let matchedAuthor = false;
    for (let i = 0; i < detail.contributors.length; i++) {
      const c = detail.contributors[i];
      if (c.role === 'textAuthor' && filters.textAuthor.indexOf(c.name) >= 0) {
        matchedAuthor = true;
        break;
      }
    }
    if (!matchedAuthor) {
      return false;
    }
  }
  return true;
}

export function buildQaDiscoverItems(
  scenario: QaScenarioId,
  isDebugBuild: boolean = BuildProfile.DEBUG,
  communityWorks: ReadonlyArray<PublishedWorkItem> = []
): DiscoverItem[] {
  if (!isDebugBuild || scenario === 'empty' || scenario === 'unavailable' || scenario === 'unexpected_error') {
    return [];
  }
  if (scenario === 'small_populated') {
    return [
      catalogDetailToDiscoverItem(QA_SYNTHETIC_DETAILS[0]),
      catalogDetailToDiscoverItem(QA_SYNTHETIC_DETAILS[1])
    ];
  }
  const out: DiscoverItem[] = [];
  const publicWorks: PublishedWorkItem[] = [];
  for (let i = 0; i < communityWorks.length; i++) {
    if (communityWorks[i].available && communityWorks[i].publiclyVisible && communityWorks[i].visibility === 'public') {
      publicWorks.push(communityWorks[i]);
    }
  }
  // Prepend any user-created works published during the active session (idx >= 4), then interleave museum steles & scholar posts
  let workIdx = 0;
  for (let i = 0; i < QA_SYNTHETIC_DETAILS.length; i++) {
    out.push(catalogDetailToDiscoverItem(QA_SYNTHETIC_DETAILS[i]));
    if (workIdx < publicWorks.length && (i === 0 || i === 1 || i === 3 || i === 6)) {
      out.push(publishedWorkToDiscoverItem(publicWorks[workIdx]));
      workIdx++;
    }
  }
  while (workIdx < publicWorks.length) {
    out.unshift(publishedWorkToDiscoverItem(publicWorks[workIdx]));
    workIdx++;
  }
  return out;
}

export function buildQaCatalogItems(
  scenario: QaScenarioId,
  kind?: CatalogKind,
  isDebugBuild: boolean = BuildProfile.DEBUG,
  activeFilters?: CatalogActiveFilters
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
    if ((kind === undefined || kind === 'unknown' || item.kind === kind) && matchesDetailFilters(item, activeFilters)) {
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
    dynasty: { values: ['东汉', '东晋', '北魏', '唐', '北宋'], unknownCount: 0, unsuppliedCount: 0 },
    script: { values: ['隶书', '行书', '楷书', '魏碑'], unknownCount: 0, unsuppliedCount: 0 },
    originalRegion: { values: ['陕西', '浙江', '山东', '湖北', '河南'], unknownCount: 0, unsuppliedCount: 0 },
    calligrapher: { values: ['王羲之', '冯承素', '欧阳询', '颜真卿', '苏轼'], unknownCount: 4, unsuppliedCount: 0 },
    textAuthor: { values: ['王升', '韩敕', '魏徵', '颜真卿', '苏轼'], unknownCount: 4, unsuppliedCount: 0 }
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
    { dimension: 'era', value: '北宋', label: '北宋', count: 16 },
    { dimension: 'category', value: 'inscription', label: '摩崖碑刻', count: 42 },
    { dimension: 'category', value: 'calligraphy', label: '法书墨迹', count: 29 }
  ];
}
