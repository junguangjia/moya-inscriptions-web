import {
  ART_VENN_WINDOW_INSETS,
  ArtVennHaptics,
  HARMONY_RADII,
  HARMONY_SPACING,
  HarmonyPalette,
  resolveHarmonyPalette
} from '@artvenn/design-system';
import { FeedbackStore } from '../state/FeedbackStore';

/** Settings feedback submission sheet (H3 `behavior-settings-feedback`). */
@ComponentV2
export struct FeedbackSheet {
  @Param @Require store: FeedbackStore;
  @Param isDark: boolean = false;
  @Param onSubmitted: () => void = () => {};

  @Computed
  get palette(): HarmonyPalette {
    return resolveHarmonyPalette(this.isDark);
  }

  build() {
    Scroll() {
      Column({ space: 16 }) {
        if (this.store.errorMessage.length > 0) {
          Text(this.store.errorMessage).fontSize(13).fontColor(this.palette.seal).width('100%')
        } else if (this.store.statusMessage.length > 0) {
          Text(this.store.statusMessage).fontSize(13).fontColor(this.palette.inkSecond).width('100%')
        }

        TextArea({ placeholder: '请描述您遇到的问题或建议…', text: this.store.messageInput })
          .height(140)
          .padding(12)
          .borderRadius(HARMONY_RADII.replyBannerVp)
          .backgroundColor(this.palette.slot)
          .fontColor(this.palette.ink)
          .placeholderColor(this.palette.inkThird)
          .caretColor(this.palette.seal)
          .onChange((v: string) => {
            this.store.messageInput = v;
          })

        if (this.store.attachedImageIds.length > 0) {
          Text(`已附私密截图 ${this.store.attachedImageIds.length} 张`)
            .fontSize(12)
            .fontColor(this.palette.inkThird)
            .width('100%')
        }

        Button(this.store.submitting ? '正在提交…' : '提交反馈')
          .type(ButtonType.Capsule)
          .backgroundColor(this.palette.seal)
          .fontColor(this.palette.onSeal)
          .width('100%')
          .height(46)
          .enabled(!this.store.submitting)
          .onClick(async () => {
            const ok = await this.store.submit();
            if (ok) {
              ArtVennHaptics.trigger('success');
              this.onSubmitted();
            }
          })
      }
      .width('100%')
      .padding({
        left: HARMONY_SPACING.sideMarginVp,
        right: HARMONY_SPACING.sideMarginVp,
        top: 8,
        bottom: ART_VENN_WINDOW_INSETS.standaloneBottomPadVp + 24
      })
    }
    .width('100%')
    .height('100%')
    .edgeEffect(EdgeEffect.Spring)
    .scrollBar(BarState.Off)
    .backgroundColor(this.palette.paper)
  }
}
