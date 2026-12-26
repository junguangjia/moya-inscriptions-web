import {
  ArtVennArtworkPlate,
  ArtVennFontRegistry,
  ArtVennHaptics,
  HARMONY_RADII,
  HARMONY_SPACING,
  HDS_CARD_RADIUS_VP,
  HDS_INNER_RADIUS_VP,
  HarmonyPalette,
  HdsCircularIconButton,
  HdsSegmentControl,
  HdsSegmentOption,
  resolveHarmonyPalette
} from '@artvenn/design-system';
import {
  MentionCandidate,
  PublishingDraftSummary,
  PublishingSnapshot,
  WorkAuthorshipKind,
  countCodePoints
} from '@artvenn/core-model';
import { PhotoEditRecipe, PhotoEditStudioSheet } from '@artvenn/photo-edit';
import { ComposerPhotoEntry, ComposerStore } from '../state/ComposerStore';

/**
 * Pure native HarmonyOS 6 single-page Xuan-paper Work Composer (H4):
 * - Top bar: leading `✕`, contextual title badge, `草稿箱`, seal-red `发布` pill.
 * - Inline right-to-left (`Direction.Rtl`) photo strip with system photo picker
 *   trigger, reorder controls, PhotoEdit studio launch, Standard/Original mode
 *   toggle, Live Photo badge, and live upload progress/retry.
 * - Editorial serif title & body with code-point counters and `@` mentions.
 * - Single personal seal-stamp confirmation overlay (`rigid_send_or_stamp`).
 */
const VISIBILITY_SEGMENTS: ReadonlyArray<HdsSegmentOption> = [
  { id: 'public', label: '公开可见' },
  { id: 'self', label: '仅自己可见' }
];

@ComponentV2
export struct ComposerScreen {
  @Param @Require store: ComposerStore;
  @Param authorDisplayName: string = '书友';
  @Param authorStudioName: string = '';
  @Param isDark: boolean = false;
  @Param qaShowcaseEnabled: boolean = false;
  @Param resolveMediaUrl: (rawSrc: string) => string = (s: string) => s;
  @Param onPickPhotos: () => void = () => {};
  @Param onAddQaSamplePhoto: (() => void) | undefined = undefined;
  @Param onClose: () => void = () => {};
  @Param onPublished: (workId: string) => void = () => {};
  @Local private modalSheetPresented: boolean = false;

  @Computed
  get activeComposerSheetKind(): string {
    if (this.store.conflictSheetOpen) {
      return 'conflict';
    }
    if (this.store.historySheetOpen) {
      return 'history';
    }
    if (this.store.draftPickerOpen) {
      return 'drafts';
    }
    return '';
  }

  @Monitor('activeComposerSheetKind')
  onActiveComposerSheetKindChanged(): void {
    this.modalSheetPresented = this.activeComposerSheetKind.length > 0;
  }

  aboutToAppear(): void {
    this.modalSheetPresented = this.activeComposerSheetKind.length > 0;
  }

  private resolvePreviewUri(raw: string): string {
    if (raw.startsWith('/')) {
      return this.resolveMediaUrl(raw);
    }
    return raw;
  }

  @Computed
  get palette(): HarmonyPalette {
    return resolveHarmonyPalette(this.isDark);
  }

  private headerTitle(): string {
    if (this.store.editWorkId.length > 0) {
      return '编辑作品';
    }
    if (this.store.contextThreadTitle.length > 0) {
      return `参与话题 · ${this.store.contextThreadTitle.slice(0, 10)}`;
    }
    if (this.store.contextTimelineEntryTitle.length > 0) {
      return `时间轴 · ${this.store.contextTimelineEntryTitle.slice(0, 10)}`;
    }
    return '发布作品';
  }

  private sealLabel(): string {
    if (this.authorStudioName.length > 0) {
      return this.authorStudioName.slice(0, 4);
    }
    return `${this.authorDisplayName.slice(0, 2)}之印`;
  }

  @Builder
  AuthorshipChip(kind: WorkAuthorshipKind | 'none', label: string) {
    Text(label)
      .fontSize(12)
      .fontColor(this.store.authorshipKind === kind ? this.palette.onSeal : this.palette.inkSecond)
      .padding({ left: 12, right: 12, top: 6, bottom: 6 })
      .borderRadius(HARMONY_RADII.filterCellVp)
      .backgroundColor(this.store.authorshipKind === kind ? this.palette.seal : this.palette.slot)
      .onClick(() => {
        ArtVennHaptics.trigger('selection_tick');
        this.store.authorshipKind = kind;
        this.store.dirty = true;
      })
  }

  @Builder
  DraftPickerSheet() {
    Column({ space: 12 }) {
      Row() {
        Text('草稿箱')
          .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
          .fontSize(20)
          .fontColor(this.palette.ink)
        Blank()
        Text('关闭').fontSize(14).fontColor(this.palette.inkSecond).onClick(() => {
          this.store.draftPickerOpen = false;
        })
      }
      .width('100%')

      if (this.store.drafts.length === 0) {
        Text('暂无云端草稿').fontSize(14).fontColor(this.palette.inkThird).padding({ top: 32, bottom: 32 })
      } else {
        List({ space: 10 }) {
          ForEach(this.store.drafts.slice(), (d: PublishingDraftSummary) => {
            ListItem() {
              Row({ space: 12 }) {
                Column({ space: 4 }) {
                  Text(d.title.length > 0 ? d.title : '未命名草稿')
                    .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                    .fontSize(16)
                    .fontColor(this.palette.ink)
                  Text(`${d.itemCount} 图 · ${d.updatedAt.slice(0, 10)}`)
                    .fontSize(12)
                    .fontColor(this.palette.inkThird)
                }
                .layoutWeight(1)
                .alignItems(HorizontalAlign.Start)
                .onClick(async () => {
                  await this.store.openDraft(this.store.currentAccountId, d.id);
                })

                Text('删除')
                  .fontSize(12)
                  .fontColor(this.palette.seal)
                  .onClick(async () => {
                    await this.store.deleteDraft(d.id);
                  })
              }
              .width('100%')
              .padding({ top: 10, bottom: 10 })
              .border({ width: { bottom: 0.5 }, color: this.palette.borderRule })
            }
          }, (d: PublishingDraftSummary) => d.id)
        }
        .width('100%')
        .layoutWeight(1)
      }
    }
    .width('100%')
    .height('100%')
    .padding({ left: HARMONY_SPACING.sideMarginVp, right: HARMONY_SPACING.sideMarginVp, top: 16, bottom: 24 })
    .backgroundColor(this.palette.paper)
  }

  @Builder
  ConflictResolverSheet() {
    Column({ space: 16 }) {
      Text('草稿版本冲突')
        .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
        .fontSize(22)
        .fontColor(this.palette.ink)
        .width('100%')

      Text('同一草稿在其他设备已有更新，请选择要保留的版本：')
        .fontSize(13)
        .fontColor(this.palette.inkSecond)
        .width('100%')

      if (this.store.activeConflict !== undefined) {
        Column({ space: 6 }) {
          Text('本机草稿版本').fontSize(12).fontColor(this.palette.seal)
          Text(this.store.activeConflict.device.content.title || '（无标题）').fontSize(15).fontColor(this.palette.ink)
          Text(`${this.store.activeConflict.device.content.items.length} 图 · 保存于 ${this.store.activeConflict.device.savedAt.slice(0, 16)}`)
            .fontSize(12)
            .fontColor(this.palette.inkThird)
        }
        .width('100%')
        .padding(12)
        .borderRadius(HARMONY_RADII.filterCellVp)
        .backgroundColor(this.palette.grouped)

        Column({ space: 6 }) {
          Text('云端最新版本').fontSize(12).fontColor(this.palette.inkSecond)
          Text(this.store.activeConflict.account.content.title || '（无标题）').fontSize(15).fontColor(this.palette.ink)
          Text(`${this.store.activeConflict.account.content.items.length} 图 · 更新于 ${this.store.activeConflict.account.updatedAt.slice(0, 16)}`)
            .fontSize(12)
            .fontColor(this.palette.inkThird)
        }
        .width('100%')
        .padding(12)
        .borderRadius(HARMONY_RADII.filterCellVp)
        .backgroundColor(this.palette.grouped)
      }

      Row({ space: 12 }) {
        Button('保留本机版本')
          .type(ButtonType.Capsule)
          .backgroundColor(this.palette.seal)
          .fontColor(this.palette.onSeal)
          .layoutWeight(1)
          .height(44)
          .onClick(async () => {
            await this.store.resolveConflict('device');
          })

        Button('采用云端版本')
          .type(ButtonType.Capsule)
          .backgroundColor(this.palette.slot)
          .fontColor(this.palette.ink)
          .layoutWeight(1)
          .height(44)
          .onClick(async () => {
            await this.store.resolveConflict('account');
          })
      }
      .width('100%')
    }
    .width('100%')
    .padding({ left: HARMONY_SPACING.sideMarginVp, right: HARMONY_SPACING.sideMarginVp, top: 20, bottom: 28 })
    .backgroundColor(this.palette.paper)
  }

  @Builder
  HistorySnapshotsSheet() {
    Column({ space: 12 }) {
      Row() {
        Text('历史快照')
          .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
          .fontSize(20)
          .fontColor(this.palette.ink)
        Blank()
        Text('关闭').fontSize(14).fontColor(this.palette.inkSecond).onClick(() => {
          this.store.historySheetOpen = false;
        })
      }
      .width('100%')

      List({ space: 10 }) {
        ForEach(this.store.snapshots.slice(), (s: PublishingSnapshot) => {
          ListItem() {
            Row({ space: 12 }) {
              Column({ space: 4 }) {
                Text(s.content.title.length > 0 ? s.content.title : '（无标题快照）')
                  .fontSize(15)
                  .fontColor(this.palette.ink)
                Text(`${s.kind} · ${s.createdAt.slice(0, 16)}`)
                  .fontSize(12)
                  .fontColor(this.palette.inkThird)
              }
              .layoutWeight(1)
              .alignItems(HorizontalAlign.Start)

              Text('恢复')
                .fontSize(13)
                .fontColor(this.palette.seal)
                .onClick(async () => {
                  await this.store.restoreSnapshot(s.id);
                })
            }
            .width('100%')
            .padding({ top: 10, bottom: 10 })
            .border({ width: { bottom: 0.5 }, color: this.palette.borderRule })
          }
        }, (s: PublishingSnapshot) => s.id)
      }
      .width('100%')
      .layoutWeight(1)
    }
    .width('100%')
    .height('100%')
    .padding({ left: HARMONY_SPACING.sideMarginVp, right: HARMONY_SPACING.sideMarginVp, top: 16, bottom: 24 })
    .backgroundColor(this.palette.paper)
  }

  @Builder
  SealStampConfirmOverlay() {
    Column({ space: 20 }) {
      Text('落款用印')
        .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
        .fontSize(24)
        .fontColor(this.palette.ink)

      Text(this.store.titleInput.trim())
        .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
        .fontSize(18)
        .fontColor(this.palette.inkSecond)
        .maxLines(2)

      // Authentic vermilion personal seal stamp (`HARMONY_RADII.sealStampVp = 2`)
      Column() {
        Text(this.sealLabel())
          .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
          .fontSize(20)
          .fontColor(this.palette.onSeal)
          .textAlign(TextAlign.Center)
          .lineHeight(24)
      }
      .width(68)
      .height(68)
      .justifyContent(FlexAlign.Center)
      .borderRadius(HARMONY_RADII.sealStampVp)
      .backgroundColor(this.palette.seal)
      .scale({ x: this.store.sealStamped ? 1.0 : 1.08, y: this.store.sealStamped ? 1.0 : 1.08 })
      .animation({ duration: 220, curve: Curve.FastOutSlowIn })

      Text(`${this.store.photos.length} 幅图像 · ${this.store.visibility === 'public' ? '公开可见' : '仅自己可见'}`)
        .fontSize(12)
        .fontColor(this.palette.inkThird)

      if (this.store.errorMessage.length > 0) {
        Text(this.store.errorMessage).fontSize(12).fontColor(this.palette.seal).textAlign(TextAlign.Center)
      }

      if (this.store.hasPendingLostSubmission()) {
        Button('核对发布状态')
          .type(ButtonType.Capsule)
          .backgroundColor(this.palette.slot)
          .fontColor(this.palette.ink)
          .width('100%')
          .height(44)
          .onClick(async () => {
            const ok = await this.store.recoverLostSubmissionReceipt();
            if (ok && this.store.lastReceipt !== undefined) {
              ArtVennHaptics.trigger('success');
              this.onPublished(this.store.lastReceipt.workId);
            }
          })
      }

      Row({ space: 12 }) {
        Button('再改改')
          .type(ButtonType.Capsule)
          .backgroundColor(this.palette.slot)
          .fontColor(this.palette.ink)
          .layoutWeight(1)
          .height(44)
          .onClick(() => {
            this.store.sealConfirmOpen = false;
          })

        Button(this.store.busy ? '用印中…' : '落款发布')
          .type(ButtonType.Capsule)
          .backgroundColor(this.palette.seal)
          .fontColor(this.palette.onSeal)
          .layoutWeight(1)
          .height(44)
          .enabled(!this.store.busy)
          .onClick(async () => {
            ArtVennHaptics.trigger('rigid_send_or_stamp');
            const ok = await this.store.confirmAndStampPublish();
            if (ok && this.store.lastReceipt !== undefined) {
              ArtVennHaptics.trigger('success');
              this.onPublished(this.store.lastReceipt.workId);
            }
          })
      }
      .width('100%')
    }
    .width('86%')
    .padding(24)
    .borderRadius(HARMONY_RADII.replyBannerVp)
    .backgroundColor(this.palette.raised)
    .border({ width: 0.8, color: this.palette.borderRule })
  }

  @Builder
  ActiveComposerSheetBuilder() {
    if (this.store.conflictSheetOpen) {
      this.ConflictResolverSheet()
    } else if (this.store.historySheetOpen) {
      this.HistorySnapshotsSheet()
    } else if (this.store.draftPickerOpen) {
      this.DraftPickerSheet()
    }
  }

  build() {
    Stack({ alignContent: Alignment.Center }) {
      Column() {
        // Top navigation bar: HdsCircularIconButton(xmark), contextual title, 草稿箱, seal-red 发布
        Row({ space: 10 }) {
          HdsCircularIconButton({
            symbol: $r('sys.symbol.xmark'),
            label: '关闭发布页',
            isDark: this.isDark,
            onTap: async () => {
              await this.store.leaveComposerCleanly();
              this.onClose();
            }
          })

          Text(this.headerTitle())
            .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
            .fontSize(18)
            .fontColor(this.palette.ink)
            .maxLines(1)
            .textOverflow({ overflow: TextOverflow.Ellipsis })
            .layoutWeight(1)

          Text('草稿')
            .fontSize(13)
            .fontColor(this.palette.inkSecond)
            .padding({ left: 8, right: 8, top: 8, bottom: 8 })
            .onClick(async () => {
              await this.store.loadDrafts(1);
              this.store.draftPickerOpen = true;
            })

          Button(this.store.busy ? '校验…' : '发布')
            .type(ButtonType.Capsule)
            .backgroundColor(this.palette.seal)
            .fontColor(this.palette.onSeal)
            .height(34)
            .fontSize(13)
            .enabled(!this.store.busy)
            .onClick(async () => {
              await this.store.prepareSubmissionConfirmation();
            })
        }
        .width('100%')
        .padding({ left: 10, right: HARMONY_SPACING.sideMarginVp, top: 8, bottom: 8 })
        .border({ width: { bottom: 0.5 }, color: this.palette.borderRule })

        Scroll() {
          Column({ space: 18 }) {
            if (this.store.errorMessage.length > 0) {
              Text(this.store.errorMessage).fontSize(13).fontColor(this.palette.seal).width('100%')
            }
            if (this.store.statusMessage.length > 0) {
              Text(this.store.statusMessage).fontSize(12).fontColor(this.palette.inkSecond).width('100%')
            }

            // Inline RTL horizontal photo strip (first work stands at right per calligraphic reading direction)
            Column({ space: 8 }) {
              Row() {
                Text(`作品图像（${this.store.photos.length} / ${this.store.effectiveMaxItems()} · 自右向左排列）`)
                  .fontSize(12)
                  .fontColor(this.palette.inkThird)
                Blank()
                if (this.store.activeDraftId.length > 0) {
                  Text('历史快照')
                    .fontSize(12)
                    .fontColor(this.palette.inkSecond)
                    .onClick(async () => {
                      await this.store.loadDraftHistory();
                      this.store.historySheetOpen = true;
                    })
                }
              }
              .width('100%')

              Scroll() {
                Row({ space: 12 }) {
                  // Inline photo picker trigger tile
                  Column({ space: 6 }) {
                    SymbolGlyph($r('sys.symbol.plus'))
                      .fontSize(24)
                      .fontColor([this.palette.seal])
                    Text('选图').fontSize(12).fontColor(this.palette.inkSecond)
                  }
                  .width(104)
                  .height(136)
                  .borderRadius(HDS_INNER_RADIUS_VP)
                  .justifyContent(FlexAlign.Center)
                  .backgroundColor(this.palette.raised)
                  .border({ width: 0.8, color: this.palette.borderRule })
                  .clickEffect({ level: ClickEffectLevel.LIGHT, scale: 0.96 })
                  .onClick(() => {
                    ArtVennHaptics.trigger('selection_tick');
                    this.onPickPhotos();
                  })

                  if (this.qaShowcaseEnabled && this.onAddQaSamplePhoto !== undefined) {
                    Column({ space: 6 }) {
                      SymbolGlyph($r('sys.symbol.paintbrush_pointed'))
                        .fontSize(22)
                        .fontColor([this.palette.seal])
                      Text('模拟样图').fontSize(12).fontColor(this.palette.seal)
                    }
                    .width(92)
                    .height(136)
                    .borderRadius(HDS_INNER_RADIUS_VP)
                    .justifyContent(FlexAlign.Center)
                    .backgroundColor(this.palette.sealWash)
                    .border({ width: 0.8, color: this.palette.seal })
                    .clickEffect({ level: ClickEffectLevel.LIGHT, scale: 0.96 })
                    .onClick(() => {
                      ArtVennHaptics.trigger('selection_tick');
                      if (this.onAddQaSamplePhoto !== undefined) {
                        this.onAddQaSamplePhoto();
                      }
                    })
                  }

                  ForEach(this.store.photos.slice(), (photo: ComposerPhotoEntry, idx: number) => {
                    Column({ space: 6 }) {
                      Stack({ alignContent: Alignment.TopEnd }) {
                        if (
                          photo.previewUri.length > 0 &&
                          !photo.previewUri.startsWith('memory://') &&
                          (photo.previewUri.startsWith('/') ? this.resolveMediaUrl(photo.previewUri).length > 0 : true)
                        ) {
                          Image(
                            photo.previewUri.startsWith('/')
                              ? this.resolveMediaUrl(photo.previewUri)
                              : photo.previewUri
                          )
                            .width(104)
                            .height(104)
                            .objectFit(ImageFit.Cover)
                        } else if (this.qaShowcaseEnabled && (photo.itemId ?? '').startsWith('qa-m-')) {
                          ArtVennArtworkPlate({
                            itemId: '',
                            mediaId: photo.itemId ?? 'qa-m-draft-1',
                            title: `第 ${idx + 1} 图`,
                            subtitle: '',
                            isDark: this.isDark,
                            allowQaShowcase: this.qaShowcaseEnabled
                          })
                            .width(104)
                            .height(104)
                        } else if (this.qaShowcaseEnabled && photo.previewUri.startsWith('memory://qa-')) {
                          ArtVennArtworkPlate({
                            itemId: '',
                            mediaId: `qa-m-pub-${idx + 1}`,
                            title: `第 ${idx + 1} 图`,
                            subtitle: '',
                            isDark: this.isDark,
                            allowQaShowcase: this.qaShowcaseEnabled
                          })
                            .width(104)
                            .height(104)
                        } else {
                          Column() {
                            Text(`第 ${idx + 1} 图`)
                              .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                              .fontSize(14)
                              .fontColor(this.palette.inkSecond)
                          }
                          .width(104)
                          .height(104)
                          .justifyContent(FlexAlign.Center)
                          .backgroundColor(this.palette.mat)
                        }

                        Row({ space: 4 }) {
                          if (this.store.coverKey === photo.key) {
                            Text('封')
                              .fontSize(10)
                              .fontColor(this.palette.onSeal)
                              .backgroundColor(this.palette.seal)
                              .padding({ left: 4, right: 4, top: 2, bottom: 2 })
                              .borderRadius(HARMONY_RADII.sealStampVp)
                          }
                          if (photo.kind === 'live') {
                            Text('实况')
                              .fontSize(10)
                              .fontColor(this.palette.ink)
                              .backgroundColor(this.palette.raised)
                              .padding({ left: 4, right: 4, top: 2, bottom: 2 })
                          }
                          Row() {
                            SymbolGlyph($r('sys.symbol.xmark'))
                              .fontSize(11)
                              .fontColor([this.palette.onSeal])
                          }
                          .backgroundColor('#AA27241F')
                          .width(22)
                          .height(22)
                          .borderRadius(11)
                          .justifyContent(FlexAlign.Center)
                          .onClick(async () => {
                            await this.store.removePhoto(photo.key);
                          })
                        }
                        .padding(4)
                      }
                      .width(104)
                      .height(104)
                      .border({
                        width: this.store.coverKey === photo.key ? 1.5 : 0.6,
                        color: this.store.coverKey === photo.key ? this.palette.seal : this.palette.borderRule
                      })
                      .onClick(() => {
                        this.store.openPhotoEditor(photo.key, false);
                      })

                      Row({ space: 6 }) {
                        Text('修图')
                          .fontSize(11)
                          .fontColor(this.palette.seal)
                          .onClick(() => {
                            this.store.openPhotoEditor(photo.key, false);
                          })
                        if (photo.qualityMode !== 'legacy') {
                          Text(photo.qualityMode === 'original' ? '原图' : '标清')
                            .fontSize(11)
                            .fontColor(this.palette.inkSecond)
                            .onClick(() => {
                              this.store.setPhotoQualityMode(
                                photo.key,
                                photo.qualityMode === 'original' ? 'standard' : 'original'
                              );
                            })
                        }
                        if (this.store.coverKey !== photo.key) {
                          Text('封面')
                            .fontSize(11)
                            .fontColor(this.palette.inkThird)
                            .onClick(() => {
                              this.store.setCoverPhoto(photo.key);
                            })
                        }
                      }

                      // RTL reorder controls (`behavior-media-order-actions`): in Direction.Rtl, idx 0 is rightmost
                      if (this.store.photos.length > 1) {
                        Row({ space: 8 }) {
                          if (idx < this.store.photos.length - 1) {
                            Row({ space: 2 }) {
                              SymbolGlyph($r('sys.symbol.chevron_left'))
                                .fontSize(10)
                                .fontColor([this.palette.inkThird])
                              Text('左移')
                                .fontSize(10)
                                .fontColor(this.palette.inkThird)
                            }
                            .onClick(() => {
                              ArtVennHaptics.trigger('selection_tick');
                              this.store.movePhoto(idx, 1);
                            })
                          }
                          if (idx > 0) {
                            Row({ space: 2 }) {
                              Text('右移')
                                .fontSize(10)
                                .fontColor(this.palette.inkThird)
                              SymbolGlyph($r('sys.symbol.chevron_right'))
                                .fontSize(10)
                                .fontColor([this.palette.inkThird])
                            }
                            .onClick(() => {
                              ArtVennHaptics.trigger('selection_tick');
                              this.store.movePhoto(idx, -1);
                            })
                          }
                        }
                      }

                      if (photo.uploadState === 'failed') {
                        Text('失败·重试')
                          .fontSize(10)
                          .fontColor(this.palette.seal)
                          .onClick(async () => {
                            await this.store.retryPhoto(photo.key);
                          })
                      } else if (photo.uploadState === 'uploading' || photo.uploadState === 'processing') {
                        Text(`${photo.uploadProgress}%`)
                          .fontSize(10)
                          .fontColor(this.palette.inkThird)
                      }
                    }
                    .width(104)
                  }, (p: ComposerPhotoEntry) => `${p.key}_${p.uploadState}_${p.uploadProgress}_${p.qualityMode}`)
                }
                .direction(Direction.Rtl)
              }
              .scrollable(ScrollDirection.Horizontal)
              .scrollBar(BarState.Off)
              .width('100%')
            }
            .width('100%')

            // Editorial serif title input with code-point counter
            Column({ space: 4 }) {
              TextInput({ placeholder: '作品题目（单行）', text: this.store.titleInput })
                .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                .fontSize(22)
                .fontColor(this.palette.ink)
                .backgroundColor(Color.Transparent)
                .padding({ left: 0, right: 0, top: 8, bottom: 8 })
                .border({ width: { bottom: 0.6 }, color: this.palette.borderRule })
                .onChange((v: string) => {
                  this.store.titleInput = v;
                  this.store.dirty = true;
                })
              Text(`${countCodePoints(this.store.titleInput.trim())} / ${this.store.limits.titleMax}`)
                .fontSize(11)
                .fontColor(this.palette.inkThird)
                .width('100%')
                .textAlign(TextAlign.End)
            }
            .width('100%')

            // Editorial serif body input + @mention lookup
            Column({ space: 6 }) {
              TextArea({ placeholder: '记述用笔、纸墨、临摹心得或器物出处（支持 @书友）', text: this.store.bodyInput })
                .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                .fontSize(16)
                .fontColor(this.palette.ink)
                .backgroundColor(Color.Transparent)
                .height(140)
                .padding({ left: 0, right: 0 })
                .onChange((v: string) => {
                  this.store.bodyInput = v;
                  this.store.dirty = true;
                  const atIdx = v.lastIndexOf('@');
                  if (atIdx >= 0 && atIdx < v.length - 1) {
                    const tail = v.slice(atIdx + 1);
                    if (!tail.includes(' ') && !tail.includes('\n')) {
                      this.store.searchMentions(tail);
                    }
                  }
                })

              if (this.store.mentionCandidates.length > 0) {
                Row({ space: 8 }) {
                  ForEach(this.store.mentionCandidates.slice(), (cand: MentionCandidate) => {
                    Text(`@${cand.handle} (${cand.displayName})`)
                      .fontSize(12)
                      .fontColor(this.palette.seal)
                      .padding({ left: 10, right: 10, top: 4, bottom: 4 })
                      .borderRadius(HARMONY_RADII.capsuleVp)
                      .backgroundColor(this.palette.sealWash)
                      .onClick(() => {
                        this.store.insertMention(cand);
                      })
                  }, (c: MentionCandidate) => c.id)
                }
                .width('100%')
              }

              Text(`${countCodePoints(this.store.bodyInput.trim())} / ${this.store.limits.bodyMax}`)
                .fontSize(11)
                .fontColor(this.palette.inkThird)
                .width('100%')
                .textAlign(TextAlign.End)
            }
            .width('100%')

            Divider().color(this.palette.borderRule)

            // Nullable authorship declaration (never silently defaults to original!)
            Column({ space: 10 }) {
              Text('署名与出处声明').fontSize(13).fontColor(this.palette.inkSecond).width('100%')
              Row({ space: 8 }) {
                this.AuthorshipChip('none', '暂不声明')
                this.AuthorshipChip('original', '原创')
                this.AuthorshipChip('copy_practice', '临摹习作')
                this.AuthorshipChip('material_sharing', '资料分享')
              }
              .width('100%')

              if (this.store.authorshipKind === 'copy_practice' || this.store.authorshipKind === 'material_sharing') {
                TextInput({ placeholder: '原作题名（选填）', text: this.store.referenceTitleInput })
                  .height(40)
                  .borderRadius(HARMONY_RADII.filterCellVp)
                  .backgroundColor(this.palette.slot)
                  .padding({ left: 12, right: 12 })
                  .onChange((v: string) => {
                    this.store.referenceTitleInput = v;
                    this.store.dirty = true;
                  })
                TextInput({ placeholder: '原作者（选填）', text: this.store.originalAuthorInput })
                  .height(40)
                  .borderRadius(HARMONY_RADII.filterCellVp)
                  .backgroundColor(this.palette.slot)
                  .padding({ left: 12, right: 12 })
                  .onChange((v: string) => {
                    this.store.originalAuthorInput = v;
                    this.store.dirty = true;
                  })
                TextInput({ placeholder: '出处与临摹备注（选填）', text: this.store.sourceNoteInput })
                  .height(40)
                  .borderRadius(HARMONY_RADII.filterCellVp)
                  .backgroundColor(this.palette.slot)
                  .padding({ left: 12, right: 12 })
                  .onChange((v: string) => {
                    this.store.sourceNoteInput = v;
                    this.store.dirty = true;
                  })
              }
            }
            .width('100%')

            // Visibility segmented card
            Column({ space: 10 }) {
              Text('可见范围').fontSize(13).fontWeight(FontWeight.Medium).fontColor(this.palette.inkSecond).width('100%')
              HdsSegmentControl({
                options: VISIBILITY_SEGMENTS,
                selectedId: this.store.visibility,
                isDark: this.isDark,
                onSelect: (id: string) => {
                  this.store.visibility = id === 'self' ? 'self' : 'public';
                  this.store.dirty = true;
                }
              })
            }
            .width('100%')
            .padding(14)
            .borderRadius(HDS_CARD_RADIUS_VP)
            .backgroundColor(this.palette.raised)
            .border({ width: 0.5, color: this.palette.borderRule })

            if (!this.store.noSaveMode) {
              Row({ space: 12 }) {
                Button('存草稿')
                  .type(ButtonType.Capsule)
                  .backgroundColor(this.palette.slot)
                  .fontColor(this.palette.ink)
                  .layoutWeight(1)
                  .height(40)
                  .onClick(async () => {
                    await this.store.saveDraft(false);
                  })

                Button('存为历史快照')
                  .type(ButtonType.Capsule)
                  .backgroundColor(this.palette.slot)
                  .fontColor(this.palette.ink)
                  .layoutWeight(1)
                  .height(40)
                  .onClick(async () => {
                    await this.store.saveDraft(true);
                  })
              }
              .width('100%')
            }
          }
          .width('100%')
          .padding({ left: HARMONY_SPACING.sideMarginVp, right: HARMONY_SPACING.sideMarginVp, top: 14, bottom: 36 })
        }
        .layoutWeight(1)
      }
      .width('100%')
      .height('100%')
      .backgroundColor(this.palette.paper)
      .bindSheet(
        $$this.modalSheetPresented,
        this.ActiveComposerSheetBuilder(),
        {
          detents: [SheetSize.MEDIUM, SheetSize.LARGE],
          dragBar: true,
          backgroundColor: this.palette.paper,
          onDisappear: () => {
            if (!this.modalSheetPresented) {
              if (this.store.conflictSheetOpen) {
                this.store.conflictSheetOpen = false;
              } else if (this.store.historySheetOpen) {
                this.store.historySheetOpen = false;
              } else if (this.store.draftPickerOpen) {
                this.store.draftPickerOpen = false;
              }
            }
          }
        }
      )

      // Full-screen PhotoEdit studio overlay
      if (this.store.photoEditOpen) {
        PhotoEditStudioSheet({
          store: this.store.photoEditStore,
          previewUri: this.resolvePreviewUri(this.store.photos.find(p => p.key === this.store.selectedPhotoKey)?.previewUri ?? ''),
          isDark: this.isDark,
          onCancel: () => {
            this.store.photoEditOpen = false;
          },
          onCommit: (recipe: PhotoEditRecipe) => {
            this.store.applyPhotoEditRecipe(this.store.selectedPhotoKey, recipe);
          }
        })
          .width('100%')
          .height('100%')
      }

      // Single seal-stamp confirmation modal overlay
      if (this.store.sealConfirmOpen) {
        Stack({ alignContent: Alignment.Center }) {
          Column()
            .width('100%')
            .height('100%')
            .backgroundColor('#661B1A17')
            .onClick(() => {
              if (!this.store.busy) {
                this.store.sealConfirmOpen = false;
              }
            })
          this.SealStampConfirmOverlay()
        }
        .width('100%')
        .height('100%')
      }
    }
    .width('100%')
    .height('100%')
  }
}
