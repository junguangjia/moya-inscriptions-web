import {
  ART_VENN_WINDOW_INSETS,
  ArtVennFontRegistry,
  ArtVennHaptics,
  HARMONY_RADII,
  HARMONY_SPACING,
  HDS_CARD_RADIUS_VP,
  HarmonyPalette,
  HdsSectionHeader,
  resolveHarmonyPalette
} from '@artvenn/design-system';
import { AccountSessionSlot, AuthChannel, MAX_SIGNED_IN_ACCOUNTS } from '@artvenn/core-model';
import { AccountSecurityStore } from '../state/AccountSecurityStore';

/**
 * Pure HarmonyOS 6 HDS multi-account switcher (up to 3 hardware-encrypted slots)
 * and Email/Phone security factor management view inside 20 vp rounded grouped cards.
 */
@ComponentV2
export struct AccountSecurityScreen {
  @Param @Require store: AccountSecurityStore;
  @Param isDark: boolean = false;
  @Param onRequestAddAccount: () => void = () => {};

  @Computed
  get palette(): HarmonyPalette {
    return resolveHarmonyPalette(this.isDark);
  }

  @Builder
  FactorRow(channel: AuthChannel, label: string, masked: string | undefined, state: string, usable: boolean) {
    Row() {
      Column({ space: 2 }) {
        Text(label).fontSize(15).fontColor(this.palette.ink)
        Text(masked !== undefined ? masked : (state === 'unbound' ? '未绑定' : state))
          .fontSize(12)
          .fontColor(this.palette.inkThird)
      }
      .alignItems(HorizontalAlign.Start)
      .layoutWeight(1)

      if (usable && !this.store.hasReauth) {
        Text('身份再验证')
          .fontSize(12)
          .fontWeight(FontWeight.Medium)
          .fontColor(this.store.loading ? this.palette.inkThird : this.palette.seal)
          .padding({ left: 10, right: 10, top: 8, bottom: 8 })
          .borderRadius(HARMONY_RADII.capsuleVp)
          .backgroundColor(this.palette.sealWash)
          .enabled(!this.store.loading)
          .onClick(async () => {
            if (this.store.loading) return;
            await this.store.startReauthentication(channel);
          })
      } else if (this.store.hasReauth) {
        Row({ space: 10 }) {
          Text(state === 'verified' ? '更换' : '绑定')
            .fontSize(12)
            .fontWeight(FontWeight.Medium)
            .fontColor(this.store.loading ? this.palette.inkThird : this.palette.seal)
            .padding({ left: 6, right: 6, top: 8, bottom: 8 })
            .enabled(!this.store.loading)
            .onClick(async () => {
              if (this.store.loading) return;
              await this.store.startFactorChange(channel, state === 'verified' ? 'replace' : 'link');
            })
          if (state === 'verified') {
            Text('解绑')
              .fontSize(12)
              .fontColor(this.palette.inkThird)
              .padding({ left: 6, right: 6, top: 8, bottom: 8 })
              .enabled(!this.store.loading)
              .onClick(async () => {
                if (this.store.loading) return;
                await this.store.unlinkFactor(channel);
              })
          }
        }
      }
    }
    .width('100%')
    .padding({ top: 10, bottom: 10 })
    .border({ width: { bottom: 0.5 }, color: this.palette.borderRule })
  }

  build() {
    Scroll() {
      Column({ space: 16 }) {
        if (this.store.errorMessage.length > 0) {
          Text(this.store.errorMessage).fontSize(13).fontColor(this.palette.seal).width('100%')
        } else if (this.store.statusMessage.length > 0) {
          Text(this.store.statusMessage).fontSize(13).fontColor(this.palette.inkSecond).width('100%')
        }

        // 3-Account Device Switcher Card
        Column({ space: 10 }) {
          HdsSectionHeader({
            title: `本机账户（${this.store.accounts.length} / ${MAX_SIGNED_IN_ACCOUNTS}）`,
            isDark: this.isDark
          })
          Text('最多同时登录 3 个账户（含当前账户）。账户只保存在这台设备上，其他设备不受影响。')
            .fontSize(12)
            .lineHeight(18)
            .fontColor(this.palette.inkThird)
            .width('100%')

          ForEach(this.store.accounts, (slot: AccountSessionSlot) => {
            Row({ space: 10 }) {
              Column({ space: 2 }) {
                Row({ space: 6 }) {
                  Text(slot.displayName)
                    .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                    .fontSize(16)
                    .fontColor(this.palette.ink)
                    .flexShrink(1)
                    .maxLines(1)
                    .textOverflow({ overflow: TextOverflow.Ellipsis })
                  if (slot.accountId === this.store.activeAccountId) {
                    Text('当前')
                      .fontSize(11)
                      .fontColor(this.palette.seal)
                      .maxLines(1)
                      .padding({ left: 6, right: 6, top: 1, bottom: 1 })
                      .borderRadius(HARMONY_RADII.sealStampVp)
                      .backgroundColor(this.palette.sealWash)
                  }
                  if (slot.status === 'reauth_required') {
                    Text('需重新登录')
                      .fontSize(11)
                      .fontColor(this.palette.onSeal)
                      .maxLines(1)
                      .padding({ left: 6, right: 6, top: 1, bottom: 1 })
                      .borderRadius(HARMONY_RADII.sealStampVp)
                      .backgroundColor(this.palette.seal)
                  }
                }
                .width('100%')
                Text(`@${slot.handle}${slot.studioName !== undefined ? ' · ' + slot.studioName : ''}`)
                  .fontSize(12)
                  .fontColor(this.palette.inkThird)
              }
              .alignItems(HorizontalAlign.Start)
              .layoutWeight(1)
              .onClick(() => {
                if (slot.status === 'reauth_required') {
                  this.onRequestAddAccount();
                } else if (slot.accountId !== this.store.activeAccountId) {
                  ArtVennHaptics.trigger('selection_tick');
                  this.store.switchAccount(slot.accountId);
                }
              })

              Text('移除')
                .fontSize(12)
                .fontColor(this.palette.inkThird)
                .padding({ left: 10, right: 8, top: 10, bottom: 10 })
                .enabled(!this.store.loading)
                .onClick(async () => {
                  if (this.store.loading) return;
                  await this.store.removeHeldAccount(slot.accountId);
                })
            }
            .width('100%')
            .padding({ top: 10, bottom: 10 })
            .border({ width: { bottom: 0.5 }, color: this.palette.borderRule })
          }, (slot: AccountSessionSlot) => `${slot.accountId}_${slot.status}`)

          Flex({ wrap: FlexWrap.Wrap, alignItems: ItemAlign.Center }) {
            Button('添加或登录账户')
              .type(ButtonType.Capsule)
              .backgroundColor(this.store.accounts.length < MAX_SIGNED_IN_ACCOUNTS ? this.palette.seal : this.palette.slot)
              .fontColor(this.store.accounts.length < MAX_SIGNED_IN_ACCOUNTS ? this.palette.onSeal : this.palette.inkThird)
              .height(44)
              .constraintSize({ minWidth: 160 })
              .flexGrow(1)
              .margin({ right: 8, bottom: 8 })
              .onClick(() => {
                if (this.store.accounts.length >= MAX_SIGNED_IN_ACCOUNTS) {
                  this.store.errorMessage = '最多同时登录 3 个账户（含当前账户）。账户只保存在这台设备上，其他设备不受影响。';
                  return;
                }
                this.onRequestAddAccount();
              })

            if (this.store.activeAccountId.length > 0) {
              Button('退出当前')
                .type(ButtonType.Capsule)
                .backgroundColor(this.palette.slot)
                .fontColor(this.palette.ink)
                .height(44)
                .margin({ right: 8, bottom: 8 })
                .enabled(!this.store.loading)
                .onClick(async () => {
                  if (this.store.loading) return;
                  await this.store.signOutCurrentAccount();
                })
            }

            if (this.store.accounts.length > 0) {
              Button('退出全部')
                .type(ButtonType.Capsule)
                .backgroundColor(this.palette.slot)
                .fontColor(this.palette.inkSecond)
                .height(44)
                .margin({ bottom: 8 })
                .enabled(!this.store.loading)
                .onClick(async () => {
                  if (this.store.loading) return;
                  await this.store.signOutAllAccounts();
                })
            }
          }
          .width('100%')
          .padding({ top: 4 })

          if (this.store.pendingSignOutCount > 0) {
            Row({ space: 10 }) {
              Text(`有 ${this.store.pendingSignOutCount} 个账户待确认远端退出`)
                .fontSize(12)
                .fontColor(this.palette.seal)
                .layoutWeight(1)
              Text('立即重试')
                .fontSize(12)
                .fontWeight(FontWeight.Medium)
                .fontColor(this.palette.seal)
                .padding({ left: 10, right: 10, top: 4, bottom: 4 })
                .borderRadius(HARMONY_RADII.capsuleVp)
                .backgroundColor(this.palette.sealWash)
                .onClick(async () => {
                  await this.store.retryPendingSignOuts();
                })
            }
            .width('100%')
          }
        }
        .width('100%')
        .padding(16)
        .borderRadius(HDS_CARD_RADIUS_VP)
        .backgroundColor(this.palette.raised)
        .border({ width: 0.5, color: this.palette.borderRule })

        // Security Factors Card
        if (this.store.security !== undefined) {
          Column({ space: 10 }) {
            HdsSectionHeader({ title: '安全验证方式', isDark: this.isDark })

            this.FactorRow(
              'email',
              '绑定邮箱',
              this.store.security.email.masked,
              this.store.security.email.state,
              this.store.security.email.usable
            )
            this.FactorRow(
              'phone',
              '绑定手机',
              this.store.security.phone.masked,
              this.store.security.phone.state,
              this.store.security.phone.usable
            )

            if (this.store.activeReauthChallengeId.length > 0 && !this.store.hasReauth) {
              Row({ space: 8 }) {
                TextInput({ placeholder: '输入安全验证码', text: this.store.reauthCodeInput })
                  .height(42)
                  .layoutWeight(1)
                  .borderRadius(HARMONY_RADII.inputFieldVp)
                  .backgroundColor(this.palette.slot)
                  .onChange((v: string) => {
                    this.store.reauthCodeInput = v;
                  })
                Button('确认')
                  .type(ButtonType.Capsule)
                  .backgroundColor(this.palette.seal)
                  .fontColor(this.palette.onSeal)
                  .height(40)
                  .enabled(!this.store.loading)
                  .onClick(async () => {
                    if (this.store.loading) return;
                    await this.store.verifyReauthentication();
                  })
              }
              .width('100%')
            }

            if (this.store.hasReauth) {
              TextInput({ placeholder: '新邮箱或新手机号', text: this.store.factorIdentifierInput })
                .height(42)
                .borderRadius(HARMONY_RADII.inputFieldVp)
                .backgroundColor(this.palette.slot)
                .onChange((v: string) => {
                  this.store.factorIdentifierInput = v;
                })
            }

            if (this.store.factorChallengeId.length > 0) {
              Row({ space: 8 }) {
                TextInput({ placeholder: '输入新方式验证码', text: this.store.factorCodeInput })
                  .height(42)
                  .layoutWeight(1)
                  .borderRadius(HARMONY_RADII.inputFieldVp)
                  .backgroundColor(this.palette.slot)
                  .onChange((v: string) => {
                    this.store.factorCodeInput = v;
                  })
                Button('保存变更')
                  .type(ButtonType.Capsule)
                  .backgroundColor(this.palette.seal)
                  .fontColor(this.palette.onSeal)
                  .height(40)
                  .enabled(!this.store.loading)
                  .onClick(async () => {
                    if (this.store.loading) return;
                    await this.store.completeFactorChange();
                  })
              }
              .width('100%')
            }
          }
          .width('100%')
          .padding(16)
          .borderRadius(HDS_CARD_RADIUS_VP)
          .backgroundColor(this.palette.raised)
          .border({ width: 0.5, color: this.palette.borderRule })
        }
      }
      .padding({
        left: HARMONY_SPACING.sideMarginVp,
        right: HARMONY_SPACING.sideMarginVp,
        top: 12,
        bottom: ART_VENN_WINDOW_INSETS.standaloneBottomPadVp + 24
      })
    }
    .edgeEffect(EdgeEffect.Spring)
    .scrollBar(BarState.Off)
    .width('100%')
    .height('100%')
    .backgroundColor(this.palette.paper)
  }
}
