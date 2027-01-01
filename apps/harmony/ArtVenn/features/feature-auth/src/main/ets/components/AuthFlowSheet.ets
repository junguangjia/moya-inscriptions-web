import {
  ART_VENN_WINDOW_INSETS,
  ArtVennFontRegistry,
  ArtVennHaptics,
  ArtVennPersonalSeal,
  ArtVennWoodenPlaque,
  HARMONY_RADII,
  HARMONY_SPACING,
  HarmonyPalette,
  resolveHarmonyPalette
} from '@artvenn/design-system';
import { AuthChannel, PasswordIdentifierChannel } from '@artvenn/core-model';
import { AuthFlowStore } from '../state/AuthFlowStore';

const STUDIO_SUFFIX_CHOICES: ReadonlyArray<string> = [
  '斋', '堂', '轩', '馆', '阁', '庐', '山房', '书屋'
];

/**
 * Restrained One-Thing-Per-Page Authentication & Registration (`StepPage` — Section G.6 / ArtVenn v0.3):
 * - Top-left `28fp` Song step title + subtitle paired at top-right with one vertical `32fp` Song
 *   *Analects* `MottoLine` per step (`志于道` -> `据于德` -> `依于仁` -> `游于艺` + carved `52×52vp` `ArtVennPersonalSeal`).
 * - Cream `FieldGroup` container (`24vp` continuous radius, `52vp` min row height, `78vp` left label column,
 *   reserved `18vp` `FieldNote` error slot underneath so errors never shift buttons).
 * - `6`-cell `Color.raised` rounded OTP `CodeField` (`height: 56vp`, `14vp` radius) with blinking seal-red caret,
 *   auto-submitting immediately on the 6th digit, and 5-keyframe horizontal error shake.
 * - Live `SignaturePreview` (`56vp` circular avatar + nickname + `ArtVennWoodenPlaque` + suffix picker) on `完善资料`.
 */
@ComponentV2
export struct AuthFlowSheet {
  @Param @Require store: AuthFlowStore;
  @Param isDark: boolean = false;
  @Param onOpenPolicy: (path: string) => void = () => {};
  @Param onComplete: () => void = () => {};

  @Local private codeShakeOffsetX: number = 0;
  @Local private caretVisible: boolean = true;
  private caretTimerId: number = -1;
  private shakeTimerIds: number[] = [];
  private autoSubmittingCode: boolean = false;

  @Computed
  get palette(): HarmonyPalette {
    return resolveHarmonyPalette(this.isDark);
  }

  @Computed
  get liveStudioPlaqueText(): string {
    const base = this.store.studioBaseInput.trim();
    if (base.length === 0) {
      return '';
    }
    const suffix = this.store.studioSuffixInput.trim();
    return suffix.length > 0 ? `${base}${suffix}` : `${base}斋`;
  }

  @Computed
  get liveSealSeedText(): string {
    if (this.liveStudioPlaqueText.length > 0) {
      return this.liveStudioPlaqueText;
    }
    const name = this.store.displayNameInput.trim();
    return name.length > 0 ? name : '由于艺';
  }

  aboutToAppear(): void {
    this.syncCaretTimer();
  }

  aboutToDisappear(): void {
    this.stopCaretTimer();
    this.clearShakeTimers();
    this.store.resetFlow('choose_method');
  }

  @Monitor('store.step')
  onAuthStepChanged(): void {
    this.syncCaretTimer();
  }

  private syncCaretTimer(): void {
    if (this.store.step === 'verify_code') {
      if (this.caretTimerId < 0) {
        this.caretVisible = true;
        this.caretTimerId = setInterval(() => {
          this.caretVisible = !this.caretVisible;
        }, 520);
      }
    } else {
      this.stopCaretTimer();
    }
  }

  private stopCaretTimer(): void {
    if (this.caretTimerId >= 0) {
      clearInterval(this.caretTimerId);
      this.caretTimerId = -1;
    }
  }

  private clearShakeTimers(): void {
    for (let i = 0; i < this.shakeTimerIds.length; i++) {
      clearTimeout(this.shakeTimerIds[i]);
    }
    this.shakeTimerIds = [];
  }

  private triggerCodeErrorShake(): void {
    ArtVennHaptics.trigger('error');
    this.clearShakeTimers();
    const keyframes: ReadonlyArray<number> = [-8, 7, -4, 3, 0];
    for (let i = 0; i < keyframes.length; i++) {
      const targetX = keyframes[i];
      const tid = setTimeout(() => {
        this.codeShakeOffsetX = targetX;
      }, i * 65);
      this.shakeTimerIds.push(tid);
    }
  }

  private async verifyOtpAndHandleResult(): Promise<void> {
    if (this.autoSubmittingCode || this.store.loading) {
      return;
    }
    this.autoSubmittingCode = true;
    const ok = await this.store.submitVerifyCode();
    this.autoSubmittingCode = false;
    if (ok && this.store.step === 'choose_method') {
      ArtVennHaptics.trigger('success');
      this.onComplete();
    } else if (!ok) {
      this.triggerCodeErrorShake();
    }
  }

  @Builder
  StepHeaderWithMotto(title: string, subtitle: string, motto: string, showPersonalSeal: boolean) {
    Row({ space: 16 }) {
      Column({ space: 6 }) {
        Text(title)
          .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
          .fontSize(28)
          .lineHeight(36)
          .fontColor(this.palette.ink)
          .width('100%')

        Text(subtitle)
          .fontSize(14)
          .lineHeight(20)
          .fontColor(this.palette.inkSecond)
          .width('100%')
      }
      .layoutWeight(1)
      .alignItems(HorizontalAlign.Start)

      if (showPersonalSeal) {
        Column({ space: 6 }) {
          ArtVennPersonalSeal({
            label: this.liveSealSeedText,
            sizeVp: 54,
            isDark: this.isDark
          })
          Text('新刻名印')
            .fontSize(10)
            .fontColor(this.palette.inkThird)
        }
        .alignItems(HorizontalAlign.Center)
      } else {
        // Top-right vertical 32fp Song Analects MottoLine (`志于道` / `据于德` / `依于仁` / `游于艺`)
        Text(motto.split('').join('\n'))
          .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
          .fontSize(28)
          .lineHeight(34)
          .fontColor(this.palette.inkSecond)
          .opacity(0.75)
          .textAlign(TextAlign.Center)
          .padding({ left: 8, right: 4 })
      }
    }
    .width('100%')
    .alignItems(VerticalAlign.Top)
  }

  @Builder
  ReservedFieldNote() {
    Row() {
      if (this.store.errorMessage.length > 0) {
        Text(this.store.errorMessage)
          .fontSize(12)
          .fontColor(this.palette.seal)
          .maxLines(2)
      } else if (this.store.infoMessage.length > 0) {
        Text(this.store.infoMessage)
          .fontSize(12)
          .fontColor(this.palette.inkSecond)
          .maxLines(2)
      }
    }
    .width('100%')
    .constraintSize({ minHeight: 20 })
    .padding({ left: 6, right: 6 })
  }

  @Builder
  ChannelPill(channel: AuthChannel, label: string, enabled: boolean) {
    Text(label)
      .fontSize(13)
      .fontWeight(this.store.selectedChannel === channel && enabled ? FontWeight.Medium : FontWeight.Normal)
      .fontColor(
        !enabled
          ? this.palette.inkDisabled
          : this.store.selectedChannel === channel
            ? this.palette.onSeal
            : this.palette.inkSecond
      )
      .padding({ left: 14, right: 14, top: 8, bottom: 8 })
      .borderRadius(HARMONY_RADII.filterCellVp)
      .backgroundColor(this.store.selectedChannel === channel && enabled ? this.palette.seal : this.palette.grouped)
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
      .fontSize(13)
      .fontWeight(this.store.passwordChannel === channel ? FontWeight.Medium : FontWeight.Normal)
      .fontColor(this.store.passwordChannel === channel ? this.palette.onSeal : this.palette.inkSecond)
      .padding({ left: 12, right: 12, top: 7, bottom: 7 })
      .borderRadius(HARMONY_RADII.filterCellVp)
      .backgroundColor(this.store.passwordChannel === channel ? this.palette.seal : this.palette.grouped)
      .onClick(() => {
        ArtVennHaptics.trigger('selection_tick');
        this.store.passwordChannel = channel;
      })
  }

  @Builder
  SixCellOtpField() {
    Stack({ alignContent: Alignment.Center }) {
      // 6 visual Color.raised rounded digit cells with blinking seal-red Caret
      Row({ space: 8 }) {
        ForEach([0, 1, 2, 3, 4, 5], (cellIdx: number) => {
          Stack({ alignContent: Alignment.Center }) {
            if (cellIdx < this.store.verifyCodeInput.length) {
              Text(this.store.verifyCodeInput.charAt(cellIdx))
                .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                .fontSize(28)
                .fontColor(this.store.errorMessage.length > 0 ? this.palette.inkThird : this.palette.ink)
            } else if (cellIdx === this.store.verifyCodeInput.length && this.caretVisible) {
              Column()
                .width(2)
                .height(26)
                .borderRadius(1)
                .backgroundColor(this.palette.seal)
            }
          }
          .layoutWeight(1)
          .height(58)
          .borderRadius(14)
          .backgroundColor(this.palette.raised)
          .border({
            width: cellIdx === this.store.verifyCodeInput.length ? 1.2 : 0.6,
            color: cellIdx === this.store.verifyCodeInput.length ? this.palette.seal : this.palette.borderRule
          })
        }, (cellIdx: number) => `otp_cell_${cellIdx}`)
      }
      .width('100%')

      // Overlaid transparent TextInput capturing system keyboard, paste, & SMS/email autofill
      TextInput({ text: this.store.verifyCodeInput, placeholder: '' })
        .type(InputType.Number)
        .maxLength(6)
        .width('100%')
        .height(58)
        .opacity(0.02)
        .caretColor(Color.Transparent)
        .backgroundColor(Color.Transparent)
        .onChange((raw: string) => {
          let digitsOnly = '';
          for (let i = 0; i < raw.length && digitsOnly.length < 6; i++) {
            const c = raw.charCodeAt(i);
            if (c >= 48 && c <= 57) {
              digitsOnly += raw.charAt(i);
            }
          }
          this.store.errorMessage = '';
          this.store.verifyCodeInput = digitsOnly;
          if (digitsOnly.length === 6) {
            this.verifyOtpAndHandleResult();
          }
        })
    }
    .width('100%')
    .translate({ x: this.codeShakeOffsetX, y: 0 })
    .animation({ duration: 60, curve: Curve.Sharp })
  }

  build() {
    Scroll() {
      Column({ space: 18 }) {
        if (this.store.productAccess?.access === 'restricted') {
          Text('当前账号暂未开放访问。')
            .fontSize(12)
            .fontColor(this.palette.seal)
            .padding(12)
            .width('100%')
            .borderRadius(12)
            .backgroundColor(this.palette.sealWash)
        } else if (this.store.productAccess?.mode === 'closed_beta') {
          Text('当前处于内测阶段，部分功能需登录后访问。')
            .fontSize(12)
            .fontColor(this.palette.inkSecond)
            .padding(12)
            .width('100%')
            .borderRadius(12)
            .backgroundColor(this.palette.grouped)
        }

        if (this.store.step === 'choose_method' || this.store.step === 'challenge_input') {
          this.StepHeaderWithMotto(
            '由于艺',
            '浏览碑帖与时间轴无需账号；题跋、收藏与发布请先登录。',
            '志于道',
            false
          )

          Flex({ wrap: FlexWrap.Wrap }) {
            Column() {
              this.ChannelPill('email', '邮箱验证', this.store.capabilities?.email.available ?? true)
            }
            .margin({ right: 8, bottom: 6 })
            Column() {
              this.ChannelPill('phone', '手机验证', this.store.capabilities?.phone.available ?? false)
            }
            .margin({ bottom: 6 })
          }
          .width('100%')

          // Cream FieldGroup container (`24vp` continuous radius)
          Column() {
            Row() {
              Text(this.store.selectedChannel === 'phone' ? '手机号' : '邮箱')
                .fontSize(15)
                .fontColor(this.palette.inkSecond)
                .constraintSize({ minWidth: 78 })
                .maxLines(1)
                .padding({ right: 8 })
              TextInput({
                placeholder: this.store.selectedChannel === 'phone' ? '输入手机号码' : 'name@example.com',
                text: this.store.identifierInput
              })
                .layoutWeight(1)
                .height(52)
                .fontSize(15)
                .fontColor(this.palette.ink)
                .placeholderColor(this.palette.inkThird)
                .caretColor(this.palette.seal)
                .backgroundColor(Color.Transparent)
                .onChange((v: string) => {
                  this.store.identifierInput = v;
                })
            }
            .width('100%')
            .padding({ left: 16, right: 12 })

            if (this.store.capabilities?.registration?.invitationRequired === true) {
              Divider().color(this.palette.borderRule).margin({ left: 16 })
              Row() {
                Text('邀请码')
                  .fontSize(15)
                  .fontColor(this.palette.inkSecond)
                  .constraintSize({ minWidth: 78 })
                  .maxLines(1)
                  .padding({ right: 8 })
                TextInput({ placeholder: '新注册填写邀请码', text: this.store.invitationCodeInput })
                  .layoutWeight(1)
                  .height(52)
                  .fontSize(15)
                  .fontColor(this.palette.ink)
                  .placeholderColor(this.palette.inkThird)
                  .caretColor(this.palette.seal)
                  .backgroundColor(Color.Transparent)
                  .onChange((v: string) => {
                    this.store.invitationCodeInput = v;
                  })
              }
              .width('100%')
              .padding({ left: 16, right: 12 })
            }
          }
          .width('100%')
          .borderRadius(24)
          .backgroundColor(this.palette.grouped)

          this.ReservedFieldNote()

          Button(this.store.loading ? '正在发送…' : '继续')
            .type(ButtonType.Capsule)
            .backgroundColor(this.palette.seal)
            .fontColor(this.palette.onSeal)
            .fontSize(16)
            .fontWeight(FontWeight.Medium)
            .width('100%')
            .height(48)
            .enabled(!this.store.loading)
            .onClick(async () => {
              ArtVennHaptics.trigger('selection_tick');
              await this.store.sendChallenge('sign_in');
            })

          Flex({ wrap: FlexWrap.Wrap, justifyContent: FlexAlign.SpaceBetween, alignItems: ItemAlign.Center }) {
            Text('密码登录')
              .fontSize(14)
              .fontColor(this.palette.inkSecond)
              .padding({ top: 8, bottom: 8, right: 8 })
              .enabled(!this.store.loading)
              .onClick(() => {
                this.store.errorMessage = '';
                this.store.challengePurpose = 'sign_in';
                this.store.step = 'password_login';
              })

            Text('注册新账号')
              .fontSize(14)
              .fontColor(this.store.loading ? this.palette.inkThird : this.palette.inkSecond)
              .padding({ top: 8, bottom: 8, left: 4, right: 4 })
              .enabled(!this.store.loading)
              .onClick(async () => {
                if (this.store.loading) return;
                await this.store.sendChallenge('register');
              })

            Text('忘记密码')
              .fontSize(14)
              .fontColor(this.palette.inkThird)
              .padding({ top: 8, bottom: 8, left: 8 })
              .enabled(!this.store.loading)
              .onClick(async () => {
                if (this.store.loading) return;
                await this.store.sendChallenge('password_reset');
              })
          }
          .width('100%')
          .padding({ top: 4 })
        } else if (this.store.step === 'verify_code') {
          this.StepHeaderWithMotto(
            '填写验证码',
            `已向 ${this.store.identifierInput || '你的账号'} 发送 6 位验证码，输满即自动核验。`,
            '据于德',
            false
          )

          this.SixCellOtpField()

          this.ReservedFieldNote()

          Button(this.store.loading ? '正在核验…' : '核验并继续')
            .type(ButtonType.Capsule)
            .backgroundColor(this.palette.seal)
            .fontColor(this.palette.onSeal)
            .width('100%')
            .height(48)
            .enabled(!this.store.loading)
            .onClick(async () => {
              await this.verifyOtpAndHandleResult();
            })

          Row({ space: 18 }) {
            Text('重新发送')
              .fontSize(14)
              .fontColor(this.store.loading ? this.palette.inkThird : this.palette.seal)
              .enabled(!this.store.loading)
              .onClick(async () => {
                if (this.store.loading) return;
                await this.store.sendChallenge(this.store.challengePurpose);
              })
            Blank()
            Text('返回修改账号')
              .fontSize(14)
              .fontColor(this.palette.inkSecond)
              .enabled(!this.store.loading)
              .onClick(() => {
                this.store.errorMessage = '';
                this.store.challengePurpose = 'sign_in';
                this.store.step = 'choose_method';
              })
          }
          .width('100%')
        } else if (this.store.step === 'password_login') {
          this.StepHeaderWithMotto(
            '输入密码',
            '支持邮箱、手机号或用户名登录。',
            '依于仁',
            false
          )

          Flex({ wrap: FlexWrap.Wrap }) {
            Column() {
              this.PasswordChannelPill('email', '邮箱')
            }
            .margin({ right: 8, bottom: 6 })
            Column() {
              this.PasswordChannelPill('phone', '手机')
            }
            .margin({ right: 8, bottom: 6 })
            Column() {
              this.PasswordChannelPill('handle', '用户名')
            }
            .margin({ bottom: 6 })
          }
          .width('100%')

          Column() {
            Row() {
              Text('账号')
                .fontSize(15)
                .fontColor(this.palette.inkSecond)
                .constraintSize({ minWidth: 78 })
                .maxLines(1)
                .padding({ right: 8 })
              TextInput({ placeholder: '输入账号标识', text: this.store.identifierInput })
                .layoutWeight(1)
                .height(52)
                .fontSize(15)
                .fontColor(this.palette.ink)
                .placeholderColor(this.palette.inkThird)
                .caretColor(this.palette.seal)
                .backgroundColor(Color.Transparent)
                .onChange((v: string) => {
                  this.store.identifierInput = v;
                })
            }
            .width('100%')
            .padding({ left: 16, right: 12 })

            Divider().color(this.palette.borderRule).margin({ left: 16 })

            Row() {
              Text('密码')
                .fontSize(15)
                .fontColor(this.palette.inkSecond)
                .constraintSize({ minWidth: 78 })
                .maxLines(1)
                .padding({ right: 8 })
              TextInput({ placeholder: '输入登录密码', text: this.store.passwordInput })
                .type(InputType.Password)
                .layoutWeight(1)
                .height(52)
                .fontSize(15)
                .fontColor(this.palette.ink)
                .placeholderColor(this.palette.inkThird)
                .caretColor(this.palette.seal)
                .backgroundColor(Color.Transparent)
                .onChange((v: string) => {
                  this.store.passwordInput = v;
                })
            }
            .width('100%')
            .padding({ left: 16, right: 12 })
          }
          .width('100%')
          .borderRadius(24)
          .backgroundColor(this.palette.grouped)

          this.ReservedFieldNote()

          Button(this.store.loading ? '正在登录…' : '登录')
            .type(ButtonType.Capsule)
            .backgroundColor(this.palette.seal)
            .fontColor(this.palette.onSeal)
            .fontSize(16)
            .fontWeight(FontWeight.Medium)
            .width('100%')
            .height(48)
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
        } else if (this.store.step === 'register') {
          this.StepHeaderWithMotto(
            '完善资料',
            '名号与斋号将镌入你的个人朱印与木质斋牌。',
            '游于艺',
            true
          )

          // Live SignaturePreview (`Avatar` + `Nickname` + `ArtVennWoodenPlaque`)
          Row({ space: 14 }) {
            Row() {
              Text((this.store.displayNameInput.trim() || '书').slice(0, 1))
                .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                .fontSize(22)
                .fontColor(this.palette.ink)
            }
            .width(56)
            .height(56)
            .borderRadius(28)
            .backgroundColor(this.palette.slot)
            .justifyContent(FlexAlign.Center)

            Column({ space: 6 }) {
              Row({ space: 8 }) {
                Text(this.store.displayNameInput.trim() || '你的名号')
                  .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                  .fontSize(19)
                  .fontColor(this.palette.ink)
                  .flexShrink(1)
                  .maxLines(1)
                  .textOverflow({ overflow: TextOverflow.Ellipsis })
                if (this.liveStudioPlaqueText.length > 0) {
                  ArtVennWoodenPlaque({ studioName: this.liveStudioPlaqueText })
                }
              }
              .width('100%')
              Text('落款与主页木牌实时预览')
                .fontSize(12)
                .fontColor(this.palette.inkThird)
            }
            .alignItems(HorizontalAlign.Start)
            .layoutWeight(1)
          }
          .width('100%')
          .padding(14)
          .borderRadius(18)
          .backgroundColor(this.palette.raised)
          .border({ width: 0.5, color: this.palette.borderRule })

          Column() {
            Row() {
              Text('昵称')
                .fontSize(15)
                .fontColor(this.palette.inkSecond)
                .constraintSize({ minWidth: 78 })
                .maxLines(1)
                .padding({ right: 8 })
              TextInput({ placeholder: '必填', text: this.store.displayNameInput })
                .layoutWeight(1)
                .height(52)
                .fontSize(15)
                .fontColor(this.palette.ink)
                .placeholderColor(this.palette.inkThird)
                .caretColor(this.palette.seal)
                .backgroundColor(Color.Transparent)
                .onChange((v: string) => {
                  this.store.displayNameInput = v;
                })
            }
            .width('100%')
            .padding({ left: 16, right: 12 })

            Divider().color(this.palette.borderRule).margin({ left: 16 })

            Row() {
              Text('斋号')
                .fontSize(15)
                .fontColor(this.palette.inkSecond)
                .constraintSize({ minWidth: 78 })
                .maxLines(1)
                .padding({ right: 8 })
              TextInput({ placeholder: '选填主体（1–5 字）', text: this.store.studioBaseInput })
                .layoutWeight(1)
                .height(52)
                .fontSize(15)
                .fontColor(this.palette.ink)
                .placeholderColor(this.palette.inkThird)
                .caretColor(this.palette.seal)
                .backgroundColor(Color.Transparent)
                .onChange((v: string) => {
                  this.store.studioBaseInput = v;
                })
              TextInput({ placeholder: '斋', text: this.store.studioSuffixInput })
                .width(64)
                .height(38)
                .fontSize(14)
                .fontColor(this.palette.ink)
                .placeholderColor(this.palette.inkThird)
                .textAlign(TextAlign.Center)
                .borderRadius(10)
                .backgroundColor(this.palette.raised)
                .onChange((v: string) => {
                  this.store.studioSuffixInput = v;
                })
            }
            .width('100%')
            .padding({ left: 16, right: 12 })

            Divider().color(this.palette.borderRule).margin({ left: 16 })

            Row() {
              Text('密码')
                .fontSize(15)
                .fontColor(this.palette.inkSecond)
                .constraintSize({ minWidth: 78 })
                .maxLines(1)
                .padding({ right: 8 })
              TextInput({ placeholder: '选填（6–20 位含大写字母和数字）', text: this.store.registerPasswordInput })
                .type(InputType.Password)
                .layoutWeight(1)
                .height(52)
                .fontSize(15)
                .fontColor(this.palette.ink)
                .placeholderColor(this.palette.inkThird)
                .caretColor(this.palette.seal)
                .backgroundColor(Color.Transparent)
                .onChange((v: string) => {
                  this.store.registerPasswordInput = v;
                })
            }
            .width('100%')
            .padding({ left: 16, right: 12 })
          }
          .width('100%')
          .borderRadius(24)
          .backgroundColor(this.palette.grouped)

          // Quick traditional studio suffix chips (`斋 / 堂 / 轩 / 馆 / 阁 / 庐 / 山房 / 书屋`)
          Scroll() {
            Row({ space: 6 }) {
              ForEach(STUDIO_SUFFIX_CHOICES.slice(), (sfx: string) => {
                Text(sfx)
                  .fontSize(12)
                  .fontColor(this.store.studioSuffixInput === sfx ? this.palette.onSeal : this.palette.inkSecond)
                  .padding({ left: 11, right: 11, top: 5, bottom: 5 })
                  .borderRadius(8)
                  .backgroundColor(this.store.studioSuffixInput === sfx ? this.palette.seal : this.palette.grouped)
                  .onClick(() => {
                    ArtVennHaptics.trigger('selection_tick');
                    this.store.studioSuffixInput = sfx;
                  })
              }, (sfx: string) => `sfx_${sfx}`)
            }
          }
          .scrollable(ScrollDirection.Horizontal)
          .scrollBar(BarState.Off)
          .width('100%')

          Row({ space: 10 }) {
            Checkbox({ name: 'agreement' })
              .select(this.store.agreementAccepted)
              .selectedColor(this.palette.seal)
              .onChange((checked: boolean) => {
                this.store.agreementAccepted = checked;
              })
            Flex({ wrap: FlexWrap.Wrap, alignItems: ItemAlign.Center }) {
              Text('已阅读并同意')
                .fontSize(12)
                .fontColor(this.palette.inkSecond)
                .margin({ right: 4 })
              Text('服务条款')
                .fontSize(12)
                .fontColor(this.palette.seal)
                .padding({ top: 6, bottom: 6, right: 4 })
                .onClick(() => {
                  this.onOpenPolicy('/policies/terms');
                })
              Text('与')
                .fontSize(12)
                .fontColor(this.palette.inkSecond)
                .margin({ right: 4 })
              Text('隐私政策')
                .fontSize(12)
                .fontColor(this.palette.seal)
                .padding({ top: 6, bottom: 6 })
                .onClick(() => {
                  this.onOpenPolicy('/policies/privacy');
                })
            }
            .layoutWeight(1)
          }
          .width('100%')
          .alignItems(VerticalAlign.Center)

          this.ReservedFieldNote()

          Button(this.store.loading ? '正在创建…' : '落印加入')
            .type(ButtonType.Capsule)
            .backgroundColor(this.palette.seal)
            .fontColor(this.palette.onSeal)
            .fontSize(16)
            .fontWeight(FontWeight.Medium)
            .width('100%')
            .height(48)
            .enabled(!this.store.loading)
            .onClick(async () => {
              const ok = await this.store.submitRegistration();
              if (ok) {
                ArtVennHaptics.trigger('rigid_send_or_stamp');
                this.onComplete();
              }
            })
        } else if (this.store.step === 'reset_password') {
          this.StepHeaderWithMotto(
            '设置新密码',
            '新密码 6–20 位，需包含至少一个大写字母与数字。',
            '依于仁',
            false
          )

          Column() {
            Row() {
              Text('新密码')
                .fontSize(15)
                .fontColor(this.palette.inkSecond)
                .constraintSize({ minWidth: 78 })
                .maxLines(1)
                .padding({ right: 8 })
              TextInput({ placeholder: '输入新密码', text: this.store.passwordInput })
                .type(InputType.Password)
                .layoutWeight(1)
                .height(52)
                .fontSize(15)
                .fontColor(this.palette.ink)
                .placeholderColor(this.palette.inkThird)
                .caretColor(this.palette.seal)
                .backgroundColor(Color.Transparent)
                .onChange((v: string) => {
                  this.store.passwordInput = v;
                })
            }
            .width('100%')
            .padding({ left: 16, right: 12 })
          }
          .width('100%')
          .borderRadius(24)
          .backgroundColor(this.palette.grouped)

          this.ReservedFieldNote()

          Button(this.store.loading ? '正在提交…' : '确认重置')
            .type(ButtonType.Capsule)
            .backgroundColor(this.palette.seal)
            .fontColor(this.palette.onSeal)
            .width('100%')
            .height(48)
            .enabled(!this.store.loading)
            .onClick(async () => {
              await this.store.submitPasswordReset();
            })
        }
      }
      .constraintSize({ maxWidth: 520 })
      .padding({
        left: HARMONY_SPACING.sideMarginVp,
        right: HARMONY_SPACING.sideMarginVp,
        top: 14,
        bottom: ART_VENN_WINDOW_INSETS.standaloneBottomPadVp + 24
      })
    }
    .width('100%')
    .height('100%')
    .backgroundColor(this.palette.paper)
  }
}
