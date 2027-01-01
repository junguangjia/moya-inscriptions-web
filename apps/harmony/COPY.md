# HarmonyOS copy ledger

Every shared domain string in the HarmonyOS client preserves the repository's
canonical zh-Hans product copy and terminology (`发现`, `近闻`, `碑帖`,
`时间轴`, `我`, `题跋`, `释文`, `斋号`, `异说`, `隔 N 年`, `提出话题`,
`动态流`, `标准画质`, `原图画质`). HarmonyOS-only system, device, photo-edit,
and HDS interaction copy uses zh-Hans in the same restrained tone and is
recorded below for Owner review at acceptance (HD2, HD12).

## H0.5 foundation & bootstrap strings

| String | Location | Reason |
| --- | --- | --- |
| 立即生效，保存在当前设备。 | Settings › 外观 | Replaces Web browser wording (`当前浏览器`). |
| 收藏保存在此设备；登录后可合并到账户。清除应用数据可能移除本机收藏。 | 我 › 收藏 (guest) | Local device storage wording for HarmonyOS. |
| 最多同时登录 3 个账户（含当前账户）。账户只保存在这台设备上，其他设备不受影响。 | Settings › 切换账号 | Hardware-encrypted local device account store (`AssetStoreKit` + HUKS). |
| 由于艺 QA | Debug-only QA launcher | Development synthetic QA harness (excluded from release builds). |

## HarmonyOS-specific aesthetic & editing strings (H1–H6)

| String | Location | Reason |
| --- | --- | --- |
| 图 {n} / {total} | WorkPage centered jump menu (`bindMenu`) | 4-in-1 WorkPage media index selector (HD2). |
| 原图 / 素宣 / 清墨 / 乌金拓 / 蝉翼拓 / 朱拓 | `engines/photo-edit` Paper & Rubbing looks | Six restrained calligraphic paper and rubbing tone presets (HD8). |
| 透视矫正 / 垂直梯形 / 水平梯形 / 四角矫正 | `engines/photo-edit` Keystone panel | 4-point perspective correction for stele and calligraphy photography (HD8). |
| 手机预览 / 电脑预览 / 参考线 | Profile Cover Editor | Dual-viewport cover framing preview and safe-area guides (HM09). |
| 当前设备无法打开这张 HEIC 照片，请在相册中导出为 JPG 后再选择 | Avatar / Cover / Standard picker fallback | HarmonyOS device-worded decode message. |
| 正在保存头像，回到应用后会继续。 / 头像保存等待网络恢复，回到应用后会自动继续。 | In-place avatar status indicator | Resumable background avatar save feedback (no toast spam). |
| 主页背景已保存，重新打开主页后显示 | In-place cover status indicator | Shown if the refreshed profile cover does not render within 15 s. |
| 提出话题 / 参与话题 | `近闻 › 话题` primary actions | User-proposed threads and quick participation (HM12). |
| 发布后立即公开，不显示发起人，暂不能修改或撤回。 | Propose Thread footer | Canonical thread-proposal notice. |
| 收藏不产生通知 | Inbox › 赞和收藏 header | Clarifies notification semantics per Community V1. |

## H1 reading-loop & Stele-Wall strings

| String | Location | Reason |
| --- | --- | --- |
| 择所好 / 略过 / 按此偏好更新发现 | Discover in-feed interest card | On-device interest picker shown after card 6 when `>=4` options exist (HM04). |
| 已览尽此卷 / 再看一轮 | Discover queue end state | Restrained editorial end-of-queue affordance to start a new round (HM04). |
| 碑林 / 双列 / 字格筛选 / 应用筛选 | Catalog Stele-Wall & Word-Cell filter sheet | Switches between uncropped Stele-Wall rows and 2-column grid; single-page word-cell filter sheet (HM05). |
| 切横排 / 切竖排 | WorkPage transcription header | Toggles classical RTL vertical text engine and horizontal reading (HM06). |
| 已收藏到本机 / 已取消本机收藏 | WorkPage inline notice (guest) | In-place guest favorite feedback with zero toast spam (HD2). |
| 个性化发现推荐 / 清除偏好 | Settings › 发现推荐 | Device-local recommendation toggle and explicit preference reset (HM04). |
| 尚未开放 / 这部分内容将在后续版本中提供。 | Interim `近闻` & `时间轴` surfaces (H1) | Honest placeholder copy before H3/H5 feeds land. |

## H2 Auth, multi-account, profile & media editor strings

| String | Location | Reason |
| --- | --- | --- |
| 需重新登录 / 已退出当前账户 / 已退出所有账户 | Settings › 切换账号 & 账号安全 | Clear in-place multi-account and re-authentication state labels (HM07). |
| 当前处于内测阶段，需要登录后继续。 / 当前账号暂未开放访问。 | Closed-beta & restricted access gate | Honest access-gate copy matching `GET /v1/community/access` (HM07). |
| 更换头像 / 更换背景 / 移去背景 / 编辑资料 / 隐私设置 | Two-screen Profile & Settings | Restrained Profile owner action verbs (HM08, HM09). |
| 轻触照片旋转或缩放 · 调整完成后保存 / 已生成安全 PNG（512 × 512） | Avatar Editor (`feature-profile`) | Inline canvas & sanitized export feedback (HM09). |
| 1. 准备裁切图 / 2. 导出安全 PNG / 3. 上传原图 / 4. 更新主页背景 | Cover Editor 4-step receipt | Transparent upload & apply progress steps without modal alerts (HM09). |
| 此列表仅自己可见 | Public Profile private shelf | Honest visibility state when viewing another author's private shelf (HM08). |

## H3 Colophons, Threads, Messages, Moderation & Account Deletion strings

| String | Location | Reason |
| --- | --- | --- |
| 题跋 / 落款 / 题写一则 / 答 | Layout A 「界栏」 Vertical Colophon | Classical calligraphy-mode colophon labels; switches to `评论 / 发送 / 写评论 / 回复` in normal mode. |
| 确认删除此条题跋及其全部回复？删除后无法恢复。 | Colophon branch deletion bar | Explicit confirmation before calling `deleteOwnCommentBranch`. |
| 该条题跋已不可见或已被作者删除。 | Notification comment locator | Truthful unavailable message when `locateOwnDiscussion` returns 404. |
| 已发出私信请求，等待对方回复后可继续发送。 | 1:1 Direct Message gate | Canonical request-pending gate copy (`sendRefusal: request_pending`). |
| 当前处于受限账号申诉专用会话（仅限查看通知、处理决定与提交申诉，30 分钟有效）。 | Moderation Center (Appeal Session) | Clarifies strict 30-minute isolated `AppealCredential` scope. |
| 注销账号（第 {n} / 6 步） / 确认永久注销 | 6-Step Account Deletion sheet | Transparent multi-step confirmation preserving other held accounts and guest data. |

## Policy & rule documents (HD12)

Policy, terms, community rules, and privacy pages remain hosted Web documents
and open in the system browser on the configured Web origin.


## H4 Publishing Composer & PhotoEdit Studio

- Top-bar actions: `发布作品`, `编辑作品`, `草稿`, `发布`, `历史快照`, `落款用印`, `落款发布`, `再改改`, `核对发布状态`.
- Photo strip & quality controls: `选图`, `修图`, `标清`, `原图`, `封面`, `实况`, `实况 · 播`, `实况播放中 · 停`, `失败·重试`.
- PhotoEdit studio tabs & paper/rubbing looks: `裁剪`, `透视`, `光影`, `纸拓`, `呈现`; `原图`, `素宣`, `清墨`, `乌金拓`, `蝉翼拓`, `朱拓`; `完整留白（长卷推荐）`, `裁切充满画框`, `取景重心`.
- Authorship & visibility: `暂不声明`, `原创`, `临摹习作`, `资料分享`, `公开`, `仅自己`, `作者管理`, `转为公开`, `仅自己可见`, `永久删除此作品`, `确认永久删除`.
- Draft conflict & recovery: `草稿版本冲突`, `保留本机版本`, `采用云端版本`, `该草稿已在其他设备更新或存在未解决冲突，请重新打开核对后再删除。`.

## H5 22-Dynasty Timeline, Native News/Collections & 1024 px Deep-Zoom

- Timeline top bar & YearSheet: `历代碑帖总尺`, `按纪年或年号直达`, `公元前`, `公元`, `前往`, `诸代分目`, `纪年与朝代`, `续载全卷`, `今 · 续书未已`, `年代不详`.
- Timeline 9-degree mounted fan card deck: `查看馆藏档案`, `发布到此节点`, `节点帖子`, `← 上一条`, `下一条 →`, `继续加载`.
- Native News, Articles & Collections: `编辑部近闻`, `研究专论`, `专题汇编`, `引据碑帖`, `展阅档案 →`, `关联图片暂不可见`, `参考与征引`, `查看外部出处 ↗`, `文章题跋`, `文章评论`.
- WorkPage Deep-Zoom & Timeline badge: `高清瓦片 · {scale}×`, `收录于时间轴 · {title}`.

## H6 Pure-Native BlockNote v1 Article Editor & Isolated Agent OAuth

- Top bar & authoring lifecycle: `写专题`, `新草稿`, `草稿箱 ▾`, `保存`, `校验发布`, `确认公开发布`, `撤回公开发布`, `采用云端版本`, `已从本机硬件加密暂存恢复未提交草稿。`.
- Dual cover preview & 6-icon keyboard bar: `近闻封面`, `专论封面`, `选封面`, `去封面`, `标 / 标题`, `式 / 样式`, `列 / 列表`, `图 / 插图`, `帖 / 引据`, `撤 / 重`, `调整宽度与裁剪`, `专题草稿箱`.
- Isolated AI Agent OAuth & candidate approval: `AI 协作授权管理`, `已授权的写作协作连接`, `撤销此连接授权`, `协作客户端授权确认`, `批准授权`, `文章候选版本人工批准`, `批准该候选版本`, `安全回调完成中（隔离会话，关闭即清空）`, `已拦截非授信来源跳转，以保护账号安全。`.

## H7 Multi-Device Polish, Accessibility, Navigation History & Link Association

- Accessibility & motion toggles (Settings): `减弱动态效果`, `关闭非必要过渡动效，优先瞬时清晰切换。`, `高对比度界面`, `以不透明宣纸底面与加粗界线替代半透明毛玻璃。`, `当前断点：{bp}（{w} × {h} vp）· 字号缩放 {scale}× · 支持 artvenn:// 应用内直达`.
- Link association & browser fallback banner: `浏览器打开 ↗`, `已在应用内打开该链接；如在外部浏览器访问，请点按页面提示「在由于艺中打开」。`, `该链接非当前已关联站内页面，将在系统浏览器中安全打开。`.
