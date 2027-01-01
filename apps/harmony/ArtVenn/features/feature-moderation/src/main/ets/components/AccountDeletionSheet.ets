import {
  ART_VENN_WINDOW_INSETS,
  ArtVennFontRegistry,
  ArtVennHaptics,
  HARMONY_RADII,
  HARMONY_SPACING,
  HarmonyPalette,
  resolveHarmonyPalette
} from '@artvenn/design-system';
import { AccountDeletionStore } from '../state/AccountDeletionStore';

/** 6-Step Self-Service Account Deletion sheet (H3 `behavior-delete-account`). */
@ComponentV2
export struct AccountDeletionSheet {
  @Param @Require store: AccountDeletionStore;
  @Param isDark: boolean = false;
  @Param onFinished: () => void = () => {};

  @Computed
  get palette(): HarmonyPalette {
    return resolveHarmonyPalette(this.isDark);
  }

  build() {
    Scroll() {
      Column({ space: 18 }) {
        Text(`注销账号（第 ${this.store.step} / 6 步）`)
          .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
          .fontSize(22)
          .fontColor(this.palette.ink)
          .width('100%')

        if (this.store.errorMessage.length > 0) {
          Text(this.store.errorMessage).fontSize(13).fontColor(this.palette.seal).width('100%')
        }

        if (this.store.step === 1) {
          Text('注销后，当前账号的个人资料、登录会话以及与该账号绑定的发现阅读顺序将被永久清除，无法恢复。您在社区发表的题跋与回复将以「已注销用户」身份保留，已发送的私信记录仍保留在对方会话中，您曾发起的公开话题标题、说明与他人作品不受影响。')
            .fontSize(14)
            .lineHeight(22)
            .fontColor(this.palette.inkSecond)
            .width('100%')

          Button('下一步：了解对本机其他账号的影响')
            .type(ButtonType.Capsule)
            .backgroundColor(this.palette.seal)
            .fontColor(this.palette.onSeal)
            .width('100%')
            .height(46)
            .onClick(() => {
              this.store.advanceFromNotice();
            })
        } else if (this.store.step === 2) {
          Text(`此操作仅注销当前登录的账号。本机保存的其他 ${this.store.otherAccountsPreservedCount} 个账号以及游客本地数据不会受到影响。`)
            .fontSize(14)
            .lineHeight(22)
            .fontColor(this.palette.inkSecond)
            .width('100%')

          Button('下一步：身份安全验证')
            .type(ButtonType.Capsule)
            .backgroundColor(this.palette.seal)
            .fontColor(this.palette.onSeal)
            .width('100%')
            .height(46)
            .onClick(() => {
              this.store.advanceFromNotice();
            })
        } else if (this.store.step === 3) {
          Text('请选择一种已绑定的可用安全方式接收注销验证码：')
            .fontSize(14)
            .fontColor(this.palette.inkSecond)
            .width('100%')

          if (!this.store.factorsChecked) {
            Button(this.store.loading ? '正在检查安全验证方式…' : '重新检查可用安全方式')
              .type(ButtonType.Capsule)
              .backgroundColor(this.palette.slot)
              .fontColor(this.palette.ink)
              .width('100%')
              .height(44)
              .enabled(!this.store.loading)
              .onClick(async () => {
                await this.store.loadUsableFactors();
              })
          } else if (!this.store.emailUsable && !this.store.phoneUsable) {
            Text('当前账号暂未绑定可用的邮箱或手机验证方式，请先在「账户与安全」绑定可用安全方式后再申请注销。')
              .fontSize(13)
              .lineHeight(20)
              .fontColor(this.palette.seal)
              .width('100%')
          } else {
            Flex({ wrap: FlexWrap.Wrap }) {
              if (this.store.emailUsable) {
                Button(this.store.loading && this.store.selectedChannel === 'email' ? '正在发送…' : '发送到绑定邮箱')
                  .type(ButtonType.Capsule)
                  .backgroundColor(this.palette.seal)
                  .fontColor(this.palette.onSeal)
                  .constraintSize({ minWidth: 140 })
                  .flexGrow(1)
                  .height(44)
                  .margin({ right: 10, bottom: 8 })
                  .enabled(!this.store.loading)
                  .onClick(async () => {
                    await this.store.sendReauthChallenge('email');
                  })
              }
              if (this.store.phoneUsable) {
                Button(this.store.loading && this.store.selectedChannel === 'phone' ? '正在发送…' : '发送到绑定手机')
                  .type(ButtonType.Capsule)
                  .backgroundColor(this.store.emailUsable ? this.palette.slot : this.palette.seal)
                  .fontColor(this.store.emailUsable ? this.palette.ink : this.palette.onSeal)
                  .constraintSize({ minWidth: 140 })
                  .flexGrow(1)
                  .height(44)
                  .margin({ bottom: 8 })
                  .enabled(!this.store.loading)
                  .onClick(async () => {
                    await this.store.sendReauthChallenge('phone');
                  })
              }
            }
            .width('100%')
          }
        } else if (this.store.step === 4) {
          Text(`安全验证码已发送至 ${this.store.maskedTarget}`)
            .fontSize(13)
            .fontColor(this.palette.inkSecond)
            .width('100%')

          TextInput({ placeholder: '输入 6 位安全验证码', text: this.store.verifyCodeInput })
            .height(46)
            .borderRadius(HARMONY_RADII.inputFieldVp)
            .backgroundColor(this.palette.slot)
            .fontColor(this.palette.ink)
            .placeholderColor(this.palette.inkThird)
            .caretColor(this.palette.seal)
            .padding({ left: 16, right: 16 })
            .onChange((v: string) => {
              this.store.verifyCodeInput = v;
            })

          Button(this.store.loading ? '正在验证…' : '验证并进入最终确认')
            .type(ButtonType.Capsule)
            .backgroundColor(this.palette.seal)
            .fontColor(this.palette.onSeal)
            .width('100%')
            .height(46)
            .enabled(!this.store.loading)
            .onClick(async () => {
              await this.store.verifyReauthCode();
            })

          Row({ space: 16 }) {
            Text('重新发送验证码')
              .fontSize(12)
              .fontColor(this.store.loading ? this.palette.inkThird : this.palette.seal)
              .padding({ top: 6, bottom: 6 })
              .onClick(() => {
                if (!this.store.loading) {
                  this.store.sendReauthChallenge(this.store.selectedChannel);
                }
              })
            Text('更换验证方式')
              .fontSize(12)
              .fontColor(this.palette.inkSecond)
              .padding({ top: 6, bottom: 6 })
              .onClick(() => {
                this.store.goBackToChannelSelection();
              })
          }
          .width('100%')
        } else if (this.store.step === 5) {
          Row({ space: 10 }) {
            Checkbox({ name: 'confirm_delete' })
              .select(this.store.finalConfirmed)
              .selectedColor(this.palette.seal)
              .onChange((checked: boolean) => {
                this.store.finalConfirmed = checked;
              })
            Text('我已知晓注销账号不可撤销，确认永久删除当前账号。')
              .fontSize(13)
              .fontColor(this.palette.seal)
              .layoutWeight(1)
          }
          .width('100%')
          .padding({ top: 6, bottom: 6 })

          Button(this.store.loading ? '正在注销…' : '确认永久注销')
            .type(ButtonType.Capsule)
            .backgroundColor(this.palette.seal)
            .fontColor(this.palette.onSeal)
            .width('100%')
            .height(46)
            .enabled(!this.store.loading)
            .onClick(async () => {
              const ok = await this.store.executeAccountDeletion();
              if (ok) {
                ArtVennHaptics.trigger('success');
              }
            })
        } else {
          Text(`当前账号已注销（时间：${this.store.deletedAt}）。本机其他 ${this.store.otherAccountsPreservedCount} 个已保存账号保持完好。`)
            .fontSize(14)
            .lineHeight(22)
            .fontColor(this.palette.ink)
            .width('100%')

          Button('完成')
            .type(ButtonType.Capsule)
            .backgroundColor(this.palette.slot)
            .fontColor(this.palette.ink)
            .width('100%')
            .height(44)
            .onClick(() => {
              this.onFinished();
            })
        }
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
