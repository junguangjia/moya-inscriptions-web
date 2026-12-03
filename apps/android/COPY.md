# Android copy ledger

Every product string in the Android client is the Web's zh-Hans copy, copied
verbatim with its punctuation; `app/src/main/res/values/strings.xml` names the
Web source file of each group (D20). This ledger lists the strings the Web does
not have, or uses in a different place, for Owner review at acceptance.

## Android-only strings approved in r5 (ruling 4)

| String                             | Location                                                       | Reason                                                                  |
| ---------------------------------- | -------------------------------------------------------------- | ----------------------------------------------------------------------- |
| 尚未开放                           | `interim_title`: 时间轴, 讨论 panels, 用户 body                | Interim state for surfaces of later increments (ruling 1).              |
| 这部分内容将在后续版本中提供。     | `interim_text`: same surfaces                                  | Interim state text (ruling 1).                                          |
| 由于艺 QA                          | `qa_launcher_label` (debug build only)                         | Development QA launcher entry (ruling 3).                               |
| 立即生效，保存在当前设备。         | `settings_display_help`: Settings › 外观                       | Replaces the Web's 立即生效，保存在当前浏览器。                         |

## Web strings used in a new place

| String                       | Location                                       | Web source and reason                                                                                         |
| ---------------------------- | ---------------------------------------------- | ------------------------------------------------------------------------------------------------------------- |
| 重试                         | Catalog Detail unavailable and unexpected-error states; work Detail unavailable state; author profile read failure | `discovery-feed.tsx`. The Web Detail has no retry; M33 and N05 require the failure state with its retry. The Web profile re-reads only on window focus, which an app does not have. |
| 第 n 张图像：{alt}           | Viewer counter's accessible name               | `catalog-viewer.tsx` dot label (desktop-only on the Web); the phone counter carries it for TalkBack.          |
| 上一张图像 / 下一张图像      | Viewer TalkBack custom actions                 | `catalog-viewer.tsx` edge buttons (desktop-only on the Web).                                                  |
| 暂无{category}书帖           | 书帖 墨迹 and 拓本 empty title in the QA harness | `calligraphy-category-screen.tsx` category message.                                                           |

## Development QA harness labels (debug build only)

The scenario switcher uses the Web harness's English labels
(`apps/web/features/qa/t02p-qa-harness.tsx`): QA Catalog scenario, QA Search
scenario, Visual, Small populated, Empty, Unavailable, Unexpected error, Search
default, Search open, Search typing, Search empty. The release variant contains
none of them.
