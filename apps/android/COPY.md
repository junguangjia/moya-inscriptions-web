# Android copy ledger

Every product string in the Android client is the Web's zh-Hans copy, copied
verbatim with its punctuation; `app/src/main/res/values/strings.xml` names the
Web source file of each group (D20). This ledger lists the strings the Web does
not have, or uses in a different place, for Owner review at acceptance.

## Android-only strings approved in r5 (ruling 4)

| String                             | Location                                                       | Reason                                                                  |
| ---------------------------------- | -------------------------------------------------------------- | ----------------------------------------------------------------------- |
| 尚未开放                           | `interim_title`: 时间轴, 讨论 panels                           | Interim state for surfaces of later increments (ruling 1). The 用户 body became the guest page in A2a. |
| 这部分内容将在后续版本中提供。     | `interim_text`: same surfaces                                  | Interim state text (ruling 1).                                          |
| 由于艺 QA                          | `qa_launcher_label` (debug build only)                         | Development QA launcher entry (ruling 3).                               |
| 立即生效，保存在当前设备。         | `settings_display_help`: Settings › 外观                       | Replaces the Web's 立即生效，保存在当前浏览器。                         |

## Android-only strings approved in r6 (ruling 7)

| String                                                                   | Location                                         | Reason                                                                                                                    |
| ------------------------------------------------------------------------ | ------------------------------------------------ | ------------------------------------------------------------------------------------------------------------------------- |
| 收藏保存在此设备；登录后可合并到账户。清除应用数据可能移除本机收藏。     | `user_favorites_note`: 用户 › 收藏, above the device favorites | Replaces the Web's 收藏保存在此浏览器；登录后可合并到账户。清除浏览器数据可能移除本机收藏。 (`profile-list.tsx`): the favorites live on the device, and clearing the app's data removes them. |

## Web strings used in a new place

| String                       | Location                                       | Web source and reason                                                                                         |
| ---------------------------- | ---------------------------------------------- | ------------------------------------------------------------------------------------------------------------- |
| 重试                         | Catalog Detail unavailable and unexpected-error states; work Detail unavailable state; author profile read failure | `discovery-feed.tsx`. The Web Detail has no retry; M33 and N05 require the failure state with its retry. The Web profile re-reads only on window focus, which an app does not have. |
| 第 n 张图像：{alt}           | Viewer counter's accessible name               | `catalog-viewer.tsx` dot label (desktop-only on the Web); the phone counter carries it for TalkBack.          |
| 上一张图像 / 下一张图像      | Viewer TalkBack custom actions                 | `catalog-viewer.tsx` edge buttons (desktop-only on the Web).                                                  |
| 暂无{category}书帖           | 书帖 墨迹 and 拓本 empty title in the QA harness | `calligraphy-category-screen.tsx` category message.                                                           |

## A2b: Web strings used in a new place (sign-in layer, slice 4)

| String | Location | Web source and reason |
| ------ | -------- | --------------------- |
| 这台设备最多同时登录 3 个账户。请先在“切换账号”中移除一个账户，再添加。 | `signin_error_account_limit`: the sign-in layer in add mode | `auth-flow.tsx` (the Web relay's `AUTH_ACCOUNT_LIMIT`). Natively the limit is checked on the device before the add-mode password sign-in, registration and sign-in/register challenge, and after a verify that would grant a fourth session (ruling 6). |
| 暂时无法确认这台设备上已登录的账户，请稍后重试。 | `signin_error_account_state_unavailable`: the sign-in layer in add mode, and any sign-in whose granted session could not be stored | `auth-flow.tsx` (the relay's `AUTH_ACCOUNT_STATE_UNAVAILABLE`). Natively also shown when the encrypted store cannot be written: the grant is signed out again and nothing is stored (ruling 1). |

The appeal link 账号受限？提出申诉 of the sign-in footer is absent until A3 (ruling 20).

## Development QA harness labels (debug build only)

The scenario switcher uses the Web harness's English labels
(`apps/web/features/qa/t02p-qa-harness.tsx`): QA Catalog scenario, QA Search
scenario, Visual, Small populated, Empty, Unavailable, Unexpected error, Search
default, Search open, Search typing, Search empty. A2b slice 4 adds Android-only
labels for the sign-in layer's QA entry: QA Sign-in, Sign in, Add account (the Web
harness has no sign-in scenario). The release variant contains none of them.
