import {
  ArtVennFontRegistry,
  HARMONY_RADII,
  HARMONY_SPACING,
  HarmonyPalette,
  resolveHarmonyPalette
} from '@artvenn/design-system';
import {
  ReportCase,
  ReportingDecisionCase,
  ReportingInboxItem
} from '@artvenn/core-model';
import { ModerationStore } from '../state/ModerationStore';

/**
 * `我的举报与申诉` unified moderation inbox, own report cases, decisions,
 * supplements, counter-statements, and appeal submissions (H3).
 */
@ComponentV2
export struct ModerationCenterScreen {
  @Param @Require store: ModerationStore;
  @Param isAppealSessionActive: boolean = false;
  @Param isDark: boolean = false;
  @Param onOpenAppealSignIn: () => void = () => {};

  @Computed
  get palette(): HarmonyPalette {
    return resolveHarmonyPalette(this.isDark);
  }

  build() {
    Scroll() {
      Column({ space: 20 }) {
        if (this.isAppealSessionActive) {
          Text('当前处于受限账号申诉专用会话（仅限查看通知、处理决定与提交申诉，30 分钟有效）。')
            .fontSize(12)
            .fontColor(this.palette.seal)
            .padding(10)
            .width('100%')
            .backgroundColor(this.palette.sealWash)
            .borderRadius(HARMONY_RADII.filterCellVp)
        } else {
          Row() {
            Text('账号受限无法正常登录？')
              .fontSize(12)
              .fontColor(this.palette.inkThird)
              .layoutWeight(1)
            Text('进入申诉专用登录 →')
              .fontSize(12)
              .fontColor(this.palette.seal)
              .onClick(() => {
                this.onOpenAppealSignIn();
              })
          }
          .width('100%')
        }

        if (this.store.errorMessage.length > 0) {
          Text(this.store.errorMessage).fontSize(13).fontColor(this.palette.seal).width('100%')
        } else if (this.store.statusMessage.length > 0) {
          Text(this.store.statusMessage).fontSize(13).fontColor(this.palette.inkSecond).width('100%')
        }

        // Reporting Inbox
        Column({ space: 8 }) {
          Text(`系统处置与通知（${this.store.inboxItems.length}）`)
            .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
            .fontSize(18)
            .fontColor(this.palette.ink)
            .width('100%')

          if (this.store.inboxItems.length === 0) {
            Text('暂无系统处置通知。').fontSize(13).fontColor(this.palette.inkThird).width('100%')
          } else {
            ForEach(this.store.inboxItems.slice(), (msg: ReportingInboxItem) => {
              Column({ space: 4 }) {
                Row() {
                  Text(msg.kind === 'result' ? '处理结果' : (msg.kind === 'statement' ? '权属声明' : '案件通知'))
                    .fontSize(12)
                    .fontColor(msg.readAt === undefined ? this.palette.seal : this.palette.inkThird)
                    .layoutWeight(1)
                  if (msg.readAt === undefined) {
                    Text('标为已读')
                      .fontSize(11)
                      .fontColor(this.palette.seal)
                      .onClick(() => {
                        this.store.markInboxItemRead(msg.id);
                      })
                  }
                }
                .width('100%')
                Text(msg.text).fontSize(14).fontColor(this.palette.ink).width('100%')
              }
              .width('100%')
              .padding({ top: 10, bottom: 10 })
              .border({ width: { bottom: 0.5 }, color: this.palette.borderRule })
            }, (msg: ReportingInboxItem) => `${msg.id}_${msg.readAt ?? 'u'}`)
          }
        }
        .width('100%')

        // Decisions & Appeals
        Column({ space: 8 }) {
          Text(`处理决定与申诉（${this.store.decisions.length}）`)
            .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
            .fontSize(18)
            .fontColor(this.palette.ink)
            .width('100%')

          if (this.store.decisions.length === 0) {
            Text('暂无可申诉的处理决定。').fontSize(13).fontColor(this.palette.inkThird).width('100%')
          } else {
            ForEach(this.store.decisions.slice(), (d: ReportingDecisionCase) => {
              Column({ space: 8 }) {
                Text(`决定：${d.decision.action} · ${d.decision.reason}`)
                  .fontSize(14)
                  .fontColor(this.palette.ink)
                  .width('100%')

                if (d.appeal !== undefined) {
                  Text(`已提交申诉（状态：${d.appeal.status}）：${d.appeal.text}`)
                    .fontSize(12)
                    .fontColor(this.palette.inkSecond)
                    .width('100%')
                } else {
                  TextArea({
                    placeholder: '填写申诉理由…',
                    text: this.store.getAppealDraft(d.decision.id)
                  })
                    .height(72)
                    .borderRadius(HARMONY_RADII.filterCellVp)
                    .backgroundColor(this.palette.slot)
                    .onChange((v: string) => {
                      this.store.setAppealDraft(d.decision.id, v);
                    })
                  Button('提交申诉')
                    .type(ButtonType.Capsule)
                    .backgroundColor(this.palette.seal)
                    .fontColor(this.palette.onSeal)
                    .height(36)
                    .onClick(() => {
                      this.store.submitDecisionAppeal(d.decision.id);
                    })
                }
              }
              .width('100%')
              .padding({ top: 10, bottom: 12 })
              .border({ width: { bottom: 0.5 }, color: this.palette.borderRule })
            }, (d: ReportingDecisionCase) => `${d.decision.id}_${d.appeal?.status ?? 'none'}`)
          }
        }
        .width('100%')

        // Own Report Cases
        if (!this.isAppealSessionActive) {
          Column({ space: 8 }) {
            Text(`我发起的举报（${this.store.reports.length}）`)
              .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
              .fontSize(18)
              .fontColor(this.palette.ink)
              .width('100%')

            if (this.store.reports.length === 0) {
              Text('暂无举报记录。').fontSize(13).fontColor(this.palette.inkThird).width('100%')
            } else {
              ForEach(this.store.reports.slice(), (c: ReportCase) => {
                Column({ space: 4 }) {
                  Text(`${c.target.type} · 状态：${c.status} · 证据 ${c.evidence.length} 份`)
                    .fontSize(13)
                    .fontColor(this.palette.ink)
                    .width('100%')
                  if (c.description.length > 0) {
                    Text(c.description).fontSize(12).fontColor(this.palette.inkSecond).width('100%')
                  }
                }
                .width('100%')
                .padding({ top: 10, bottom: 10 })
                .border({ width: { bottom: 0.5 }, color: this.palette.borderRule })
                .onClick(() => {
                  this.store.openReportCase(c.id);
                })
              }, (c: ReportCase) => `${c.id}_${c.version}`)
            }
          }
          .width('100%')
        }
      }
      .padding({ left: HARMONY_SPACING.sideMarginVp, right: HARMONY_SPACING.sideMarginVp, top: 10, bottom: 32 })
    }
    .width('100%')
    .height('100%')
    .backgroundColor(this.palette.paper)
  }
}
