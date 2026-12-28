import {
  ART_VENN_WINDOW_INSETS,
  ArtVennFontRegistry,
  ArtVennHaptics,
  HARMONY_RADII,
  HARMONY_SPACING,
  HarmonyPalette,
  resolveHarmonyPalette
} from '@artvenn/design-system';
import { SubmittableReportReason } from '@artvenn/core-model';
import { ModerationStore } from '../state/ModerationStore';

interface ReasonChoice {
  readonly id: SubmittableReportReason;
  readonly label: string;
}

const REPORT_REASON_CHOICES: ReasonChoice[] = [
  { id: 'illegal_harmful', label: '违法或有害内容' },
  { id: 'spam_scam', label: '垃圾广告或欺诈' },
  { id: 'harassment', label: '人身攻击或骚扰' },
  { id: 'privacy', label: '泄露隐私信息' },
  { id: 'impersonation', label: '冒充他人身份' },
  { id: 'copyright', label: '版权 / 权属争议' },
  { id: 'other', label: '其他原因' }
];

/** Content / Comment / User / Thread report & rights-notice sheet (H3). */
@ComponentV2
export struct ReportSheet {
  @Param @Require store: ModerationStore;
  @Param isDark: boolean = false;
  @Param onSubmitted: () => void = () => {};

  @Computed
  get palette(): HarmonyPalette {
    return resolveHarmonyPalette(this.isDark);
  }

  build() {
    Scroll() {
      Column({ space: 14 }) {
        if (this.store.errorMessage.length > 0) {
          Text(this.store.errorMessage).fontSize(13).fontColor(this.palette.seal).width('100%')
        } else if (this.store.statusMessage.length > 0) {
          Text(this.store.statusMessage).fontSize(13).fontColor(this.palette.inkSecond).width('100%')
        }

        Flex({ wrap: FlexWrap.Wrap }) {
          Text('普通举报')
            .fontSize(13)
            .fontColor(!this.store.isRightsNotice ? this.palette.seal : this.palette.inkSecond)
            .padding({ left: 12, right: 12, top: 8, bottom: 8 })
            .margin({ right: 10, bottom: 6 })
            .borderRadius(HARMONY_RADII.filterCellVp)
            .backgroundColor(!this.store.isRightsNotice ? this.palette.sealWash : this.palette.grouped)
            .onClick(() => {
              this.store.isRightsNotice = false;
            })

          Text('权利人权属投诉')
            .fontSize(13)
            .fontColor(this.store.isRightsNotice ? this.palette.seal : this.palette.inkSecond)
            .padding({ left: 12, right: 12, top: 8, bottom: 8 })
            .margin({ bottom: 6 })
            .borderRadius(HARMONY_RADII.filterCellVp)
            .backgroundColor(this.store.isRightsNotice ? this.palette.sealWash : this.palette.grouped)
            .onClick(() => {
              this.store.isRightsNotice = true;
            })
        }
        .width('100%')

        if (!this.store.isRightsNotice && this.store.reportTargetType !== 'comment') {
          Text('选择举报原因')
            .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
            .fontSize(16)
            .fontColor(this.palette.ink)
            .width('100%')

          Flex({ wrap: FlexWrap.Wrap }) {
            ForEach(REPORT_REASON_CHOICES.slice(), (choice: ReasonChoice) => {
              Text(choice.label)
                .fontSize(12)
                .fontColor(this.store.reportReason === choice.id ? this.palette.seal : this.palette.inkSecond)
                .padding({ left: 10, right: 10, top: 8, bottom: 8 })
                .margin({ right: 8, bottom: 8 })
                .borderRadius(HARMONY_RADII.filterCellVp)
                .backgroundColor(this.store.reportReason === choice.id ? this.palette.sealWash : this.palette.grouped)
                .onClick(() => {
                  ArtVennHaptics.trigger('selection_tick');
                  this.store.reportReason = choice.id;
                })
            }, (choice: ReasonChoice) => choice.id)
          }
          .width('100%')
        }

        if (this.store.isRightsNotice) {
          TextInput({ placeholder: '权利人姓名或机构名', text: this.store.claimantName })
            .height(44)
            .padding({ left: 14, right: 14 })
            .borderRadius(HARMONY_RADII.inputFieldVp)
            .backgroundColor(this.palette.slot)
            .fontColor(this.palette.ink)
            .placeholderColor(this.palette.inkThird)
            .caretColor(this.palette.seal)
            .onChange((v: string) => {
              this.store.claimantName = v;
            })
          TextInput({ placeholder: '联系邮箱或电话', text: this.store.claimantContact })
            .height(44)
            .padding({ left: 14, right: 14 })
            .borderRadius(HARMONY_RADII.inputFieldVp)
            .backgroundColor(this.palette.slot)
            .fontColor(this.palette.ink)
            .placeholderColor(this.palette.inkThird)
            .caretColor(this.palette.seal)
            .onChange((v: string) => {
              this.store.claimantContact = v;
            })
          TextInput({ placeholder: '权属依据说明', text: this.store.rightsBasis })
            .height(44)
            .padding({ left: 14, right: 14 })
            .borderRadius(HARMONY_RADII.inputFieldVp)
            .backgroundColor(this.palette.slot)
            .fontColor(this.palette.ink)
            .placeholderColor(this.palette.inkThird)
            .caretColor(this.palette.seal)
            .onChange((v: string) => {
              this.store.rightsBasis = v;
            })
        }

        if (this.store.isRightsNotice || this.store.reportTargetType !== 'comment') {
          TextArea({
            placeholder: this.store.isRightsNotice ? '侵权与权属详细说明（必填）' : '补充详细说明（选填）',
            text: this.store.reportDescription
          })
            .height(100)
            .padding(12)
            .borderRadius(HARMONY_RADII.replyBannerVp)
            .backgroundColor(this.palette.slot)
            .fontColor(this.palette.ink)
            .placeholderColor(this.palette.inkThird)
            .caretColor(this.palette.seal)
            .onChange((v: string) => {
              this.store.reportDescription = v;
            })
        } else {
          Text('确认快速举报此条评论？案件建立后可在「我的举报与申诉」补充材料。')
            .fontSize(13)
            .fontColor(this.palette.inkSecond)
            .width('100%')
        }

        Button(this.store.submitting ? '正在提交…' : '提交举报')
          .type(ButtonType.Capsule)
          .backgroundColor(this.palette.seal)
          .fontColor(this.palette.onSeal)
          .width('100%')
          .height(46)
          .enabled(!this.store.submitting)
          .onClick(async () => {
            const ok = await this.store.submitReport();
            if (ok) {
              ArtVennHaptics.trigger('success');
              this.onSubmitted();
            }
          })
      }
      .padding({
        left: HARMONY_SPACING.sideMarginVp,
        right: HARMONY_SPACING.sideMarginVp,
        top: 8,
        bottom: ART_VENN_WINDOW_INSETS.standaloneBottomPadVp + 24
      })
    }
    .width('100%')
    .height('100%')
    .backgroundColor(this.palette.paper)
  }
}
