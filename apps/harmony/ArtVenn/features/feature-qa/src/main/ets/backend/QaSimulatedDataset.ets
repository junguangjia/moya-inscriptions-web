import BuildProfile from 'BuildProfile';
import {
  ArticleAuthoringGrant,
  ArticleCollectionDetail,
  ArticleCollectionMember,
  ArticleDetail,
  ArticleDocument,
  ArticleDraft,
  ArticleSummary,
  AuthSessionPayload,
  AuthorProfile,
  DirectConversation,
  DirectMessageItem,
  DiscussionComment,
  NotificationItem,
  PublishedWorkItem,
  PublishingDraft,
  PublishingMediaItem,
  PublishingSnapshot,
  ReportCase,
  ReportingDecisionCase,
  ReportingInboxItem,
  ThreadSummary,
  TimelineEntry
} from '@artvenn/core-model';
import {
  QA_SYNTHETIC_ACCOUNT_PREFIX,
  buildQaCatalogDetail,
  detailToCatalogSummary
} from '../fixtures/QaScenarios';

export const QA_USER_SHEN_ID: string = `${QA_SYNTHETIC_ACCOUNT_PREFIX}shenmoqing`;
export const QA_USER_GU_ID: string = `${QA_SYNTHETIC_ACCOUNT_PREFIX}guyanqiu`;
export const QA_USER_LIN_ID: string = `${QA_SYNTHETIC_ACCOUNT_PREFIX}linqiyun`;
export const QA_USER_ZHOU_ID: string = `${QA_SYNTHETIC_ACCOUNT_PREFIX}zhouboshan`;

export function buildQaDemoAccountSessions(
  isDebugBuild: boolean = BuildProfile.DEBUG
): AuthSessionPayload[] {
  if (!isDebugBuild) {
    return [];
  }
  return [
    {
      credentialValue: 'qa-synthetic-session-gu',
      expiresAt: '2028-12-31T23:59:59Z',
      profile: {
        id: QA_USER_GU_ID,
        handle: 'gu_yanqiu',
        displayName: '顾砚秋',
        studioName: '观碑阁'
      }
    },
    {
      credentialValue: 'qa-synthetic-session-shen',
      expiresAt: '2028-12-31T23:59:59Z',
      profile: {
        id: QA_USER_SHEN_ID,
        handle: 'shen_moqing',
        displayName: '沈墨卿',
        studioName: '清风斋'
      }
    }
  ];
}

export function buildInitialQaAuthors(): AuthorProfile[] {
  return [
    {
      id: QA_USER_SHEN_ID,
      handle: 'shen_moqing',
      displayName: '沈墨卿',
      bio: '习汉隶与二王尺牍十余载，偏爱褒斜摩崖与宋人手札，日课不辍。',
      studioName: '清风斋',
      studioNameSuffix: '斋',
      ipLocation: '浙江',
      isOwner: true,
      following: false,
      nextAvatarChangeAt: undefined,
      avatar: undefined,
      background: {
        id: 'qa-m-bg-shen',
        src: '',
        width: 1200,
        height: 900,
        renditions: []
      },
      privacy: {
        favorites: 'public',
        likes: 'public',
        followers: 'public',
        following: 'public'
      },
      totals: {
        works: 2,
        favorites: 4,
        likes: 3,
        followers: 3,
        following: 2
      }
    },
    {
      id: QA_USER_GU_ID,
      handle: 'gu_yanqiu',
      displayName: '顾砚秋',
      bio: '常驻关中访碑，整理汉唐石刻善拓、字口校勘与历代题跋汇编。',
      studioName: '观碑阁',
      studioNameSuffix: '阁',
      ipLocation: '陕西',
      isOwner: false,
      following: true,
      nextAvatarChangeAt: undefined,
      avatar: undefined,
      background: {
        id: 'qa-m-bg-gu',
        src: '',
        width: 1200,
        height: 900,
        renditions: []
      },
      privacy: {
        favorites: 'public',
        likes: 'public',
        followers: 'public',
        following: 'public'
      },
      totals: {
        works: 1,
        favorites: 3,
        likes: 4,
        followers: 18,
        following: 6
      }
    },
    {
      id: QA_USER_LIN_ID,
      handle: 'lin_qiyun',
      displayName: '林栖云',
      bio: '专研晋唐小楷、宋人尚意行书与麻纸墨法。',
      studioName: '松雪堂',
      studioNameSuffix: '堂',
      ipLocation: '江苏',
      isOwner: false,
      following: true,
      nextAvatarChangeAt: undefined,
      avatar: undefined,
      background: {
        id: 'qa-m-lanting-1',
        src: '',
        width: 1400,
        height: 920,
        renditions: []
      },
      privacy: {
        favorites: 'public',
        likes: 'public',
        followers: 'public',
        following: 'public'
      },
      totals: {
        works: 1,
        favorites: 2,
        likes: 5,
        followers: 12,
        following: 4
      }
    },
    {
      id: QA_USER_ZHOU_ID,
      handle: 'zhou_boshan',
      displayName: '周伯山',
      bio: '蜀道摩崖石刻与北朝造像题记田野调查。',
      studioName: '石门山房',
      studioNameSuffix: '山房',
      ipLocation: '四川',
      isOwner: false,
      following: false,
      nextAvatarChangeAt: undefined,
      avatar: undefined,
      background: {
        id: 'qa-m-shimen-1',
        src: '',
        width: 1000,
        height: 1220,
        renditions: []
      },
      privacy: {
        favorites: 'public',
        likes: 'public',
        followers: 'public',
        following: 'public'
      },
      totals: {
        works: 0,
        favorites: 2,
        likes: 2,
        followers: 9,
        following: 5
      }
    }
  ];
}

export interface QaStoredWork {
  work: PublishedWorkItem;
  threadId: string | undefined;
  timelineEntryId: string | undefined;
}

export function buildInitialQaWorks(): QaStoredWork[] {
  return [
    {
      threadId: 'qa-synthetic-thread-hanli',
      timelineEntryId: 'qa-synthetic-tl-shimen',
      work: {
        id: 'qa-synthetic-work-shimen-copy',
        authorId: QA_USER_SHEN_ID,
        authorName: '沈墨卿',
        authorStudioName: '清风斋',
        title: '临〈石门颂〉「惟坤灵定位」四条屏',
        text: '以兼毫长锋逆入平出，取汉摩崖自然石理之涩势，不求蚕头燕尾之刻意雕饰。第二幅专写「命」字悬针长竖，请诸位书友雅正。',
        available: true,
        canEdit: true,
        publiclyVisible: true,
        visibility: 'public',
        version: 2,
        firstPublishedAt: '2026-12-20T14:20:00Z',
        editedAt: '2026-12-21T09:10:00Z',
        trashedAt: undefined,
        coverMediaId: 'qa-m-work-shimen-1',
        coverSrc: '',
        coverFeed: { fit: 'contain', y: 0.5 },
        coverRenditions: [],
        authorship: {
          kind: 'copy_practice',
          originalAuthor: '王升',
          referenceTitle: '石门颂',
          sourceNote: '据汉中市博物馆藏精拓本对临'
        },
        media: [
          {
            id: 'qa-m-work-shimen-1',
            kind: 'image',
            src: '',
            motionSrc: undefined,
            width: 1000,
            height: 1260,
            hasAudio: false,
            placeholderColor: '#EFE6D2',
            renditions: [],
            feed: { fit: 'contain', y: 0.5 }
          },
          {
            id: 'qa-m-work-shimen-2',
            kind: 'image',
            src: '',
            motionSrc: undefined,
            width: 1080,
            height: 1080,
            hasAudio: false,
            placeholderColor: '#EAE0C8',
            renditions: [],
            feed: { fit: 'contain', y: 0.5 }
          }
        ]
      }
    },
    {
      threadId: 'qa-synthetic-thread-lanting',
      timelineEntryId: 'qa-synthetic-tl-lanting',
      work: {
        id: 'qa-synthetic-work-lanting-note',
        authorId: QA_USER_SHEN_ID,
        authorName: '沈墨卿',
        authorStudioName: '清风斋',
        title: '春夜读神龙兰亭笔法札记',
        text: '细观神龙本二十个「之」字，映带顾盼皆自锋尖毫颖转换而出，绝无描头画角之病。以半熟宣小楷兼行意录此一页。',
        available: true,
        canEdit: true,
        publiclyVisible: true,
        visibility: 'public',
        version: 1,
        firstPublishedAt: '2026-12-22T21:05:00Z',
        editedAt: undefined,
        trashedAt: undefined,
        coverMediaId: 'qa-m-lanting-1',
        coverSrc: '',
        coverFeed: { fit: 'contain', y: 0.5 },
        coverRenditions: [],
        authorship: {
          kind: 'copy_practice',
          originalAuthor: '王羲之',
          referenceTitle: '兰亭序·神龙本',
          sourceNote: '故宫藏神龙本原大影印卷对临'
        },
        media: [
          {
            id: 'qa-m-lanting-1',
            kind: 'image',
            src: '',
            motionSrc: undefined,
            width: 1360,
            height: 920,
            hasAudio: false,
            placeholderColor: '#EFE6D2',
            renditions: [],
            feed: { fit: 'contain', y: 0.5 }
          },
          {
            id: 'qa-m-lanting-2',
            kind: 'image',
            src: '',
            motionSrc: undefined,
            width: 1200,
            height: 1100,
            hasAudio: false,
            placeholderColor: '#E7DEC9',
            renditions: [],
            feed: { fit: 'contain', y: 0.5 }
          }
        ]
      }
    },
    {
      threadId: 'qa-synthetic-thread-hanli',
      timelineEntryId: 'qa-synthetic-tl-caocuan',
      work: {
        id: 'qa-synthetic-work-gu-rubbing',
        authorId: QA_USER_GU_ID,
        authorName: '顾砚秋',
        authorStudioName: '观碑阁',
        title: '关中访碑记：西安碑林〈曹全碑〉旧拓校读',
        text: '对比明拓「因」字未损本与清乾隆拓本，可见笔致愈发凝练而不失舒展，波磔轻重过渡在石花未扩前尤为分明。',
        available: true,
        canEdit: false,
        publiclyVisible: true,
        visibility: 'public',
        version: 1,
        firstPublishedAt: '2026-12-23T11:30:00Z',
        editedAt: undefined,
        trashedAt: undefined,
        coverMediaId: 'qa-m-cao-1',
        coverSrc: '',
        coverFeed: { fit: 'contain', y: 0.5 },
        coverRenditions: [],
        authorship: {
          kind: 'material_sharing',
          originalAuthor: undefined,
          referenceTitle: '汉郃阳令曹全碑',
          sourceNote: '关中金石田野访察与旧拓比勘手记'
        },
        media: [
          {
            id: 'qa-m-cao-1',
            kind: 'image',
            src: '',
            motionSrc: undefined,
            width: 920,
            height: 1180,
            hasAudio: false,
            placeholderColor: '#252320',
            renditions: [],
            feed: { fit: 'contain', y: 0.5 }
          }
        ]
      }
    },
    {
      threadId: 'qa-synthetic-thread-song',
      timelineEntryId: 'qa-synthetic-tl-hanshi',
      work: {
        id: 'qa-synthetic-work-lin-hanshi',
        authorId: QA_USER_LIN_ID,
        authorName: '林栖云',
        authorStudioName: '松雪堂',
        title: '节临东坡〈寒食帖〉雨意一段',
        text: '东坡此卷由舒缓渐入沉郁，「空庖煮寒菜，破灶烧湿苇」数行字势倾侧而重心稳若磐石，侧锋取妍处全赖腕底涩劲支撑。',
        available: true,
        canEdit: false,
        publiclyVisible: true,
        visibility: 'public',
        version: 1,
        firstPublishedAt: '2026-12-24T16:45:00Z',
        editedAt: undefined,
        trashedAt: undefined,
        coverMediaId: 'qa-m-hanshi-1',
        coverSrc: '',
        coverFeed: { fit: 'contain', y: 0.5 },
        coverRenditions: [],
        authorship: {
          kind: 'copy_practice',
          originalAuthor: '苏轼',
          referenceTitle: '黄州寒食诗帖',
          sourceNote: '水轩澄心堂仿古麻纸节临'
        },
        media: [
          {
            id: 'qa-m-hanshi-1',
            kind: 'image',
            src: '',
            motionSrc: undefined,
            width: 1400,
            height: 920,
            hasAudio: false,
            placeholderColor: '#DED5C3',
            renditions: [],
            feed: { fit: 'contain', y: 0.5 }
          }
        ]
      }
    },
    {
      threadId: 'qa-synthetic-thread-hanli',
      timelineEntryId: 'qa-synthetic-tl-shimen',
      work: {
        id: 'qa-synthetic-work-words-note',
        authorId: QA_USER_GU_ID,
        authorName: '顾砚秋',
        authorStudioName: '观碑阁',
        title: '夜读褒斜摩崖札记一则',
        text: '古人摩崖不先界格，因石势高下而布字，故字有奇正，行有疏密。今人临汉隶多困于平直匀停，若以篆籀圆劲之毫行于粗麻生宣，略去燕尾圭角，反得汉人天真烂漫之趣。',
        available: true,
        canEdit: false,
        publiclyVisible: true,
        visibility: 'public',
        version: 1,
        firstPublishedAt: '2026-12-25T20:15:00Z',
        editedAt: undefined,
        trashedAt: undefined,
        coverMediaId: undefined,
        coverSrc: undefined,
        coverFeed: undefined,
        coverRenditions: [],
        authorship: {
          kind: 'original',
          originalAuthor: undefined,
          referenceTitle: undefined,
          sourceNote: undefined
        },
        media: []
      }
    }
  ];
}

export function buildInitialQaTimelineEntries(): TimelineEntry[] {
  return [
    {
      id: 'qa-synthetic-tl-oracle',
      title: '武丁贞卜甲骨刻辞',
      fullTitle: '商代晚期武丁时期宾组大版牛胛骨刻辞（合成样例）',
      startYear: -1200,
      endYear: -1190,
      precision: 'period',
      dateLabel: '武丁时期（约前1200年）',
      onAxis: true,
      chapter: '商',
      polity: null,
      disputed: false,
      groupId: null,
      groupTitle: null,
      province: '河南安阳',
      holder: '中国国家博物馆',
      catalogId: null,
      media: {
        id: 'qa-m-oracle-1',
        src: '',
        alt: '甲骨刻辞拓影',
        width: 960,
        height: 1200,
        placeholderColor: '#22201D',
        renditions: [],
        zoom: undefined,
        feed: undefined,
        live: false
      }
    },
    {
      id: 'qa-synthetic-tl-maogong',
      title: '毛公鼎铭文',
      fullTitle: '西周宣王毛公鼎四百九十九字长铭（合成样例）',
      startYear: -827,
      endYear: -827,
      precision: 'year',
      dateLabel: '周宣王元年（前827年）',
      onAxis: true,
      chapter: '西周',
      polity: null,
      disputed: false,
      groupId: null,
      groupTitle: null,
      province: '陕西岐山',
      holder: '台北故宫博物院',
      catalogId: null,
      media: {
        id: 'qa-m-maogong-1',
        src: '',
        alt: '毛公鼎铭文全形拓',
        width: 960,
        height: 1200,
        placeholderColor: '#22201D',
        renditions: [],
        zoom: undefined,
        feed: undefined,
        live: false
      }
    },
    {
      id: 'qa-synthetic-tl-shigu',
      title: '秦石鼓文',
      fullTitle: '先秦陈仓石鼓十碣猎碣刻石（合成样例）',
      startYear: -420,
      endYear: -375,
      precision: 'multi',
      dateLabel: '秦灵公至献公（年代诸家有异说）',
      onAxis: true,
      chapter: '战国',
      polity: '秦',
      disputed: true,
      groupId: null,
      groupTitle: null,
      province: '陕西宝鸡',
      holder: '故宫博物院',
      catalogId: null,
      media: {
        id: 'qa-m-shigu-1',
        src: '',
        alt: '石鼓文吾车鼓拓本',
        width: 1080,
        height: 920,
        placeholderColor: '#201E1B',
        renditions: [],
        zoom: undefined,
        feed: undefined,
        live: false
      }
    },
    {
      id: 'qa-synthetic-tl-yishan',
      title: '峄山刻石',
      fullTitle: '秦始皇东巡峄山李斯小篆刻石（宋郑文宝长安重刻本）',
      startYear: -219,
      endYear: -219,
      precision: 'year',
      dateLabel: '秦始皇二十八年（前219年）',
      onAxis: true,
      chapter: '秦',
      polity: null,
      disputed: false,
      groupId: null,
      groupTitle: null,
      province: '山东邹城',
      holder: '西安碑林博物馆',
      catalogId: null,
      media: {
        id: 'qa-m-yishan-1',
        src: '',
        alt: '峄山刻石小篆拓片',
        width: 900,
        height: 1220,
        placeholderColor: '#1E1D1B',
        renditions: [],
        zoom: undefined,
        feed: undefined,
        live: false
      }
    },
    {
      id: 'qa-synthetic-tl-shimen',
      title: '石门颂',
      fullTitle: '东汉故司隶校尉楗为杨君颂摩崖（合成样例）',
      startYear: 148,
      endYear: 148,
      precision: 'year',
      dateLabel: '建和二年（148年）',
      onAxis: true,
      chapter: '东汉',
      polity: null,
      disputed: false,
      groupId: null,
      groupTitle: null,
      province: '陕西汉中',
      holder: '汉中市博物馆',
      catalogId: 'qa-synthetic-shimen',
      media: {
        id: 'qa-m-shimen-1',
        src: '',
        alt: '石门颂拓片',
        width: 1000,
        height: 1220,
        placeholderColor: '#2B2925',
        renditions: [],
        zoom: undefined,
        feed: undefined,
        live: false
      }
    },
    {
      id: 'qa-synthetic-tl-yiying',
      title: '乙瑛碑',
      fullTitle: '东汉鲁相乙瑛请置孔庙百石卒史碑',
      startYear: 153,
      endYear: 153,
      precision: 'year',
      dateLabel: '永兴元年（153年）',
      onAxis: true,
      chapter: '东汉',
      polity: null,
      disputed: false,
      groupId: 'qa-grp-qufu-han',
      groupTitle: '曲阜孔庙汉碑三品（永兴至建宁）',
      province: '山东曲阜',
      holder: '曲阜汉魏碑刻陈列馆',
      catalogId: null,
      media: null
    },
    {
      id: 'qa-synthetic-tl-liqi',
      title: '礼器碑',
      fullTitle: '东汉鲁相韩敕造孔庙礼器碑（合成样例）',
      startYear: 156,
      endYear: 156,
      precision: 'year',
      dateLabel: '永寿二年（156年）',
      onAxis: true,
      chapter: '东汉',
      polity: null,
      disputed: false,
      groupId: 'qa-grp-qufu-han',
      groupTitle: '曲阜孔庙汉碑三品（永兴至建宁）',
      province: '山东曲阜',
      holder: '曲阜汉魏碑刻陈列馆',
      catalogId: 'qa-synthetic-liqi',
      media: {
        id: 'qa-m-liqi-1',
        src: '',
        alt: '礼器碑拓片',
        width: 940,
        height: 1240,
        placeholderColor: '#252320',
        renditions: [],
        zoom: undefined,
        feed: undefined,
        live: false
      }
    },
    {
      id: 'qa-synthetic-tl-shichen',
      title: '史晨碑',
      fullTitle: '东汉鲁相史晨祀孔子奏铭',
      startYear: 169,
      endYear: 169,
      precision: 'year',
      dateLabel: '建宁二年（169年）',
      onAxis: true,
      chapter: '东汉',
      polity: null,
      disputed: false,
      groupId: 'qa-grp-qufu-han',
      groupTitle: '曲阜孔庙汉碑三品（永兴至建宁）',
      province: '山东曲阜',
      holder: '曲阜汉魏碑刻陈列馆',
      catalogId: null,
      media: null
    },
    {
      id: 'qa-synthetic-tl-caocuan',
      title: '曹全碑',
      fullTitle: '东汉郃阳令曹全碑（合成样例）',
      startYear: 185,
      endYear: 185,
      precision: 'year',
      dateLabel: '中平二年（185年）',
      onAxis: true,
      chapter: '东汉',
      polity: null,
      disputed: false,
      groupId: null,
      groupTitle: null,
      province: '陕西合阳',
      holder: '西安碑林博物馆',
      catalogId: 'qa-synthetic-caocuan',
      media: {
        id: 'qa-m-cao-1',
        src: '',
        alt: '曹全碑拓片',
        width: 900,
        height: 1180,
        placeholderColor: '#2E2B26',
        renditions: [],
        zoom: undefined,
        feed: undefined,
        live: false
      }
    },
    {
      id: 'qa-synthetic-tl-lanting',
      title: '兰亭序·神龙本',
      fullTitle: '东晋王羲之兰亭集序（唐冯承素双钩神龙本）',
      startYear: 353,
      endYear: 353,
      precision: 'year',
      dateLabel: '永和九年（353年）',
      onAxis: true,
      chapter: '两晋',
      polity: '东晋',
      disputed: false,
      groupId: null,
      groupTitle: null,
      province: '浙江绍兴',
      holder: '故宫博物院',
      catalogId: 'qa-synthetic-lanting',
      media: {
        id: 'qa-m-lanting-1',
        src: '',
        alt: '兰亭序神龙本',
        width: 1400,
        height: 920,
        placeholderColor: '#DCD4C3',
        renditions: [],
        zoom: undefined,
        feed: undefined,
        live: false
      }
    },
    {
      id: 'qa-synthetic-tl-zml',
      title: '张猛龙碑',
      fullTitle: '北魏鲁郡太守张府君清颂之碑（合成样例）',
      startYear: 522,
      endYear: 522,
      precision: 'year',
      dateLabel: '正光三年（522年）',
      onAxis: true,
      chapter: '南北朝',
      polity: '北魏',
      disputed: false,
      groupId: null,
      groupTitle: null,
      province: '山东曲阜',
      holder: '曲阜汉魏碑刻陈列馆',
      catalogId: 'qa-synthetic-zhangmenglong',
      media: {
        id: 'qa-m-zml-1',
        src: '',
        alt: '张猛龙碑拓片',
        width: 920,
        height: 1200,
        placeholderColor: '#1E1D1B',
        renditions: [],
        zoom: undefined,
        feed: undefined,
        live: false
      }
    },
    {
      id: 'qa-synthetic-tl-jcg',
      title: '九成宫醴泉铭',
      fullTitle: '唐魏徵撰欧阳询正书九成宫醴泉铭（合成样例）',
      startYear: 632,
      endYear: 632,
      precision: 'year',
      dateLabel: '贞观六年（632年）',
      onAxis: true,
      chapter: '唐',
      polity: null,
      disputed: false,
      groupId: null,
      groupTitle: null,
      province: '陕西麟游',
      holder: '麟游县博物馆',
      catalogId: 'qa-synthetic-jiuchenggong',
      media: {
        id: 'qa-m-jcg-1',
        src: '',
        alt: '九成宫醴泉铭',
        width: 900,
        height: 1220,
        placeholderColor: '#201E1B',
        renditions: [],
        zoom: undefined,
        feed: undefined,
        live: false
      }
    },
    {
      id: 'qa-synthetic-tl-yan',
      title: '颜勤礼碑',
      fullTitle: '唐颜真卿撰并书颜勤礼神道碑（合成样例）',
      startYear: 779,
      endYear: 779,
      precision: 'year',
      dateLabel: '大历十四年（779年）',
      onAxis: true,
      chapter: '唐',
      polity: null,
      disputed: false,
      groupId: null,
      groupTitle: null,
      province: '陕西西安',
      holder: '西安碑林博物馆',
      catalogId: 'qa-synthetic-yanqinli',
      media: {
        id: 'qa-m-yan-1',
        src: '',
        alt: '颜勤礼碑拓片',
        width: 960,
        height: 1240,
        placeholderColor: '#211F1C',
        renditions: [],
        zoom: undefined,
        feed: undefined,
        live: false
      }
    },
    {
      id: 'qa-synthetic-tl-hanshi',
      title: '黄州寒食诗帖',
      fullTitle: '北宋苏轼书黄州寒食诗卷并黄庭坚跋（合成样例）',
      startYear: 1082,
      endYear: 1082,
      precision: 'year',
      dateLabel: '元丰五年（1082年）',
      onAxis: true,
      chapter: '宋辽金夏',
      polity: '北宋',
      disputed: false,
      groupId: null,
      groupTitle: null,
      province: '湖北黄冈',
      holder: '台北故宫博物院',
      catalogId: 'qa-synthetic-hanshi',
      media: {
        id: 'qa-m-hanshi-1',
        src: '',
        alt: '黄州寒食诗帖',
        width: 1440,
        height: 900,
        placeholderColor: '#DED5C3',
        renditions: [],
        zoom: undefined,
        feed: undefined,
        live: false
      }
    },
    {
      id: 'qa-synthetic-tl-jin',
      title: '党怀英篆书碑',
      fullTitle: '金代翰林学士承旨党怀英玉筋篆刻石',
      startYear: 1184,
      endYear: 1184,
      precision: 'year',
      dateLabel: '大定二十四年（1184年）',
      onAxis: true,
      chapter: '宋辽金夏',
      polity: '金',
      disputed: false,
      groupId: null,
      groupTitle: null,
      province: '山东泰安',
      holder: '岱庙碑廊',
      catalogId: null,
      media: {
        id: 'qa-m-jin-1',
        src: '',
        alt: '党怀英篆书碑拓影',
        width: 900,
        height: 1180,
        placeholderColor: '#1F1E1B',
        renditions: [],
        zoom: undefined,
        feed: undefined,
        live: false
      }
    },
    {
      id: 'qa-synthetic-tl-zhao',
      title: '赵孟頫胆巴碑',
      fullTitle: '元赵孟頫奉敕书大元敕赐龙兴寺大觉普慈广照无上帝师碑',
      startYear: 1316,
      endYear: 1316,
      precision: 'year',
      dateLabel: '延祐三年（1316年）',
      onAxis: true,
      chapter: '元',
      polity: null,
      disputed: false,
      groupId: null,
      groupTitle: null,
      province: '北京',
      holder: '故宫博物院',
      catalogId: null,
      media: {
        id: 'qa-m-zhao-1',
        src: '',
        alt: '赵孟頫胆巴碑纸本卷',
        width: 1360,
        height: 920,
        placeholderColor: '#EFE6D2',
        renditions: [],
        zoom: undefined,
        feed: undefined,
        live: false
      }
    },
    {
      id: 'qa-synthetic-tl-wen',
      title: '文徵明赤壁赋卷',
      fullTitle: '明文徵明八十三岁行楷书前后赤壁赋手卷',
      startYear: 1552,
      endYear: 1552,
      precision: 'year',
      dateLabel: '嘉靖三十一年（1552年）',
      onAxis: true,
      chapter: '明',
      polity: null,
      disputed: false,
      groupId: null,
      groupTitle: null,
      province: '江苏苏州',
      holder: '上海博物馆',
      catalogId: null,
      media: null
    },
    {
      id: 'qa-synthetic-tl-wu',
      title: '吴昌硕临石鼓文轴',
      fullTitle: '清光绪吴昌硕以篆籀笔意临猎碣大轴',
      startYear: 1889,
      endYear: 1889,
      precision: 'year',
      dateLabel: '光绪十五年（1889年）',
      onAxis: true,
      chapter: '清',
      polity: null,
      disputed: false,
      groupId: null,
      groupTitle: null,
      province: '浙江安吉',
      holder: '浙江省博物馆',
      catalogId: null,
      media: {
        id: 'qa-m-wu-1',
        src: '',
        alt: '吴昌硕临石鼓文',
        width: 960,
        height: 1280,
        placeholderColor: '#EFE6D2',
        renditions: [],
        zoom: undefined,
        feed: undefined,
        live: false
      }
    },
    {
      id: 'qa-synthetic-tl-undated-cliff',
      title: '褒斜古栈道无纪年摩崖残石',
      fullTitle: '汉中褒谷口存汉代古道摩崖残字（具体纪年待考）',
      startYear: 80,
      endYear: 210,
      precision: 'dynasty',
      dateLabel: null,
      onAxis: false,
      chapter: '东汉',
      polity: null,
      disputed: true,
      groupId: null,
      groupTitle: null,
      province: '陕西汉中',
      holder: '汉中市博物馆',
      catalogId: null,
      media: null
    }
  ];
}

function buildShimenAcademicDocument(): ArticleDocument {
  return {
    format: 'blocknote',
    version: 1,
    references: {
      'ref_shimen_1': { type: 'catalog', catalogId: 'qa-synthetic-shimen', mediaId: 'qa-m-shimen-1' },
      'ref_shimen_2': { type: 'catalog', catalogId: 'qa-synthetic-shimen', mediaId: 'qa-m-shimen-2' }
    },
    galleries: {
      'gal_shimen': { referenceIds: ['ref_shimen_1', 'ref_shimen_2'] }
    },
    blocks: [
      {
        id: 'b_h1',
        type: 'heading',
        props: { level: 2 },
        content: [{ type: 'text', text: '一、摩崖自然岩面与篆籀圆笔的互生', styles: { bold: true } }],
        children: []
      },
      {
        id: 'b_p1',
        type: 'paragraph',
        props: { lineSpacing: 'relaxed' },
        content: [
          { type: 'text', text: '建和二年（148年）汉中太守王升撰文之《石门颂》，凿刻于褒斜道天然石壁之上。不同于庙堂平整碑版，工匠随石势起伏而施刀，使长锋羊毫的', styles: {} },
          { type: 'text', text: '逆入平出、中锋圆转', styles: { bold: true, textColor: 'red' } },
          { type: 'text', text: '得以完整保留于苍劲石理之中。', styles: {} }
        ],
        children: []
      },
      {
        id: 'b_q1',
        type: 'quote',
        props: {},
        content: [
          { type: 'text', text: '康有为《广艺舟双楫》评曰：「石门颂吾尝目为神品，盖其纵横开阖，若天马行空，无迹可求。」', styles: { italic: true } }
        ],
        children: []
      },
      {
        id: 'b_img1',
        type: 'managedImage',
        props: {
          refId: 'ref_shimen_2',
          displayWidth: 0.86,
          caption: '图一：《石门颂》「高祖受命」之「命」字悬针长竖拓影（合成展板）',
          alt: '石门颂命字局部'
        },
        content: undefined,
        children: []
      },
      {
        id: 'b_h2',
        type: 'heading',
        props: { level: 2 },
        content: [{ type: 'text', text: '二、临习要点与用笔三则', styles: { bold: true } }],
        children: []
      },
      {
        id: 'b_l1',
        type: 'numberedListItem',
        props: { start: 1 },
        content: [{ type: 'text', text: '起笔藏锋圆蓄，切忌以唐楷方折顿挫替代篆意逆锋；', styles: {} }],
        children: []
      },
      {
        id: 'b_l2',
        type: 'numberedListItem',
        props: {},
        content: [{ type: 'text', text: '横画波磔舒缓含蓄，一波三折而尾端不作燕尾圭角；', styles: {} }],
        children: []
      },
      {
        id: 'b_l3',
        type: 'numberedListItem',
        props: {},
        content: [{ type: 'text', text: '行气疏朗错落，「命」「归」「诵」诸字纵笔直下以破局促。', styles: {} }],
        children: []
      },
      {
        id: 'b_gal',
        type: 'imageGallery',
        props: { groupId: 'gal_shimen' },
        content: undefined,
        children: []
      },
      {
        id: 'b_div',
        type: 'divider',
        props: {},
        content: undefined,
        children: []
      },
      {
        id: 'b_ref',
        type: 'catalogReference',
        props: { catalogId: 'qa-synthetic-shimen' },
        content: undefined,
        children: []
      }
    ]
  };
}

function buildLantingAcademicDocument(): ArticleDocument {
  return {
    format: 'blocknote',
    version: 1,
    references: {
      'ref_lt_1': { type: 'catalog', catalogId: 'qa-synthetic-lanting', mediaId: 'qa-m-lanting-1' }
    },
    galleries: {},
    blocks: [
      {
        id: 'lt_h1',
        type: 'heading',
        props: { level: 2 },
        content: [{ type: 'text', text: '双钩廓填与游丝映带的墨色层次', styles: { bold: true } }],
        children: []
      },
      {
        id: 'lt_p1',
        type: 'paragraph',
        props: { lineSpacing: 'relaxed' },
        content: [
          { type: 'text', text: '冯承素摹《神龙本兰亭序》最不可及处，在于并未使用均匀浓墨平涂，而是以淡墨打底、重墨积点还原王羲之鼠须笔在蚕茧纸上的', styles: {} },
          { type: 'text', text: '破锋、贼毫与涂乙改字痕迹', styles: { bold: true, backgroundColor: 'red' } },
          { type: 'text', text: '。', styles: {} }
        ],
        children: []
      },
      {
        id: 'lt_img',
        type: 'managedImage',
        props: {
          refId: 'ref_lt_1',
          displayWidth: 1.0,
          caption: '图：《兰亭序·神龙本》卷首「神龙」半印与起首六行（合成手卷）'
        },
        content: undefined,
        children: []
      },
      {
        id: 'lt_ref',
        type: 'catalogReference',
        props: { catalogId: 'qa-synthetic-lanting' },
        content: undefined,
        children: []
      }
    ]
  };
}

function buildExhibitNewsDocument(): ArticleDocument {
  return {
    format: 'blocknote',
    version: 1,
    references: {
      'ref_cao': { type: 'catalog', catalogId: 'qa-synthetic-caocuan', mediaId: 'qa-m-cao-1' },
      'ref_yan': { type: 'catalog', catalogId: 'qa-synthetic-yanqinli', mediaId: 'qa-m-yan-1' }
    },
    galleries: {
      'gal_beilin': { referenceIds: ['ref_cao', 'ref_yan'] }
    },
    blocks: [
      {
        id: 'ex_h1',
        type: 'heading',
        props: { level: 2 },
        content: [{ type: 'text', text: '汉隶秀骨与盛唐庙堂气象同堂并陈', styles: { bold: true } }],
        children: []
      },
      {
        id: 'ex_p1',
        type: 'paragraph',
        props: {},
        content: [
          { type: 'text', text: '本期导览聚焦关中汉唐碑刻传统，精选《郃阳令曹全碑》明初未断本与民国初年出土之《颜勤礼碑》早期精拓，呈现石刻文字由汉隶波磔向唐楷宽博演进之关键脉络。', styles: {} }
        ],
        children: []
      },
      {
        id: 'ex_b1',
        type: 'bulletListItem',
        props: {},
        content: [{ type: 'text', text: '东汉《曹全碑》：字口清朗，横画舒展如飞鸟展翼；', styles: {} }],
        children: []
      },
      {
        id: 'ex_b2',
        type: 'bulletListItem',
        props: {},
        content: [{ type: 'text', text: '唐《颜勤礼碑》：久埋土中未经宋明翻刻，藏锋屋漏痕宛然。', styles: {} }],
        children: []
      },
      {
        id: 'ex_gal',
        type: 'imageGallery',
        props: { groupId: 'gal_beilin' },
        content: undefined,
        children: []
      },
      {
        id: 'ex_ref1',
        type: 'catalogReference',
        props: { catalogId: 'qa-synthetic-caocuan' },
        content: undefined,
        children: []
      },
      {
        id: 'ex_ref2',
        type: 'catalogReference',
        props: { catalogId: 'qa-synthetic-yanqinli' },
        content: undefined,
        children: []
      }
    ]
  };
}

function buildRubbingCraftNewsDocument(): ArticleDocument {
  return {
    format: 'blocknote',
    version: 1,
    references: {},
    galleries: {},
    blocks: [
      {
        id: 'rc_h1',
        type: 'heading',
        props: { level: 2 },
        content: [{ type: 'text', text: '蝉翼轻灵与乌金厚重：看纸、听锤与扑墨', styles: { bold: true } }],
        children: []
      },
      {
        id: 'rc_p1',
        type: 'paragraph',
        props: {},
        content: [
          { type: 'text', text: '金石传拓讲究「纸紧入凹、墨浮于表」。上纸待七分干时，以棕刷轻敲使宣纸紧贴字口，再用拓包蘸宿墨油烟层层扑打，方能得字口如刀切、墨色似漆光之善本。', styles: {} }
        ],
        children: []
      },
      {
        id: 'rc_ref',
        type: 'catalogReference',
        props: { catalogId: 'qa-synthetic-liqi' },
        content: undefined,
        children: []
      }
    ]
  };
}

export function buildInitialQaArticles(): ArticleDetail[] {
  return [
    {
      id: 'qa-synthetic-art-shimen',
      presentation: 'academic',
      title: '褒斜道石门摩崖的凿刻肌理与汉隶笔势研究',
      subtitle: '兼论《石门颂》长竖悬针与篆籀圆笔在摩崖石壁上的还原',
      summary: '结合褒斜栈道现场摩崖石理与早期精拓，剖析《石门颂》逆锋圆转、纵横开阖的用笔特征及日常临习法门。',
      section: '金石考据',
      issue: '第十二辑',
      byline: '顾砚秋 · 观碑阁',
      cover: {
        id: 'qa-m-art-shimen',
        src: '',
        alt: '石门颂专题封面',
        width: 1200,
        height: 750,
        placeholderColor: '#252320',
        renditions: [],
        zoom: undefined,
        feed: undefined,
        live: false
      },
      managedCover: undefined,
      firstPublishedAt: '2026-12-18T10:00:00Z',
      publishedAt: '2026-12-18T10:00:00Z',
      updatedAt: '2026-12-19T08:30:00Z',
      intro: '汉三颂之中，《石门颂》最以野逸天真称冠。其笔意不在平铺直叙之蚕头燕尾，而在山崖石壁间随势赋形之生机。',
      sections: [],
      citations: [
        { text: '清·翁方纲《两汉金石记》卷六「汉司隶校尉杨孟文石门颂考」（合成校验引文）', url: null },
        { text: '清·康有为《广艺舟双楫·碑品第十七》', url: null }
      ],
      document: buildShimenAcademicDocument(),
      resolvedReferences: {
        'ref_shimen_1': {
          type: 'catalog',
          catalogMedia: {
            id: 'qa-m-shimen-1',
            src: '',
            alt: '石门颂整纸拓片',
            width: 1000,
            height: 1220,
            placeholderColor: '#2B2925',
            renditions: [],
            zoom: undefined,
            feed: undefined,
            live: false
          }
        },
        'ref_shimen_2': {
          type: 'catalog',
          catalogMedia: {
            id: 'qa-m-shimen-2',
            src: '',
            alt: '石门颂命字局部',
            width: 1080,
            height: 1080,
            placeholderColor: '#34312C',
            renditions: [],
            zoom: undefined,
            feed: undefined,
            live: false
          }
        }
      }
    },
    {
      id: 'qa-synthetic-art-exhibit',
      presentation: 'news',
      title: '关中汉唐名碑善拓导览：从《曹全碑》到《颜勤礼碑》',
      subtitle: '字口、石花与千年笔法的同堂对话',
      summary: '聚焦西安碑林代表性汉隶与唐楷善拓，梳理两件里程碑式碑刻在初学入门与进阶临创中的互补价值。',
      section: '展讯与导览',
      issue: '冬至特辑',
      byline: '由于艺编辑部',
      cover: {
        id: 'qa-m-art-exhibit',
        src: '',
        alt: '汉唐名碑善拓导览封面',
        width: 1200,
        height: 750,
        placeholderColor: '#1E1D1B',
        renditions: [],
        zoom: undefined,
        feed: undefined,
        live: false
      },
      managedCover: undefined,
      firstPublishedAt: '2026-12-21T09:00:00Z',
      publishedAt: '2026-12-21T09:00:00Z',
      updatedAt: '2026-12-21T09:00:00Z',
      intro: '一阴柔俊逸，一宽博浑厚；汉隶与颜楷虽隔六百载，其藏锋力透纸背之理实为一脉相承。',
      sections: [],
      citations: [
        { text: '西安碑林藏石图录导读（开发态合成校验引文）', url: null }
      ],
      document: buildExhibitNewsDocument(),
      resolvedReferences: {
        'ref_cao': {
          type: 'catalog',
          catalogMedia: {
            id: 'qa-m-cao-1',
            src: '',
            alt: '曹全碑善拓',
            width: 900,
            height: 1180,
            placeholderColor: '#2E2B26',
            renditions: [],
            zoom: undefined,
            feed: undefined,
            live: false
          }
        },
        'ref_yan': {
          type: 'catalog',
          catalogMedia: {
            id: 'qa-m-yan-1',
            src: '',
            alt: '颜勤礼碑善拓',
            width: 960,
            height: 1240,
            placeholderColor: '#211F1C',
            renditions: [],
            zoom: undefined,
            feed: undefined,
            live: false
          }
        }
      }
    },
    {
      id: 'qa-synthetic-art-lanting',
      presentation: 'academic',
      title: '从神龙本墨影层次看唐代内府双钩廓填之法',
      subtitle: '鼠须破锋、涂乙改笔与行书气脉贯通考',
      summary: '详析冯承素摹《兰亭集序》中的淡墨积染与牵丝映带，探讨硬毫与兼毫临写晋人行书的毫颖控制。',
      section: '法书源流',
      issue: '第八辑',
      byline: '林栖云 · 松雪堂',
      cover: {
        id: 'qa-m-art-lanting',
        src: '',
        alt: '神龙兰亭研究封面',
        width: 1200,
        height: 750,
        placeholderColor: '#DCD4C3',
        renditions: [],
        zoom: undefined,
        feed: undefined,
        live: false
      },
      managedCover: undefined,
      firstPublishedAt: '2026-12-22T15:30:00Z',
      publishedAt: '2026-12-22T15:30:00Z',
      updatedAt: '2026-12-22T15:30:00Z',
      intro: '世传兰亭定武刻本得其骨，神龙墨迹摹本得其肉与神。',
      sections: [],
      citations: [
        { text: '唐·何延之《兰亭记》（合成校验引文）', url: null }
      ],
      document: buildLantingAcademicDocument(),
      resolvedReferences: {
        'ref_lt_1': {
          type: 'catalog',
          catalogMedia: {
            id: 'qa-m-lanting-1',
            src: '',
            alt: '兰亭序神龙本卷首',
            width: 1400,
            height: 920,
            placeholderColor: '#DCD4C3',
            renditions: [],
            zoom: undefined,
            feed: undefined,
            live: false
          }
        }
      }
    },
    {
      id: 'qa-synthetic-art-rubbing',
      presentation: 'news',
      title: '乌金拓与蝉翼拓：金石传拓中的墨色分寸',
      subtitle: '认识早期善拓字口锋颖与后世填墨描字之别',
      summary: '从选纸、闷水、打刷到扑墨，简述传统碑版传拓工艺对读碑临帖的直接影响。',
      section: '传拓技艺',
      issue: '金石雅集',
      byline: '沈墨卿 · 清风斋',
      cover: {
        id: 'qa-m-art-rubbing',
        src: '',
        alt: '传拓技艺封面',
        width: 1200,
        height: 750,
        placeholderColor: '#22201D',
        renditions: [],
        zoom: undefined,
        feed: undefined,
        live: false
      },
      managedCover: undefined,
      firstPublishedAt: '2026-12-24T10:20:00Z',
      publishedAt: '2026-12-24T10:20:00Z',
      updatedAt: '2026-12-24T10:20:00Z',
      intro: '读碑先辨拓。善拓纤毫毕现而神气内敛，劣拓墨晕漫漶则易误导笔法。',
      sections: [],
      citations: [],
      document: buildRubbingCraftNewsDocument(),
      resolvedReferences: {}
    }
  ];
}

function detailToArticleSummary(a: ArticleDetail): ArticleSummary {
  return {
    id: a.id,
    presentation: a.presentation,
    title: a.title,
    subtitle: a.subtitle,
    summary: a.summary,
    section: a.section,
    issue: a.issue,
    byline: a.byline,
    cover: a.cover,
    managedCover: a.managedCover,
    firstPublishedAt: a.firstPublishedAt,
    publishedAt: a.publishedAt,
    updatedAt: a.updatedAt
  };
}

export function buildInitialQaCollections(articles: ReadonlyArray<ArticleDetail>): ArticleCollectionDetail[] {
  const shimenCat = buildQaCatalogDetail('qa-synthetic-shimen', true);
  const caocuanCat = buildQaCatalogDetail('qa-synthetic-caocuan', true);
  const liqiCat = buildQaCatalogDetail('qa-synthetic-liqi', true);
  const lantingCat = buildQaCatalogDetail('qa-synthetic-lanting', true);
  const jcgCat = buildQaCatalogDetail('qa-synthetic-jiuchenggong', true);
  const yanCat = buildQaCatalogDetail('qa-synthetic-yanqinli', true);
  const zmlCat = buildQaCatalogDetail('qa-synthetic-zhangmenglong', true);

  const out: ArticleCollectionDetail[] = [];
  if (shimenCat !== undefined && caocuanCat !== undefined && liqiCat !== undefined && articles.length >= 2) {
    const m0: ArticleCollectionMember = { kind: 'article', position: 0, article: detailToArticleSummary(articles[0]) };
    const m1: ArticleCollectionMember = { kind: 'catalog', position: 1, record: detailToCatalogSummary(shimenCat) };
    const m2: ArticleCollectionMember = { kind: 'catalog', position: 2, record: detailToCatalogSummary(liqiCat) };
    const m3: ArticleCollectionMember = { kind: 'catalog', position: 3, record: detailToCatalogSummary(caocuanCat) };
    const members: ArticleCollectionMember[] = [m0, m1, m2, m3];
    out.push({
      id: 'qa-synthetic-col-han',
      title: '汉隶名碑三品：摩崖奇肆与庙堂法度',
      subtitle: '石门颂 · 礼器碑 · 曹全碑 参读合辑',
      summary: '汇集东汉摩崖与庙堂碑刻三大巅峰之作及专论考据，对照体察野逸、瘦劲与秀润三种汉隶审美范式。',
      category: '汉碑专题',
      issue: '第一辑',
      cover: {
        id: 'qa-m-col-han',
        src: '',
        alt: '汉碑三品专题封面',
        width: 1200,
        height: 675,
        placeholderColor: '#252320',
        renditions: [],
        zoom: undefined,
        feed: undefined,
        live: false
      },
      memberTotal: 4,
      firstPublishedAt: '2026-12-20T09:00:00Z',
      publishedAt: '2026-12-20T09:00:00Z',
      updatedAt: '2026-12-23T09:00:00Z',
      members
    });
  }
  if (lantingCat !== undefined && jcgCat !== undefined && yanCat !== undefined && articles.length >= 3) {
    const m0: ArticleCollectionMember = { kind: 'article', position: 0, article: detailToArticleSummary(articles[2]) };
    const m1: ArticleCollectionMember = { kind: 'catalog', position: 1, record: detailToCatalogSummary(lantingCat) };
    const m2: ArticleCollectionMember = { kind: 'catalog', position: 2, record: detailToCatalogSummary(jcgCat) };
    const m3: ArticleCollectionMember = { kind: 'catalog', position: 3, record: detailToCatalogSummary(yanCat) };
    const members: ArticleCollectionMember[] = [m0, m1, m2, m3];
    out.push({
      id: 'qa-synthetic-col-jintang',
      title: '晋韵唐法：行书流觞与楷则森严',
      subtitle: '兰亭神龙本 · 九成宫 · 颜勤礼碑',
      summary: '由东晋兰亭墨影至初唐欧楷、盛唐颜楷，串联中国书法史上最核心的笔法坐标。',
      category: '晋唐法书',
      issue: '第二辑',
      cover: {
        id: 'qa-m-col-jintang',
        src: '',
        alt: '晋唐法书专题封面',
        width: 1200,
        height: 675,
        placeholderColor: '#DCD4C3',
        renditions: [],
        zoom: undefined,
        feed: undefined,
        live: false
      },
      memberTotal: 4,
      firstPublishedAt: '2026-12-22T12:00:00Z',
      publishedAt: '2026-12-22T12:00:00Z',
      updatedAt: '2026-12-24T12:00:00Z',
      members
    });
  }
  if (zmlCat !== undefined && articles.length >= 4) {
    const m0: ArticleCollectionMember = { kind: 'article', position: 0, article: detailToArticleSummary(articles[1]) };
    const m1: ArticleCollectionMember = { kind: 'article', position: 1, article: detailToArticleSummary(articles[3]) };
    const m2: ArticleCollectionMember = { kind: 'catalog', position: 2, record: detailToCatalogSummary(zmlCat) };
    const members: ArticleCollectionMember[] = [m0, m1, m2];
    out.push({
      id: 'qa-synthetic-col-rubbing',
      title: '金石善拓与碑学日课指南',
      subtitle: '传拓工艺、字口辨识与北碑方笔导读',
      summary: '面向日常读碑与访碑爱好者，结合传拓工艺导读与北魏《张猛龙碑》乌金善拓展开实证研习。',
      category: '传拓访碑',
      issue: '第三辑',
      cover: {
        id: 'qa-m-col-rubbing',
        src: '',
        alt: '传拓访碑专题封面',
        width: 1200,
        height: 675,
        placeholderColor: '#1E1D1B',
        renditions: [],
        zoom: undefined,
        feed: undefined,
        live: false
      },
      memberTotal: 3,
      firstPublishedAt: '2026-12-24T14:00:00Z',
      publishedAt: '2026-12-24T14:00:00Z',
      updatedAt: '2026-12-25T10:00:00Z',
      members
    });
  }
  return out;
}

export function buildInitialQaThreads(): ThreadSummary[] {
  return [
    {
      id: 'qa-synthetic-thread-hanli',
      title: '汉隶日课：〈石门颂〉与〈曹全碑〉的一放一收如何兼修？',
      description: '石门奇肆散朗如摩崖云水，曹全清秀圆润如春花舒展。欢迎晒出近期临帖习作，交流长锋与硬毫在汉隶转换中的心得。',
      heat: 96,
      postCount: 2,
      status: 'open',
      tags: ['汉隶', '石门颂', '曹全碑', '日课'],
      createdAt: '2026-12-19T10:00:00Z',
      latestActivityAt: '2026-12-25T18:20:00Z',
      unread: true
    },
    {
      id: 'qa-synthetic-thread-lanting',
      title: '重读神龙兰亭：行书牵丝映带中的「实笔」与「虚锋」',
      description: '很多初学行书者易将牵丝写得浮滑无力。大家临写神龙本时如何处理空中提按与下一字起笔的衔接？',
      heat: 88,
      postCount: 1,
      status: 'open',
      tags: ['兰亭序', '行书', '二王'],
      createdAt: '2026-12-21T09:30:00Z',
      latestActivityAt: '2026-12-25T15:10:00Z',
      unread: true
    },
    {
      id: 'qa-synthetic-thread-song',
      title: '宋人尚意：临写〈寒食帖〉如何避免习气与重心失衡？',
      description: '东坡字形左舒右敛、大小错落悬殊。欢迎分享节临或通临作品，共同探讨宋人手卷章法。',
      heat: 74,
      postCount: 1,
      status: 'open',
      tags: ['苏轼', '寒食帖', '宋人行书'],
      createdAt: '2026-12-23T13:00:00Z',
      latestActivityAt: '2026-12-24T20:00:00Z',
      unread: false
    },
    {
      id: 'qa-synthetic-thread-rubbing-archive',
      title: '早期善拓辨识：字口石花与后世填墨痕迹讨论专帖',
      description: '本话题已整理归档为编辑部《乌金拓与蝉翼拓》导读文章，保留历史讨论供书友查阅。',
      heat: 52,
      postCount: 1,
      status: 'closed',
      tags: ['善拓', '金石鉴定'],
      createdAt: '2026-12-10T08:00:00Z',
      latestActivityAt: '2026-12-18T12:00:00Z',
      unread: false
    }
  ];
}

export function buildInitialQaDiscussions(): Map<string, DiscussionComment[]> {
  const map = new Map<string, DiscussionComment[]>();

  map.set('catalog:qa-synthetic-shimen', [
    {
      id: 'qa-synthetic-cmt-shimen-1',
      author: { id: QA_USER_GU_ID, displayName: '顾砚秋', studioName: '观碑阁', deleted: false },
      text: '甲辰秋重访汉中博物馆，细观原石第十行「高祖受命」之「命」字，长竖并非悬空虚甩，而是贴石徐行至末锋自然收束，拓本上看尤为苍浑。',
      createdAt: '2026-12-22T14:15:00Z',
      deleted: false,
      liked: true,
      likeCount: 24,
      replyTotal: 2,
      replyPageTotal: 1,
      target: { type: 'catalog', id: 'qa-synthetic-shimen' },
      replyTo: undefined,
      images: [],
      replies: [
        {
          id: 'qa-synthetic-cmt-shimen-1-r1',
          author: { id: QA_USER_SHEN_ID, displayName: '沈墨卿', studioName: '清风斋', deleted: false },
          text: '顾兄所言极是！前日以长锋兼毫对临此字，唯中段略加涩进方不致飘滑。',
          createdAt: '2026-12-22T15:02:00Z',
          deleted: false,
          liked: false,
          likeCount: 7,
          replyTo: { id: QA_USER_GU_ID, displayName: '顾砚秋', studioName: '观碑阁', deleted: false },
          images: []
        },
        {
          id: 'qa-synthetic-cmt-shimen-1-r2',
          author: { id: QA_USER_ZHOU_ID, displayName: '周伯山', studioName: '石门山房', deleted: false },
          text: '褒谷摩崖湿度大，原石壁面微有凹凸，此亦形成屋漏痕之天然条件。',
          createdAt: '2026-12-23T09:40:00Z',
          deleted: false,
          liked: false,
          likeCount: 5,
          replyTo: { id: QA_USER_GU_ID, displayName: '顾砚秋', studioName: '观碑阁', deleted: false },
          images: []
        }
      ]
    },
    {
      id: 'qa-synthetic-cmt-shimen-2',
      author: { id: QA_USER_LIN_ID, displayName: '林栖云', studioName: '松雪堂', deleted: false },
      text: '《石门颂》与《西狭颂》对看，一散朗奇逸，一方整雄阔，汉摩崖气象真非后世馆阁所能梦见。',
      createdAt: '2026-12-24T19:20:00Z',
      deleted: false,
      liked: false,
      likeCount: 15,
      replyTotal: 0,
      replyPageTotal: 1,
      target: { type: 'catalog', id: 'qa-synthetic-shimen' },
      replyTo: undefined,
      images: [],
      replies: []
    },
    {
      id: 'qa-synthetic-cmt-shimen-3',
      author: { id: QA_USER_SHEN_ID, displayName: '沈墨卿', studioName: '清风斋', deleted: false },
      text: '丙午冬夜展卷再读「惟坤灵定位，川泽股躬」八字，篆意盎然，谨志数语于卷尾。',
      createdAt: '2026-12-25T21:10:00Z',
      deleted: false,
      liked: false,
      likeCount: 9,
      replyTotal: 0,
      replyPageTotal: 1,
      target: { type: 'catalog', id: 'qa-synthetic-shimen' },
      replyTo: undefined,
      images: [],
      replies: []
    }
  ]);

  map.set('catalog:qa-synthetic-lanting', [
    {
      id: 'qa-synthetic-cmt-lanting-1',
      author: { id: QA_USER_LIN_ID, displayName: '林栖云', studioName: '松雪堂', deleted: false },
      text: '神龙本「崇山峻岭」四字由轻入重，「惠风和畅」复归冲和，通篇气息起伏宛如清流激湍。',
      createdAt: '2026-12-23T17:30:00Z',
      deleted: false,
      liked: true,
      likeCount: 31,
      replyTotal: 1,
      replyPageTotal: 1,
      target: { type: 'catalog', id: 'qa-synthetic-lanting' },
      replyTo: undefined,
      images: [],
      replies: [
        {
          id: 'qa-synthetic-cmt-lanting-1-r1',
          author: { id: QA_USER_GU_ID, displayName: '顾砚秋', studioName: '观碑阁', deleted: false },
          text: '与定武石刻本参看，更觉墨迹双钩毫芒转折之妙。',
          createdAt: '2026-12-23T18:12:00Z',
          deleted: false,
          liked: false,
          likeCount: 6,
          replyTo: { id: QA_USER_LIN_ID, displayName: '林栖云', studioName: '松雪堂', deleted: false },
          images: []
        }
      ]
    }
  ]);

  map.set('work:qa-synthetic-work-shimen-copy', [
    {
      id: 'qa-synthetic-cmt-w1',
      author: { id: QA_USER_GU_ID, displayName: '顾砚秋', studioName: '观碑阁', deleted: false },
      text: '墨卿兄此屏深得石门圆劲涩势，「惟」「泽」二字起笔尤为自然，毫无做作火气！',
      createdAt: '2026-12-24T11:05:00Z',
      deleted: false,
      liked: true,
      likeCount: 11,
      replyTotal: 0,
      replyPageTotal: 1,
      target: { type: 'work', id: 'qa-synthetic-work-shimen-copy' },
      replyTo: undefined,
      images: [],
      replies: []
    }
  ]);

  map.set('article:qa-synthetic-art-shimen', [
    {
      id: 'qa-synthetic-cmt-a1',
      author: { id: QA_USER_LIN_ID, displayName: '林栖云', studioName: '松雪堂', deleted: false },
      text: '文中总结的「起笔藏锋圆蓄、波磔不作燕尾圭角」切中初学《石门颂》之肯綮，受教良多。',
      createdAt: '2026-12-24T20:40:00Z',
      deleted: false,
      liked: false,
      likeCount: 14,
      replyTotal: 0,
      replyPageTotal: 1,
      target: { type: 'article', id: 'qa-synthetic-art-shimen' },
      replyTo: undefined,
      images: [],
      replies: []
    }
  ]);

  return map;
}

export function buildInitialQaNotifications(): NotificationItem[] {
  return [
    {
      id: 'qa-synthetic-notif-1',
      reason: 'comment',
      available: true,
      target: { type: 'work', id: 'qa-synthetic-work-shimen-copy' },
      commentId: 'qa-synthetic-cmt-w1',
      actors: [{ id: QA_USER_GU_ID, handle: 'gu_yanqiu', displayName: '顾砚秋', studioName: '观碑阁' }],
      actorCount: 1,
      text: '墨卿兄此屏深得石门圆劲涩势，「惟」「泽」二字起笔尤为自然！',
      createdAt: '2026-12-25T18:10:00Z',
      unread: true,
      observation: 'obs_20261225_04'
    },
    {
      id: 'qa-synthetic-notif-2',
      reason: 'mention',
      available: true,
      target: { type: 'catalog', id: 'qa-synthetic-shimen' },
      commentId: 'qa-synthetic-cmt-shimen-1',
      actors: [{ id: QA_USER_ZHOU_ID, handle: 'zhou_boshan', displayName: '周伯山', studioName: '石门山房' }],
      actorCount: 1,
      text: '@shen_moqing 褒谷摩崖原石壁面微有凹凸，正合屋漏痕之趣。',
      createdAt: '2026-12-25T14:30:00Z',
      unread: true,
      observation: 'obs_20261225_03'
    },
    {
      id: 'qa-synthetic-notif-3',
      reason: 'like',
      available: true,
      target: { type: 'work', id: 'qa-synthetic-work-lanting-note' },
      commentId: undefined,
      actors: [
        { id: QA_USER_LIN_ID, handle: 'lin_qiyun', displayName: '林栖云', studioName: '松雪堂' },
        { id: QA_USER_GU_ID, handle: 'gu_yanqiu', displayName: '顾砚秋', studioName: '观碑阁' }
      ],
      actorCount: 2,
      text: '喜欢了你的作品《春夜读神龙兰亭笔法札记》',
      createdAt: '2026-12-24T22:15:00Z',
      unread: false,
      observation: 'obs_20261224_02'
    },
    {
      id: 'qa-synthetic-notif-4',
      reason: 'reply',
      available: true,
      target: { type: 'article', id: 'qa-synthetic-art-shimen' },
      commentId: 'qa-synthetic-cmt-a1',
      actors: [{ id: QA_USER_LIN_ID, handle: 'lin_qiyun', displayName: '林栖云', studioName: '松雪堂' }],
      actorCount: 1,
      text: '在专题文章《褒斜道石门摩崖的凿刻肌理与汉隶笔势研究》下题跋互动',
      createdAt: '2026-12-24T20:40:00Z',
      unread: false,
      observation: 'obs_20261224_01'
    }
  ];
}

export interface QaStoredConversation {
  conversation: DirectConversation;
  messages: DirectMessageItem[];
}

export function buildInitialQaConversations(): QaStoredConversation[] {
  return [
    {
      conversation: {
        id: 'qa-synthetic-conv-gu',
        state: 'active',
        canSend: true,
        sendRefusal: undefined,
        hidden: false,
        muted: false,
        readSequence: 2,
        unreadCount: 1,
        createdAt: '2026-12-20T10:00:00Z',
        participant: {
          id: QA_USER_GU_ID,
          displayName: '顾砚秋',
          studioName: '观碑阁',
          available: true
        },
        lastMessage: {
          senderId: QA_USER_GU_ID,
          sequence: 3,
          text: '下月若来西安碑林看《曹全》《颜勤礼》原石，提前告知，我备好旧拓册页同赏。',
          removed: false,
          createdAt: '2026-12-25T19:05:00Z'
        }
      },
      messages: [
        {
          id: 'qa-dm-gu-1',
          conversationId: 'qa-synthetic-conv-gu',
          senderId: QA_USER_GU_ID,
          sequence: 1,
          text: '墨卿兄，刚拜读你临的《石门颂》四条屏，用墨枯润相生，可是用的宿墨加焦茶生宣？',
          removed: false,
          createdAt: '2026-12-24T19:40:00Z'
        },
        {
          id: 'qa-dm-gu-2',
          conversationId: 'qa-synthetic-conv-gu',
          senderId: QA_USER_SHEN_ID,
          sequence: 2,
          text: '正是三年陈油烟墨兑少许宿墨，纸用泾县净皮半生熟，行笔慢处能留住摩崖沙石质感。',
          removed: false,
          createdAt: '2026-12-24T19:48:00Z'
        },
        {
          id: 'qa-dm-gu-3',
          conversationId: 'qa-synthetic-conv-gu',
          senderId: QA_USER_GU_ID,
          sequence: 3,
          text: '下月若来西安碑林看《曹全》《颜勤礼》原石，提前告知，我备好旧拓册页同赏。',
          removed: false,
          createdAt: '2026-12-25T19:05:00Z'
        }
      ]
    },
    {
      conversation: {
        id: 'qa-synthetic-conv-lin',
        state: 'active',
        canSend: true,
        sendRefusal: undefined,
        hidden: false,
        muted: false,
        readSequence: 2,
        unreadCount: 0,
        createdAt: '2026-12-21T14:00:00Z',
        participant: {
          id: QA_USER_LIN_ID,
          displayName: '林栖云',
          studioName: '松雪堂',
          available: true
        },
        lastMessage: {
          senderId: QA_USER_SHEN_ID,
          sequence: 2,
          text: '紫毫弹性极佳，写神龙兰亭游丝处最宜检验指腕虚灵。',
          removed: false,
          createdAt: '2026-12-23T21:15:00Z'
        }
      },
      messages: [
        {
          id: 'qa-dm-lin-1',
          conversationId: 'qa-synthetic-conv-lin',
          senderId: QA_USER_LIN_ID,
          sequence: 1,
          text: '新制了湖州纯紫毫两支，改日寄一支请清风斋试写《兰亭》。',
          removed: false,
          createdAt: '2026-12-23T20:50:00Z'
        },
        {
          id: 'qa-dm-lin-2',
          conversationId: 'qa-synthetic-conv-lin',
          senderId: QA_USER_SHEN_ID,
          sequence: 2,
          text: '紫毫弹性极佳，写神龙兰亭游丝处最宜检验指腕虚灵。',
          removed: false,
          createdAt: '2026-12-23T21:15:00Z'
        }
      ]
    },
    {
      conversation: {
        id: 'qa-synthetic-conv-zhou',
        state: 'requested',
        canSend: true,
        sendRefusal: undefined,
        hidden: false,
        muted: false,
        readSequence: 0,
        unreadCount: 1,
        createdAt: '2026-12-25T11:20:00Z',
        participant: {
          id: QA_USER_ZHOU_ID,
          displayName: '周伯山',
          studioName: '石门山房',
          available: true
        },
        lastMessage: {
          senderId: QA_USER_ZHOU_ID,
          sequence: 1,
          text: '沈先生好，在下刚从广元千佛崖访碑归来，欲请教两处北魏题记释读。',
          removed: false,
          createdAt: '2026-12-25T11:20:00Z'
        }
      },
      messages: [
        {
          id: 'qa-dm-zhou-1',
          conversationId: 'qa-synthetic-conv-zhou',
          senderId: QA_USER_ZHOU_ID,
          sequence: 1,
          text: '沈先生好，在下刚从广元千佛崖访碑归来，欲请教两处北魏题记释读。',
          removed: false,
          createdAt: '2026-12-25T11:20:00Z'
        }
      ]
    }
  ];
}

export function buildInitialQaReadyMedia(): PublishingMediaItem[] {
  return [
    {
      id: 'qa-m-ready-1',
      kind: 'static',
      qualityMode: 'standard',
      state: 'ready',
      failureCode: null,
      components: [{ id: 'qa-comp-1', role: 'still', state: 'verified', byteSize: 245760, receivedBytes: 245760 }],
      presentation: { width: 1080, height: 1350, durationMs: undefined, hasAudio: false },
      media: { thumbSrc: '', displaySrc: '', fullSrc: '', motionSrc: undefined }
    },
    {
      id: 'qa-m-ready-2',
      kind: 'static',
      qualityMode: 'standard',
      state: 'ready',
      failureCode: null,
      components: [{ id: 'qa-comp-2', role: 'still', state: 'verified', byteSize: 312400, receivedBytes: 312400 }],
      presentation: { width: 1200, height: 900, durationMs: undefined, hasAudio: false },
      media: { thumbSrc: '', displaySrc: '', fullSrc: '', motionSrc: undefined }
    },
    {
      id: 'qa-m-ready-stele-1',
      kind: 'static',
      qualityMode: 'original',
      state: 'ready',
      failureCode: null,
      components: [{ id: 'qa-comp-3', role: 'still', state: 'verified', byteSize: 524288, receivedBytes: 524288 }],
      presentation: { width: 960, height: 1240, durationMs: undefined, hasAudio: false },
      media: { thumbSrc: '', displaySrc: '', fullSrc: '', motionSrc: undefined }
    },
    {
      id: 'qa-m-lanting-1',
      kind: 'static',
      qualityMode: 'standard',
      state: 'ready',
      failureCode: null,
      components: [{ id: 'qa-comp-4', role: 'still', state: 'verified', byteSize: 286000, receivedBytes: 286000 }],
      presentation: { width: 1400, height: 920, durationMs: undefined, hasAudio: false },
      media: { thumbSrc: '', displaySrc: '', fullSrc: '', motionSrc: undefined }
    }
  ];
}

export function buildInitialQaPublishingDrafts(readyMedia: ReadonlyArray<PublishingMediaItem>): PublishingDraft[] {
  const m1 = readyMedia[0];
  const m2 = readyMedia[1];
  return [
    {
      id: 'qa-synthetic-draft-1',
      kind: 'new',
      workId: null,
      baseRevisionId: null,
      revision: 3,
      content: {
        mentions: [],
        title: '临〈颜勤礼碑〉日课二帧',
        body: '以羊毫大楷悬腕写鲁公晚年碑版，体会「屋漏痕」与篆籀藏锋之浑厚气局。',
        authorship: {
          kind: 'copy_practice',
          originalAuthor: '颜真卿',
          referenceTitle: '颜勤礼碑',
          sourceNote: '西安碑林初拓影本对临'
        },
        visibility: 'public',
        items: [
          {
            key: 'item_qa_1',
            itemId: m1.id,
            kind: 'static',
            qualityMode: 'standard',
            edit: { rotation: 0, crop: null, feed: { fit: 'contain' } },
            pendingLabel: undefined,
            origin: undefined
          },
          {
            key: 'item_qa_2',
            itemId: m2.id,
            kind: 'static',
            qualityMode: 'standard',
            edit: { rotation: 0, crop: null, feed: { fit: 'contain' } },
            pendingLabel: undefined,
            origin: undefined
          }
        ],
        coverKey: 'item_qa_1',
        coverCrop: null,
        timelineEntryId: 'qa-synthetic-tl-yan'
      },
      mediaItems: [m1, m2],
      conflict: null,
      deviceClass: 'phone',
      createdAt: '2026-12-24T20:00:00Z',
      updatedAt: '2026-12-25T21:30:00Z'
    }
  ];
}

export function buildInitialQaPublishingSnapshots(): PublishingSnapshot[] {
  return [
    {
      id: 'qa-synthetic-snap-2',
      kind: 'saved',
      draftId: 'qa-synthetic-draft-1',
      workId: null,
      sourceRevision: 2,
      pinned: true,
      createdAt: '2026-12-25T20:15:00Z',
      content: {
        mentions: [],
        title: '临〈颜勤礼碑〉日课二帧（修订稿）',
        body: '以羊毫大楷悬腕写鲁公晚年碑版，补充第二帧局部特写。',
        authorship: {
          kind: 'copy_practice',
          originalAuthor: '颜真卿',
          referenceTitle: '颜勤礼碑',
          sourceNote: undefined
        },
        visibility: 'public',
        items: [
          {
            key: 'item_qa_1',
            itemId: 'qa-m-ready-1',
            kind: 'static',
            qualityMode: 'standard',
            edit: { rotation: 0, crop: null, feed: { fit: 'contain' } },
            pendingLabel: undefined,
            origin: undefined
          }
        ],
        coverKey: 'item_qa_1',
        coverCrop: null,
        timelineEntryId: 'qa-synthetic-tl-yan'
      }
    },
    {
      id: 'qa-synthetic-snap-1',
      kind: 'saved',
      draftId: 'qa-synthetic-draft-1',
      workId: null,
      sourceRevision: 1,
      pinned: false,
      createdAt: '2026-12-24T20:00:00Z',
      content: {
        mentions: [],
        title: '颜楷初稿',
        body: '初临第一帧记录。',
        authorship: null,
        visibility: 'public',
        items: [
          {
            key: 'item_qa_1',
            itemId: 'qa-m-ready-1',
            kind: 'static',
            qualityMode: 'standard',
            edit: { rotation: 0, crop: null, feed: { fit: 'contain' } },
            pendingLabel: undefined,
            origin: undefined
          }
        ],
        coverKey: 'item_qa_1',
        coverCrop: null,
        timelineEntryId: undefined
      }
    }
  ];
}

export function buildInitialQaArticleDrafts(): ArticleDraft[] {
  return [
    {
      id: 'qa-synthetic-adraft-1',
      ownerId: QA_USER_SHEN_ID,
      version: 2,
      title: '北魏〈张猛龙碑〉方笔结体与中宫收紧刍议',
      coverRefId: 'ref_cover_zml',
      status: 'draft',
      publicVersion: null,
      updatedAt: '2026-12-25T20:45:00Z',
      fingerprint: 'qa-fp-adraft-1-v2',
      document: {
        format: 'blocknote',
        version: 1,
        references: {
          'ref_cover_zml': { type: 'managed', itemId: 'qa-m-ready-stele-1' }
        },
        galleries: {},
        blocks: [
          {
            id: 'ad_h1',
            type: 'heading',
            props: { level: 2 },
            content: [{ type: 'text', text: '一、刀笔相生：方折起笔与圭角神采', styles: { bold: true } }],
            children: []
          },
          {
            id: 'ad_p1',
            type: 'paragraph',
            props: {},
            content: [
              { type: 'text', text: '《张猛龙碑》立于北魏正光三年，其笔画起收多作切刀方折，而行笔中段骨肉停匀，绝无剑拔弩张之犷悍气。', styles: {} }
            ],
            children: []
          },
          {
            id: 'ad_img1',
            type: 'managedImage',
            props: {
              refId: 'ref_cover_zml',
              displayWidth: 0.9,
              caption: '曲阜孔庙藏《张猛龙碑》乌金精拓局部'
            },
            content: undefined,
            children: []
          },
          {
            id: 'ad_ref1',
            type: 'catalogReference',
            props: { catalogId: 'qa-synthetic-zhangmenglong' },
            content: undefined,
            children: []
          }
        ]
      }
    }
  ];
}

export function buildInitialQaAgentGrants(): ArticleAuthoringGrant[] {
  return [
    {
      id: 'qa-synthetic-grant-1',
      ownerId: QA_USER_SHEN_ID,
      clientId: 'artvenn-epigraphy-assistant-dev',
      environment: 'development',
      issuer: 'http://127.0.0.1:3001',
      resource: 'http://127.0.0.1:3001/v1/community/article-authoring',
      scopes: ['artvenn:article:draft', 'artvenn:article:publish'],
      generation: 1,
      status: 'authorized',
      consentedAt: '2026-12-23T10:00:00Z',
      revokedAt: null
    }
  ];
}

export function buildInitialQaReportingInbox(): ReportingInboxItem[] {
  return [
    {
      id: 'qa-synthetic-rinbox-1',
      caseId: 'qa-synthetic-rcase-1',
      kind: 'result',
      text: '你提交的关于「盗用他人碑帖校勘长图」的举报已完成核查，涉事内容已隐藏处理。',
      createdAt: '2026-12-24T16:00:00Z',
      readAt: undefined
    },
    {
      id: 'qa-synthetic-rinbox-2',
      caseId: 'qa-synthetic-rcase-2',
      kind: 'notice',
      text: '举报工单 #qa-synthetic-rcase-2 已受理，社区管理团队将在核对拓本出处后反馈进展。',
      createdAt: '2026-12-25T10:30:00Z',
      readAt: '2026-12-25T11:00:00Z'
    }
  ];
}

export function buildInitialQaReportCases(): ReportCase[] {
  return [
    {
      id: 'qa-synthetic-rcase-2',
      kind: 'standard',
      status: 'reviewing',
      reason: 'spam_scam',
      description: '评论区出现与碑帖考据无关的商业刷屏广告信息。',
      target: { type: 'comment', id: 'qa-synthetic-cmt-spam-sample' },
      canonicalPath: '/catalog/qa-synthetic-shimen',
      urgent: false,
      version: 1,
      createdAt: '2026-12-25T10:25:00Z',
      updatedAt: '2026-12-25T10:30:00Z',
      evidence: [],
      messages: [
        {
          id: 'qa-rmsg-2',
          kind: 'notice',
          text: '工单已进入人工复核队列，你可随时补充说明或上传截图凭证。',
          createdAt: '2026-12-25T10:30:00Z'
        }
      ],
      decision: undefined,
      appeal: undefined
    },
    {
      id: 'qa-synthetic-rcase-1',
      kind: 'rights_notice',
      status: 'resolved',
      reason: 'copyright',
      description: '未经授权搬运《关中访碑记》高清实拍校勘图集且抹除水印。',
      target: { type: 'work', id: 'qa-synthetic-work-infringing-sample' },
      canonicalPath: '/?workId=qa-synthetic-work-infringing-sample#detail',
      urgent: false,
      version: 2,
      createdAt: '2026-12-23T09:00:00Z',
      updatedAt: '2026-12-24T16:00:00Z',
      evidence: [
        {
          id: 'qa-rev-1',
          fileName: 'original-rubbing-proof.png',
          mimeType: 'image/png',
          size: 184320,
          sensitive: false,
          downloadPath: '/v1/community/reports/qa-synthetic-rcase-1/evidence/qa-rev-1',
          createdAt: '2026-12-23T09:05:00Z'
        }
      ],
      messages: [
        {
          id: 'qa-rmsg-1',
          kind: 'result',
          text: '经核对原图拍摄时间与校勘底稿，已支持权利通知并下架侵权内容。',
          createdAt: '2026-12-24T16:00:00Z'
        }
      ],
      decision: {
        id: 'qa-rdec-resolved-1',
        action: 'hide',
        reason: '核实构成未授权转载他人原创碑帖实拍图集。',
        createdAt: '2026-12-24T16:00:00Z',
        reversedAt: undefined,
        reviewReason: undefined
      },
      appeal: undefined
    }
  ];
}

export function buildInitialQaDecisions(): ReportingDecisionCase[] {
  return [
    {
      caseId: 'qa-synthetic-dcase-1',
      kind: 'moderation',
      target: { type: 'comment', id: 'qa-synthetic-cmt-appeal-sample' },
      canonicalPath: '/catalog/qa-synthetic-caocuan',
      decision: {
        id: 'qa-synthetic-decision-1',
        action: 'warn',
        reason: '系统自动识别题跋中包含疑似外链导流字样（合成申诉演练样例，可点击下方按钮测试申诉提交）。',
        createdAt: '2026-12-24T12:00:00Z',
        reversedAt: undefined,
        reviewReason: undefined
      },
      appeal: undefined,
      evidence: [],
      messages: [
        {
          id: 'qa-dmsg-1',
          kind: 'notice',
          text: '如系引用学术文献出处误判，可在有效期内提交一次复核申诉。',
          createdAt: '2026-12-24T12:00:00Z'
        }
      ]
    }
  ];
}
