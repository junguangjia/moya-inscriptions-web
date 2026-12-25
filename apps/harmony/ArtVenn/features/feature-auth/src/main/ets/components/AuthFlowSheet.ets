import {
  ArtVennFontRegistry,
  ArtVennHaptics,
  HARMONY_RADII,
  HARMONY_SPACING,
  HarmonyPalette,
  resolveHarmonyPalette
} from '@artvenn/design-system';
import { AuthChannel, PasswordIdentifierChannel } from '@artvenn/core-model';
import { AuthFlowStore } from '../state/AuthFlowStore';

/**
 * Restrained one-thing-per-page authentication & registration surface (HD2 / HM07).
 * Uses Xuan paper ground, single seal-red finishing verb, and hosted Web `/policies/*` links.
 */
@ComponentV2
export struct AuthFlowSheet {
  @Param @Require store: AuthFlowStore;
  @Param isDark: boolean = false;
  @Param onOpenPolicy: (path: string) => void = () => {};
  @Param onComplete: () => void = () => {};

  @Computed
  get palette(): HarmonyPalette {
    return resolveHarmonyPalette(this.isDark);
  }

  @Builder
  ChannelPill(channel: AuthChannel, label: string, enabled: boolean) {
    Text(label)
      .fontSize(13)
      .fontColor(
        !enabled
          ? this.palette.inkDisabled
          : this.store.selectedChannel === channel
            ? this.palette.seal
            : this.palette.inkSecond
      )
      .padding({ left: 14, right: 14, top: 8, bottom: 8 })
      .borderRadius(HARMONY_RADII.filterCellVp)
      .backgroundColor(this.store.selectedChannel === channel && enabled ? this.palette.sealWash : this.palette.grouped)
      .border({
        width: 0.7,
        color: this.store.selectedChannel === channel && enabled ? this.palette.seal : this.palette.borderRule
      })
      .onClick(() => {
        if (enabled) {
          ArtVennHaptics.trigger('selection_tick');
          this.store.selectedChannel = channel;
        }
      })
  }

  @Builder
  PasswordChannelPill(channel: PasswordIdentifierChannel, label: string) {
    Text(label)
      .fontSize(12)
      .fontColor(this.store.passwordChannel === channel ? this.palette.seal : this.palette.inkSecond)
      .padding({ left: 10, right: 10, top: 6, bottom: 6 })
      .borderRadius(HARMONY_RADII.filterCellVp)
      .backgroundColor(this.store.passwordChannel === channel ? this.palette.sealWash : this.palette.grouped)
      .onClick(() => {
        ArtVennHaptics.trigger('selection_tick');
        this.store.passwordChannel = channel;
      })
  }

  build() {
    Scroll() {
      Column({ space: 20 }) {
        if (this.store.productAccess?.access === 'restricted') {
          Text('当前账号暂未开放访问。')
            .fontSize(12)
            .fontColor(this.palette.seal)
            .padding(12)
            .width('100%')
            .backgroundColor(this.palette.sealWash)
            .border({ width: 0.6, color: this.palette.seal })
        } else if (this.store.productAccess?.mode === 'closed_beta') {
          Text('当前处于内测阶段，部分功能需登录后访问。')
            .fontSize(12)
            .fontColor(this.palette.inkSecond)
            .padding(12)
            .width('100%')
            .backgroundColor(this.palette.grouped)
            .border({ width: 0.6, color: this.palette.borderRule })
        }

        if (this.store.errorMessage.length > 0) {
          Text(this.store.errorMessage)
            .fontSize(13)
            .fontColor(this.palette.seal)
            .width('100%')
        } else if (this.store.infoMessage.length > 0) {
          Text(this.store.infoMessage)
            .fontSize(13)
            .fontColor(this.palette.inkSecond)
            .width('100%')
        }

        if (this.store.step === 'choose_method' || this.store.step === 'challenge_input') {
          Text('登录或加入由于艺')
            .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
            .fontSize(24)
            .fontColor(this.palette.ink)
            .width('100%')

          Row({ space: 10 }) {
            this.ChannelPill('email', '邮箱验证', this.store.capabilities?.email.available ?? true)
            this.ChannelPill('phone', '手机验证', this.store.capabilities?.phone.available ?? false)
          }
          .width('100%')

          TextInput({
            placeholder: this.store.selectedChannel === 'phone' ? '输入手机号' : '输入邮箱地址',
            text: this.store.identifierInput
          })
            .height(46)
            .borderRadius(HARMONY_RADII.inputFieldVp)
            .backgroundColor(this.palette.slot)
            .fontColor(this.palette.ink)
            .placeholderColor(this.palette.inkThird)
            .padding({ left: 16, right: 16 })
            .onChange((v: string) => {
              this.store.identifierInput = v;
            })

          if (this.store.capabilities?.registration?.invitationRequired === true) {
            TextInput({ placeholder: '邀请码（新注册填写）', text: this.store.invitationCodeInput })
              .height(44)
              .borderRadius(HARMONY_RADII.inputFieldVp)
              .backgroundColor(this.palette.slot)
              .fontColor(this.palette.ink)
              .placeholderColor(this.palette.inkThird)
              .padding({ left: 16, right: 16 })
              .onChange((v: string) => {
                this.store.invitationCodeInput = v;
              })
          }

          Button(this.store.loading ? '正在发送…' : '获取验证码')
            .type(ButtonType.Capsule)
            .backgroundColor(this.palette.seal)
            .fontColor(this.palette.onSeal)
            .width('100%')
            .height(46)
            .enabled(!this.store.loading)
            .onClick(async () => {
              ArtVennHaptics.trigger('selection_tick');
              await this.store.sendChallenge(this.store.challengePurpose);
            })

          Row({ space: 18 }) {
            Text('密码登录')
              .fontSize(14)
              .fontColor(this.palette.inkSecond)
              .onClick(() => {
                this.store.errorMessage = '';
                this.store.step = 'password_login';
              })

            Text('注册新账号')
              .fontSize(14)
              .fontColor(this.palette.inkSecond)
              .onClick(async () => {
                await this.store.sendChallenge('register');
              })

            Text('忘记密码')
              .fontSize(14)
              .fontColor(this.palette.inkThird)
              .onClick(async () => {
                await this.store.sendChallenge('password_reset');
              })
          }
          .width('100%')
          .justifyContent(FlexAlign.SpaceBetween)
          .padding({ top: 6 })
        } else if (this.store.step === 'password_login') {
          Text('密码登录')
            .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
            .fontSize(24)
            .fontColor(this.palette.ink)
            .width('100%')

          Row({ space: 8 }) {
            this.PasswordChannelPill('email', '邮箱')
            this.PasswordChannelPill('phone', '手机')
            this.PasswordChannelPill('handle', '用户名')
          }
          .width('100%')

          TextInput({ placeholder: '输入账号标识', text: this.store.identifierInput })
            .height(46)
            .borderRadius(HARMONY_RADII.inputFieldVp)
            .backgroundColor(this.palette.slot)
            .fontColor(this.palette.ink)
            .padding({ left: 16, right: 16 })
            .onChange((v: string) => {
              this.store.identifierInput = v;
            })

          TextInput({ placeholder: '输入密码', text: this.store.passwordInput })
            .type(InputType.Password)
            .height(46)
            .borderRadius(HARMONY_RADII.inputFieldVp)
            .backgroundColor(this.palette.slot)
            .fontColor(this.palette.ink)
            .padding({ left: 16, right: 16 })
            .onChange((v: string) => {
              this.store.passwordInput = v;
            })

          Button(this.store.loading ? '正在登录…' : '登录')
            .type(ButtonType.Capsule)
            .backgroundColor(this.palette.seal)
            .fontColor(this.palette.onSeal)
            .width('100%')
            .height(46)
            .enabled(!this.store.loading)
            .onClick(async () => {
              const ok = await this.store.submitPasswordSignIn();
              if (ok) {
                ArtVennHaptics.trigger('success');
                this.onComplete();
              }
            })

          Text('改用验证码登录')
            .fontSize(14)
            .fontColor(this.palette.inkSecond)
            .onClick(() => {
              this.store.errorMessage = '';
              this.store.step = 'choose_method';
            })
        } else if (this.store.step === 'verify_code') {
          Text('输入验证码')
            .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
            .fontSize(24)
            .fontColor(this.palette.ink)
            .width('100%')

          TextInput({ placeholder: '输入 6 位验证码', text: this.store.verifyCodeInput })
            .height(48)
            .borderRadius(HARMONY_RADII.inputFieldVp)
            .backgroundColor(this.palette.slot)
            .fontColor(this.palette.ink)
            .padding({ left: 16, right: 16 })
            .onChange((v: string) => {
              this.store.verifyCodeInput = v;
            })

          Button(this.store.loading ? '正在校验…' : '确认')
            .type(ButtonType.Capsule)
            .backgroundColor(this.palette.seal)
            .fontColor(this.palette.onSeal)
            .width('100%')
            .height(46)
            .enabled(!this.store.loading)
            .onClick(async () => {
              const ok = await this.store.submitVerifyCode();
              if (ok && this.store.step === 'choose_method') {
                ArtVennHaptics.trigger('success');
                this.onComplete();
              }
            })

          Row({ space: 16 }) {
            Text('重新发送')
              .fontSize(13)
              .fontColor(this.palette.seal)
              .onClick(async () => {
                await this.store.sendChallenge(this.store.challengePurpose);
              })
            Text('返回修改账号')
              .fontSize(13)
              .fontColor(this.palette.inkThird)
              .onClick(() => {
                this.store.step = 'choose_method';
              })
          }
          .width('100%')
        } else if (this.store.step === 'register') {
          Text('完善名号与斋号')
            .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
            .fontSize(24)
            .fontColor(this.palette.ink)
            .width('100%')

          TextInput({ placeholder: '昵称（必填）', text: this.store.displayNameInput })
            .height(46)
            .borderRadius(HARMONY_RADII.inputFieldVp)
            .backgroundColor(this.palette.slot)
            .fontColor(this.palette.ink)
            .padding({ left: 16, right: 16 })
            .onChange((v: string) => {
              this.store.displayNameInput = v;
            })

          Row({ space: 10 }) {
            TextInput({ placeholder: '斋号主体（选填，1-5字）', text: this.store.studioBaseInput })
              .height(44)
              .layoutWeight(2)
              .borderRadius(HARMONY_RADII.inputFieldVp)
              .backgroundColor(this.palette.slot)
              .fontColor(this.palette.ink)
              .padding({ left: 14, right: 14 })
              .onChange((v: string) => {
                this.store.studioBaseInput = v;
              })

            TextInput({ placeholder: '后缀（如 斋/书屋）', text: this.store.studioSuffixInput })
              .height(44)
              .layoutWeight(1)
              .borderRadius(HARMONY_RADII.inputFieldVp)
              .backgroundColor(this.palette.slot)
              .fontColor(this.palette.ink)
              .padding({ left: 12, right: 12 })
              .onChange((v: string) => {
                this.store.studioSuffixInput = v;
              })
          }
          .width('100%')

          TextInput({ placeholder: '设置密码（选填，至少 6 位含字母和数字）', text: this.store.registerPasswordInput })
            .type(InputType.Password)
            .height(46)
            .borderRadius(HARMONY_RADII.inputFieldVp)
            .backgroundColor(this.palette.slot)
            .fontColor(this.palette.ink)
            .padding({ left: 16, right: 16 })
            .onChange((v: string) => {
              this.store.registerPasswordInput = v;
            })

          Row({ space: 10 }) {
            Checkbox({ name: 'agreement' })
              .select(this.store.agreementAccepted)
              .selectedColor(this.palette.seal)
              .onChange((checked: boolean) => {
                this.store.agreementAccepted = checked;
              })
            Row({ space: 4 }) {
              Text('已阅读并同意').fontSize(12).fontColor(this.palette.inkSecond)
              Text('服务条款').fontSize(12).fontColor(this.palette.seal).onClick(() => {
                this.onOpenPolicy('/policies/terms');
              })
              Text('与').fontSize(12).fontColor(this.palette.inkSecond)
              Text('隐私政策').fontSize(12).fontColor(this.palette.seal).onClick(() => {
                this.onOpenPolicy('/policies/privacy');
              })
            }
          }
          .width('100%')

          Button(this.store.loading ? '正在创建…' : '完成注册')
            .type(ButtonType.Capsule)
            .backgroundColor(this.palette.seal)
            .fontColor(this.palette.onSeal)
            .width('100%')
            .height(46)
            .enabled(!this.store.loading)
            .onClick(async () => {
              const ok = await this.store.submitRegistration();
              if (ok) {
                ArtVennHaptics.trigger('success');
                this.onComplete();
              }
            })
        } else if (this.store.step === 'reset_password') {
          Text('重设密码')
            .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
            .fontSize(24)
            .fontColor(this.palette.ink)
            .width('100%')

          TextInput({ placeholder: '新密码（至少 6 位，含字母与数字）', text: this.store.passwordInput })
            .type(InputType.Password)
            .height(46)
            .borderRadius(HARMONY_RADII.inputFieldVp)
            .backgroundColor(this.palette.slot)
            .fontColor(this.palette.ink)
            .padding({ left: 16, right: 16 })
            .onChange((v: string) => {
              this.store.passwordInput = v;
            })

          Button(this.store.loading ? '正在提交…' : '确认重置')
            .type(ButtonType.Capsule)
            .backgroundColor(this.palette.seal)
            .fontColor(this.palette.onSeal)
            .width('100%')
            .height(46)
            .enabled(!this.store.loading)
            .onClick(async () => {
              await this.store.submitPasswordReset();
            })
        }
      }
      .padding({ left: HARMONY_SPACING.sideMarginVp, right: HARMONY_SPACING.sideMarginVp, top: 12, bottom: 36 })
    }
    .width('100%')
    .height('100%')
    .backgroundColor(this.palette.paper)
  }
}
