import {
  ART_VENN_WINDOW_INSETS,
  ArtVennFontRegistry,
  ArtVennHaptics,
  HARMONY_RADII,
  HARMONY_SPACING,
  HarmonyPalette,
  resolveHarmonyPalette
} from '@artvenn/design-system';
import { AppealSessionStore } from '../state/AppealSessionStore';

/** Restricted-account 30-minute Appeal Sign-In sheet (HD4 / H3). */
@ComponentV2
export struct AppealSignInSheet {
  @Param @Require store: AppealSessionStore;
  @Param isDark: boolean = false;
  @Param onSignedInForAppeal: () => void = () => {};

  @Local usePasswordMode: boolean = false;

  @Computed
  get palette(): HarmonyPalette {
    return resolveHarmonyPalette(this.isDark);
  }

  build() {
    Scroll() {
      Column({ space: 16 }) {
        Text('受限账号申诉专用登录')
          .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
          .fontSize(22)
          .fontColor(this.palette.ink)
          .width('100%')

        Text('申诉专用会话限时 30 分钟，仅用于查看处置通知与提交申诉，不会加入本机多账号切换器。')
          .fontSize(12)
          .lineHeight(18)
          .fontColor(this.palette.inkThird)
          .width('100%')

        if (this.store.errorMessage.length > 0) {
          Text(this.store.errorMessage).fontSize(13).fontColor(this.palette.seal).width('100%')
        } else if (this.store.statusMessage.length > 0) {
          Text(this.store.statusMessage).fontSize(13).fontColor(this.palette.inkSecond).width('100%')
        }

        if (this.store.activeProfile !== undefined) {
          Text(`当前申诉账号：${this.store.activeProfile.displayName}（@${this.store.activeProfile.handle}）`)
            .fontSize(14)
            .fontColor(this.palette.ink)
            .width('100%')

          Button('退出申诉专用会话')
            .type(ButtonType.Capsule)
            .backgroundColor(this.palette.slot)
            .fontColor(this.palette.ink)
            .width('100%')
            .height(44)
            .enabled(!this.store.loading)
            .onClick(async () => {
              await this.store.signOut();
            })
        } else {
          Row({ space: 8 }) {
            Text('邮箱')
              .fontSize(12)
              .fontWeight(this.store.channel === 'email' ? FontWeight.Medium : FontWeight.Normal)
              .fontColor(this.store.channel === 'email' ? this.palette.seal : this.palette.inkSecond)
              .padding({ left: 14, right: 14, top: 7, bottom: 7 })
              .borderRadius(HARMONY_RADII.capsuleVp)
              .backgroundColor(this.store.channel === 'email' ? this.palette.sealWash : this.palette.slot)
              .onClick(() => {
                if (this.store.challengeId.length === 0 && !this.store.loading) {
                  this.store.setChannel('email');
                }
              })
            Text('手机号')
              .fontSize(12)
              .fontWeight(this.store.channel === 'phone' ? FontWeight.Medium : FontWeight.Normal)
              .fontColor(this.store.channel === 'phone' ? this.palette.seal : this.palette.inkSecond)
              .padding({ left: 14, right: 14, top: 7, bottom: 7 })
              .borderRadius(HARMONY_RADII.capsuleVp)
              .backgroundColor(this.store.channel === 'phone' ? this.palette.sealWash : this.palette.slot)
              .onClick(() => {
                if (this.store.challengeId.length === 0 && !this.store.loading) {
                  this.store.setChannel('phone');
                }
              })
          }
          .width('100%')

          TextInput({
            placeholder: this.store.channel === 'phone' ? '输入受限账号手机号' : '输入受限账号邮箱',
            text: this.store.identifierInput
          })
            .height(46)
            .borderRadius(HARMONY_RADII.inputFieldVp)
            .backgroundColor(this.palette.slot)
            .fontColor(this.palette.ink)
            .placeholderColor(this.palette.inkThird)
            .caretColor(this.palette.seal)
            .padding({ left: 16, right: 16 })
            .enabled(this.store.challengeId.length === 0 && !this.store.loading)
            .onChange((v: string) => {
              this.store.identifierInput = v;
              if (v.indexOf('@') >= 0 && this.store.channel !== 'email') {
                this.store.setChannel('email');
              } else if (/^\+?[0-9\-\s]{6,20}$/.test(v.trim()) && this.store.channel !== 'phone') {
                this.store.setChannel('phone');
              }
            })

          if (this.usePasswordMode) {
            TextInput({ placeholder: '输入密码', text: this.store.passwordInput })
              .type(InputType.Password)
              .height(46)
              .borderRadius(HARMONY_RADII.inputFieldVp)
              .backgroundColor(this.palette.slot)
              .fontColor(this.palette.ink)
              .placeholderColor(this.palette.inkThird)
              .caretColor(this.palette.seal)
              .padding({ left: 16, right: 16 })
              .onChange((v: string) => {
                this.store.passwordInput = v;
              })

            Button(this.store.loading ? '正在验证…' : '进入申诉会话')
              .type(ButtonType.Capsule)
              .backgroundColor(this.palette.seal)
              .fontColor(this.palette.onSeal)
              .width('100%')
              .height(46)
              .enabled(!this.store.loading)
              .onClick(async () => {
                const ok = await this.store.signInWithPassword();
                if (ok) {
                  ArtVennHaptics.trigger('success');
                  this.onSignedInForAppeal();
                }
              })
          } else if (this.store.challengeId.length === 0) {
            Button(this.store.loading ? '正在发送…' : '获取申诉验证码')
              .type(ButtonType.Capsule)
              .backgroundColor(this.palette.seal)
              .fontColor(this.palette.onSeal)
              .width('100%')
              .height(46)
              .enabled(!this.store.loading)
              .onClick(async () => {
                await this.store.sendChallenge();
              })
          } else {
            TextInput({ placeholder: '输入 6 位申诉验证码', text: this.store.verifyCodeInput })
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

            Button(this.store.loading ? '正在进入…' : '确认进入申诉会话')
              .type(ButtonType.Capsule)
              .backgroundColor(this.palette.seal)
              .fontColor(this.palette.onSeal)
              .width('100%')
              .height(46)
              .enabled(!this.store.loading)
              .onClick(async () => {
                const ok = await this.store.verifyChallenge();
                if (ok) {
                  ArtVennHaptics.trigger('success');
                  this.onSignedInForAppeal();
                }
              })

            Row({ space: 16 }) {
              Text('重新发送')
                .fontSize(12)
                .fontColor(this.store.loading ? this.palette.inkThird : this.palette.seal)
                .padding({ top: 6, bottom: 6 })
                .onClick(() => {
                  if (!this.store.loading) {
                    this.store.sendChallenge();
                  }
                })
              Text('更换账号')
                .fontSize(12)
                .fontColor(this.palette.inkSecond)
                .padding({ top: 6, bottom: 6 })
                .onClick(() => {
                  if (!this.store.loading) {
                    this.store.resetChallenge();
                  }
                })
            }
            .width('100%')
          }

          Text(this.usePasswordMode ? '改用验证码验证' : '改用密码进入申诉')
            .fontSize(13)
            .fontColor(this.palette.inkSecond)
            .padding({ top: 10, bottom: 10, right: 12 })
            .onClick(() => {
              if (!this.store.loading) {
                this.usePasswordMode = !this.usePasswordMode;
                this.store.resetChallenge();
              }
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
