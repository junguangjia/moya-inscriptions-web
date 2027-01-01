import { webview } from '@kit.ArkWeb';
import {
  ART_VENN_WINDOW_INSETS,
  ArtVennFontRegistry,
  ArtVennHaptics,
  HARMONY_RADII,
  HARMONY_SPACING,
  HarmonyPalette,
  resolveHarmonyPalette
} from '@artvenn/design-system';
import { ArticleAuthoringGrant } from '@artvenn/core-model';
import { AgentOAuthStore } from '../state/AgentOAuthStore';

/**
 * Isolated AI Agent OAuth Consent, Candidate Approval & Connections Sheet (`HD10`):
 * - Primary UI is 100% pure-native ArkUI.
 * - Ephemeral `@kit.ArkWeb` (`Web`) opens ONLY when finishing an external OAuth
 *   `resumeUrl` redirect, with zero persistent cache/DOM storage/database/file access
 *   and explicit cookie & storage wipe on entry and teardown.
 */
@ComponentV2
export struct AgentOAuthSheet {
  @Param @Require store: AgentOAuthStore;
  @Param isDark: boolean = false;
  @Param onClose: () => void = () => {};

  private readonly webController: webview.WebviewController = new webview.WebviewController();

  @Computed
  get palette(): HarmonyPalette {
    return resolveHarmonyPalette(this.isDark);
  }

  private wipeEphemeralWebSession(): void {
    try {
      webview.WebCookieManager.clearAllCookiesSync(true);
      webview.WebCookieManager.clearAllCookiesSync(false);
      webview.WebStorage.deleteAllData(true);
      webview.WebStorage.deleteAllData(false);
    } catch {
      // Ignore if ArkWeb runtime is not initialized in headless preview/unit mode.
    }
  }

  aboutToAppear(): void {
    this.wipeEphemeralWebSession();
  }

  aboutToDisappear(): void {
    this.wipeEphemeralWebSession();
  }

  @Builder
  ConnectionsView() {
    Column({ space: 14 }) {
      Text('已授权的写作协作连接')
        .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
        .fontSize(20)
        .fontColor(this.palette.ink)
        .width('100%')
      Text('所有外部写作代理均受限于明确的范围与逐次版本批准；可随时在此撤销授权。')
        .fontSize(12)
        .lineHeight(18)
        .fontColor(this.palette.inkThird)
        .width('100%')

      if (this.store.connections.length === 0) {
        Text('当前没有已授权的协作连接。')
          .fontSize(14)
          .fontColor(this.palette.inkSecond)
          .padding({ top: 24, bottom: 24 })
      } else {
        ForEach(this.store.connections.slice(), (grant: ArticleAuthoringGrant) => {
          Column({ space: 8 }) {
            Row({ space: 8 }) {
              Text(grant.clientId)
                .fontSize(14)
                .fontWeight(FontWeight.Medium)
                .fontColor(this.palette.ink)
                .layoutWeight(1)
                .maxLines(1)
                .textOverflow({ overflow: TextOverflow.Ellipsis })
              Text(grant.status === 'authorized' ? '有效' : '已撤销')
                .fontSize(11)
                .fontColor(grant.status === 'authorized' ? this.palette.seal : this.palette.inkThird)
                .padding({ left: 7, right: 7, top: 2, bottom: 2 })
                .borderRadius(HARMONY_RADII.sealStampVp)
                .backgroundColor(grant.status === 'authorized' ? this.palette.sealWash : this.palette.slot)
            }
            .width('100%')

            Text(`范围：${grant.scopes.join(' · ')}`)
              .fontSize(12)
              .fontColor(this.palette.inkSecond)
              .width('100%')
            Text(`授权时间：${grant.consentedAt.slice(0, 19).replace('T', ' ')} · 代次 ${grant.generation}`)
              .fontSize(11)
              .fontColor(this.palette.inkThird)
              .width('100%')

            if (grant.status === 'authorized') {
              Button(this.store.submitting ? '撤销中…' : '撤销此连接授权')
                .type(ButtonType.Capsule)
                .backgroundColor(this.palette.slot)
                .fontColor(this.palette.seal)
                .fontSize(12)
                .height(40)
                .enabled(!this.store.submitting)
                .onClick(() => {
                  ArtVennHaptics.trigger('toggle_on');
                  this.store.revokeConnection(grant);
                })
            }
          }
          .width('100%')
          .alignItems(HorizontalAlign.Start)
          .padding(14)
          .backgroundColor(this.palette.grouped)
          .border({ width: 0.6, color: this.palette.borderRule })
          .borderRadius(HARMONY_RADII.filterCellVp)
        }, (grant: ArticleAuthoringGrant) => `grant_${grant.id}_${grant.generation}_${grant.status}`)
      }
    }
    .width('100%')
  }

  @Builder
  ConsentReviewView() {
    if (this.store.consentReview !== undefined) {
      Column({ space: 14 }) {
        Text('协作客户端授权确认')
          .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
          .fontSize(22)
          .fontColor(this.palette.ink)
          .width('100%')

        Column({ space: 6 }) {
          Text(`应用名称：${this.store.consentReview.clientLabel}`)
            .fontSize(15)
            .fontWeight(FontWeight.Medium)
            .fontColor(this.palette.ink)
          Text(`客户端标识：${this.store.consentReview.clientId}`)
            .fontSize(12)
            .fontColor(this.palette.inkThird)
          Text(`目标资源：${this.store.consentReview.resource}`)
            .fontSize(12)
            .fontColor(this.palette.inkThird)
          Text(`有效期至：${this.store.consentReview.expiresAt.slice(0, 19).replace('T', ' ')}`)
            .fontSize(12)
            .fontColor(this.palette.inkThird)
          if (this.store.consentReview.redirectUris.length > 0) {
            Text(`回调地址：${this.store.consentReview.redirectUris.join(' · ')}`)
              .fontSize(11)
              .fontColor(this.palette.inkThird)
              .maxLines(2)
              .textOverflow({ overflow: TextOverflow.Ellipsis })
          }
        }
        .width('100%')
        .alignItems(HorizontalAlign.Start)
        .padding(14)
        .backgroundColor(this.palette.grouped)
        .border({ width: 0.6, color: this.palette.borderRule })

        Column({ space: 8 }) {
          Text('请求权限').fontSize(13).fontColor(this.palette.inkSecond).width('100%')
          Text('• 读写本人文章草稿（artvenn:article:draft，必需）')
            .fontSize(13)
            .fontColor(this.palette.ink)
            .width('100%')

          if (this.store.requiresPublishConfirmation()) {
            Row({ space: 10 }) {
              Text('我确认允许该协作客户端提交我人工批准的版本发布（artvenn:article:publish）')
                .fontSize(13)
                .fontColor(this.palette.ink)
                .layoutWeight(1)
              Toggle({ type: ToggleType.Switch, isOn: this.store.publishScopeConfirmed })
                .selectedColor(this.palette.seal)
                .onChange((isOn: boolean) => {
                  this.store.publishScopeConfirmed = isOn;
                })
            }
            .width('100%')
            .padding({ top: 4, bottom: 4 })
          }
        }
        .width('100%')

        Row({ space: 12 }) {
          Button('拒绝')
            .type(ButtonType.Capsule)
            .backgroundColor(this.palette.slot)
            .fontColor(this.palette.ink)
            .height(44)
            .layoutWeight(1)
            .enabled(!this.store.submitting)
            .onClick(() => {
              ArtVennHaptics.trigger('selection_tick');
              this.wipeEphemeralWebSession();
              this.store.submitConsentDecision(false);
            })

          Button(this.store.submitting ? '提交中…' : '批准授权')
            .type(ButtonType.Capsule)
            .backgroundColor(this.palette.seal)
            .fontColor(this.palette.onSeal)
            .height(44)
            .layoutWeight(1)
            .enabled(this.store.canSubmitApprove())
            .onClick(() => {
              ArtVennHaptics.trigger('toggle_on');
              this.wipeEphemeralWebSession();
              this.store.submitConsentDecision(true);
            })
        }
        .width('100%')
      }
      .width('100%')
    }
  }

  @Builder
  CandidateApprovalView() {
    if (this.store.approvalReview !== undefined) {
      Column({ space: 14 }) {
        Text('文章候选版本人工批准')
          .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
          .fontSize(22)
          .fontColor(this.palette.ink)
          .width('100%')

        Column({ space: 6 }) {
          Text(this.store.approvalReview.preview.draft.title || '无题文章')
            .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
            .fontSize(18)
            .fontColor(this.palette.ink)
          Text(`协作来源：${this.store.approvalReview.connection.clientId}`)
            .fontSize(12)
            .fontColor(this.palette.inkThird)
          Text(`草稿版本 v${this.store.approvalReview.preview.draft.version} · 校验：${this.store.approvalReview.preview.validation.valid ? '通过' : '存在待修复项'}`)
            .fontSize(12)
            .fontColor(this.store.approvalReview.preview.validation.valid ? this.palette.inkSecond : this.palette.seal)
        }
        .width('100%')
        .alignItems(HorizontalAlign.Start)
        .padding(14)
        .backgroundColor(this.palette.grouped)
        .border({ width: 0.6, color: this.palette.borderRule })

        Column({ space: 4 }) {
          Text('变更摘要').fontSize(13).fontColor(this.palette.inkSecond).width('100%')
          Text(
            `新增 ${this.store.approvalReview.changes.addedBlocks} 块 · 修改 ${this.store.approvalReview.changes.changedBlocks} 块 · 移除 ${this.store.approvalReview.changes.removedBlocks} 块`
          )
            .fontSize(13)
            .fontColor(this.palette.ink)
            .width('100%')
          Text(
            `标题${this.store.approvalReview.changes.titleChanged ? '已改' : '未改'} · 封面${this.store.approvalReview.changes.coverChanged ? '已改' : '未改'} · 引图${this.store.approvalReview.changes.referencesChanged ? '已改' : '未改'}`
          )
            .fontSize(12)
            .fontColor(this.palette.inkThird)
            .width('100%')
        }
        .width('100%')

        if (this.store.approvalResult !== undefined) {
          Text(`已签发单次批准凭证（有效至 ${this.store.approvalResult.expiresAt.slice(0, 19).replace('T', ' ')}）`)
            .fontSize(13)
            .fontColor(this.palette.seal)
            .width('100%')
        } else {
          Button(this.store.submitting ? '批准中…' : '批准该候选版本')
            .type(ButtonType.Capsule)
            .backgroundColor(this.palette.seal)
            .fontColor(this.palette.onSeal)
            .width('100%')
            .height(46)
            .enabled(!this.store.submitting && this.store.approvalReview.preview.validation.valid)
            .onClick(() => {
              ArtVennHaptics.trigger('toggle_on');
              this.store.approveActiveCandidate();
            })
        }
      }
      .width('100%')
    }
  }

  build() {
    Column() {
      // Isolated ephemeral ArkWeb strictly for external OAuth resumeUrl completion (HD10)
      if (this.store.ephemeralResumeUrl.length > 0) {
        Column() {
          Row({ space: 8 }) {
            Text('安全回调完成中（隔离会话，关闭即清空）')
              .fontSize(12)
              .fontColor(this.palette.inkSecond)
              .maxLines(1)
              .textOverflow({ overflow: TextOverflow.Ellipsis })
              .layoutWeight(1)
            Text('完成关闭')
              .fontSize(13)
              .fontColor(this.palette.seal)
              .maxLines(1)
              .padding({ left: 8, right: 4, top: 8, bottom: 8 })
              .onClick(() => {
                this.wipeEphemeralWebSession();
                this.store.closeEphemeralWeb();
                this.onClose();
              })
          }
          .width('100%')
          .padding({ left: 16, right: 16, top: 6, bottom: 6 })
          .border({ width: { bottom: 0.5 }, color: this.palette.borderRule })

          Web({
            src: this.store.ephemeralResumeUrl,
            controller: this.webController,
            incognitoMode: true
          })
            .cacheMode(CacheMode.None)
            .domStorageAccess(false)
            .databaseAccess(false)
            .fileAccess(false)
            .geolocationAccess(false)
            .javaScriptAccess(true)
            .width('100%')
            .layoutWeight(1)
            .onLoadIntercept((event) => {
              const reqUrl = event.data.getRequestUrl();
              if (!this.store.isAllowedEphemeralNavigation(reqUrl)) {
                this.store.reportBlockedNavigation();
                return true;
              }
              return false;
            })
            .onDisAppear(() => {
              this.wipeEphemeralWebSession();
            })
        }
        .width('100%')
        .height('100%')
        .backgroundColor(this.palette.paper)
      } else {
        Scroll() {
          Column({ space: 14 }) {
            if (this.store.statusMessage.length > 0) {
              Text(this.store.statusMessage)
                .fontSize(13)
                .fontColor(this.palette.seal)
                .width('100%')
                .padding(10)
                .backgroundColor(this.palette.sealWash)
                .borderRadius(HARMONY_RADII.filterCellVp)
            }
            if (this.store.errorMessage.length > 0) {
              Text(this.store.errorMessage)
                .fontSize(13)
                .fontColor(this.palette.seal)
                .width('100%')
            }

            if (this.store.loading) {
              Row({ space: 8 }) {
                LoadingProgress().width(20).height(20).color(this.palette.seal)
                Text('正在读取授权信息…').fontSize(13).fontColor(this.palette.inkThird)
              }
              .width('100%')
              .justifyContent(FlexAlign.Center)
              .padding({ top: 32 })
            } else if (this.store.viewMode === 'consent') {
              this.ConsentReviewView()
            } else if (this.store.viewMode === 'approval') {
              this.CandidateApprovalView()
            } else {
              this.ConnectionsView()
            }
          }
          .padding({
            left: HARMONY_SPACING.sideMarginVp,
            right: HARMONY_SPACING.sideMarginVp,
            top: 12,
            bottom: ART_VENN_WINDOW_INSETS.standaloneBottomPadVp + 24
          })
        }
        .width('100%')
        .height('100%')
        .backgroundColor(this.palette.paper)
      }
    }
    .width('100%')
    .height('100%')
    .backgroundColor(this.palette.paper)
  }
}
