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

## A2b: Android-only and new-place strings (session lifecycle, slice 5)

| String | Location | Source and reason |
| ------ | -------- | ----------------- |
| 当前账户已变化，请返回后再退出。 | `access_sign_out_mismatch`: the closed-beta `restricted` notice, after an asserted 退出登录 that names another account | Android-only, approved in r7 ruling 28 (replaces the Web's 当前账户已在其他页面切换，请刷新页面后再退出。). The Web notice sends no assertion; natively every sign-out is asserted (ruling 7), so a mismatch can occur here. |
| 登录 | `access_sign_in`: the closed-beta `sign_in_required` notice | `product-access-actions.tsx`. A2a showed the notice without it (A2a ruling 10); it now opens the sign-in layer over the notice (ruling 5). |
| 重试合并 | `merge_retry`: the feedback bar, only on 部分本机收藏尚未导入，可重试 and 本机收藏仍保留，可重试合并 | `author-context.tsx`, which shows it on any notice containing 重试 (ruling 11 narrows it). |
| 切换账号 | `settings_accounts`: the Settings child title where 添加账号 and 重新登录 return (ruling 4) | `profile-settings.tsx` page title; the page arrived with slice 6. |

## A2b: Android-only and new-place strings (Settings, slice 6)

| String | Location | Source and reason |
| ------ | -------- | ----------------- |
| 取消 / 确定 | `dialog_cancel`, `dialog_confirm`: the dialogs 更改尚未保存，放弃这些更改？ (closing Settings from the root) and 更改尚未保存，放弃这些更改并退出登录？ (账号与安全 › 退出登录) | Android-only, approved in r7 ruling 28: the buttons of the Web's `window.confirm` (ruling 18). |
| 最多同时登录 3 个账户（含当前账户）。账户只保存在这台设备上，其他设备不受影响。 | `accounts_help`: 切换账号, below 添加账号 | Android-only, approved in r7 ruling 28 (replaces the Web's …账户只保存在这台设备的浏览器中…). |
| {work}。切换后会回到首页：未保存的更改会丢失，上传会暂停，回到这个账户后可继续。 | `accounts_switch_work`: 切换账号's 还有未完成的内容 panel before 切换 | Android-only, approved in r7 ruling 28 (replaces …切换会重新载入页面…或从本机恢复。). |
| {work}。添加账号会先离开这个页面：未保存的更改会丢失，上传会暂停，回到这个账户后可继续。 | `accounts_add_work`: the panel before 添加账号 and 重新登录 | Android-only, approved in r7 ruling 28 (drops …或从本机恢复。). |
| 账户信息已变化，请重新验证。 | `security_reason_stale_version`: 账号与安全's factor flow after `AUTH_STALE_VERSION` | Android-only, approved in r7 ruling 28 (replaces 账户信息已变化，请刷新后再试。). |
| 当前账户已变化，请返回后再退出。 | `access_sign_out_mismatch`, now also 账号与安全 › 退出登录 after an assertion mismatch | Android-only, approved in r7 ruling 28 (replaces 当前账户已在其他页面切换，请刷新页面后再退出。). |
| 退出未能确认，请重试。 | `access_sign_out_failed` (账号与安全 › 退出登录) and `accounts_sign_out_unconfirmed` (退出所有账号 when the credential store cannot be read, so nothing was signed out) | `account-security.tsx` and `account-switcher.tsx`. Natively 退出所有账号 has no unusable relay answer; the store failure takes the Web's 退出未能确认 copy. |
| 已退出当前账号；另有 {n} 个账号未能确认退出：「{name}」…。请到 设置 → 切换账号 再次退出。 | `session_partial_notice`: the feedback bar once after the reset of a partial 退出所有账号 | `account-switcher.tsx` (`departSignedOut`), which the Web carries in sessionStorage to the next page load; natively it rides the session reset. |
| 保存失败，请重试。 / 屏蔽列表暂时无法读取。 / 解除失败，请重试。 | `privacy_save_failed`, `blocks_read_failed`, `blocks_unblock_failed`: when a 列表隐私 save, a 已屏蔽账户 read or 解除屏蔽 gets no answer | `profile-settings.tsx` fallbacks. The Web shows the browser's raw fetch error there (for example `Failed to fetch`); natively a connection failure shows the Web's fallback instead. |

The Web's cross-tab line 当前账户已变化，刷新页面后显示最新状态。 on 切换账号 is dropped (ruling 14).
Ruling 20's rows (我的举报与申诉, 反馈与建议, 注销账号) are absent. 编辑信息 follows 切换账号 since slice 9.

## A2b: Android-only and new-place strings (social state, slice 7)

| String | Location | Source and reason |
| ------ | -------- | ----------------- |
| 已取消收藏 | `favorite_removed_account`: the feedback bar beside 撤销取消收藏 after a signed-in unfavorite | Android-only, approved in r7 rulings 17 and 28. The Web shows the undo button with no text (`author-context.tsx`). |
| 取消 / 确定 | `dialog_cancel`, `dialog_confirm`, now also the dialogs 屏蔽 {name}？双方的关注将移除。 (profile ⋯ › 屏蔽), 取消关注这 N 位用户？ and 拉黑这 N 位用户？双方的关注关系将移除。 (the own 关注 / 粉丝 lists) | Android-only, approved in r7 ruling 28: the buttons of the Web's `window.confirm` (ruling 18). |
| 喜欢 | `content_action_like`: the guest's post row (登录后可以喜欢内容) and the guest's Detail row (opens the sign-in layer) | `feed-post-actions.tsx` and `content-actions.tsx`. A2a left 喜欢 out for guests (A2a ruling 2); ruling 5 restores the Web's guest entries. |
| 喜欢未完成 / 收藏未完成 / 关注未完成 / 屏蔽未完成 / 操作未完成 | `like_failed`, `favorite_command_failed`, `follow_failed`, `block_failed`, `people_action_failed`: when a social command gets no answer | `author-context.tsx`, `feed-post-author.tsx`, `author-profile.tsx` and `people-list.tsx` fallbacks. The Web shows the browser's raw fetch error there when the request throws; natively a connection failure shows the Web's fallback instead. |

The profile ⋯ menu holds 屏蔽 only; 举报用户 and 私信 are absent until A3 (ruling 20).

## A2b: Android-only and new-place strings (gestures, slice 8)

| String | Location | Source and reason |
| ------ | -------- | ----------------- |
| 内容快捷操作 | `quick_actions_label`: the open quick-action fan's group | `quick-action-card-action.tsx` labels it QA 内容快捷操作; ruling 16 drops the QA prefix. |
| 喜欢 / 取消喜欢 / 收藏 / 取消收藏 / 分享 | `content_action_like`, `quick_action_unlike`, `content_action_favorite`, `quick_action_unfavorite`, `content_action_share`: the fan targets, and the TalkBack custom actions of every fan card | `quick-action-card-action.tsx` (the targets' names). The TalkBack actions are a new place: the Web has no assistive path to the fan (ruling 16). |

## A2b: Android-only and new-place strings (profile media, slice 9)

| String | Location | Source and reason |
| ------ | -------- | ----------------- |
| 当前设备无法打开这张 HEIC 照片，请在相册中导出为 JPG 后再选择 / 当前设备无法打开这张照片，请换一张 | `photo_heic`, `photo_decode`: the avatar and background editors when a photo cannot be decoded | Android-only, approved in r7 ruling 28 (replaces 当前浏览器…). |
| 当前设备无法导出图像 / 当前设备导出的图像格式不支持 | `avatar_export_context`, `avatar_export_unsupported`: 保存头像 when no canvas can be made or the PNG holds a refused critical chunk | Android-only, approved in r7 ruling 28 (replaces 当前浏览器…). |
| 本机存储不可用，尚未开始保存。请释放设备存储空间后重试。 | `avatar_refused_storage`: 保存头像 when the intent cannot be written | Android-only, approved in r7 ruling 28 (replaces …请释放浏览器存储空间后重试。). |
| 无法读取本机头像保存记录，请检查设备存储。 | `avatar_status_unreadable`: the feedback bar when the intent record cannot be read | Android-only, approved in r7 ruling 28 (replaces …请检查浏览器存储设置。). |
| 正在保存头像，回到应用后会继续。 / 头像保存等待网络恢复，回到应用后会自动继续。 | `avatar_status_pending`, `avatar_status_waiting`: the feedback bar while the avatar save runs or waits (ruling 19) | Android-only, approved in r7 ruling 28 (replaces 返回或刷新后会…). |
| 保存已确认，当前头像已在其他设备更新。 | `avatar_changed_elsewhere`: the feedback bar when the read-back shows another avatar | Android-only, approved in r7 ruling 28 (replaces …在其他页面更新。). |
| 主页背景已保存，重新打开主页后显示 | `background_saved_later`: the feedback bar when the header did not show the new background within 15 s | Android-only, approved in r7 ruling 28 (replaces …刷新后显示). |
| 取消 / 确定 | `dialog_cancel`, `dialog_confirm`, now also 更改尚未保存，放弃这些更改？ when leaving a changed 编辑资料 and before 编辑信息 with unsaved 列表隐私 | Android-only, approved in r7 ruling 28: the buttons of the Web's `window.confirm` (ruling 18). |
| 正在确认账户… | `avatar_editor_checking`, also the background editor's overview while its own profile is read | `avatar-editor.tsx`. The Web editor opens on a profile it already holds; natively the overview reads it first. |
| 账户资料暂时无法读取，请重试。 / 重试 | `settings_account_profile_error`, `retry`: the background editor's overview when its own profile read fails | `product-settings-host.tsx`, in a new place (the native editor reads the profile itself). |
| 保存失败 | `profile_editor_failed`: 编辑资料 when the save gets no answer | `profile-editor.tsx` fallback. The Web shows the browser's raw fetch error there; natively a connection failure shows the Web's fallback instead. |
| 选择主页背景照片 / 重新选择头像照片 | `background_choose_label`, `avatar_editor_reselect_label`: the TalkBack names of the buttons that open the photo picker | The Web file inputs' `aria-label`s, on the native buttons that open the system picker. |

The editors' keyboard descriptions (拖动照片调整头像，方向键移动，+ − 键缩放，0 键还原 and the
background's) and the mouse hint (…鼠标可按住 Ctrl 滚动) are not used: the native crop surface has no
keyboard or mouse input; the touch hint 拖动照片调整位置，双指缩放。 is shown. The background save's step
labels (处理图片 · 上传 · 保存 · 更新主页) are `aria-hidden` on the Web and are drawn as bars only.

## A2b: closing slice (slice 10)

Slice 10 adds no product string. The benchmark build's signed-in seeding hook
(`app/src/benchmarkRelease`) stores a synthetic account named 基准读者 for the P1
signed-in cold start; it is benchmark data, not product copy, and the release
and debug variants do not contain it.

## Development QA harness labels (debug build only)

The scenario switcher uses the Web harness's English labels
(`apps/web/features/qa/t02p-qa-harness.tsx`): QA Catalog scenario, QA Search
scenario, Visual, Small populated, Empty, Unavailable, Unexpected error, Search
default, Search open, Search typing, Search empty. A2b slice 4 adds Android-only
labels for the sign-in layer's QA entry: QA Sign-in, Sign in, Add account (the Web
harness has no sign-in scenario). The release variant contains none of them.
