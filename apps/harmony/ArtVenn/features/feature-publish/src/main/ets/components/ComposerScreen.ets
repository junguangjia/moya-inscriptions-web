import {
  ART_VENN_ADAPTIVE,
  ART_VENN_WINDOW_INSETS,
  ArtVennArtworkPlate,
  ArtVennFontRegistry,
  ArtVennHaptics,
  ArtVennPersonalSeal,
  HARMONY_RADII,
  HARMONY_SPACING,
  HDS_CARD_RADIUS_VP,
  HDS_INNER_RADIUS_VP,
  HarmonyPalette,
  HdsCircularIconButton,
  resolveHarmonyPalette
} from '@artvenn/design-system';
import {
  MentionCandidate,
  PublishingDraftSummary,
  PublishingSnapshot,
  WorkAuthorshipKind,
  countCodePoints
} from '@artvenn/core-model';
import {
  PhotoEditRecipe,
  PhotoEditStudioSheet,
  downsamplePhotoFrame,
  hasPixelLevelEdits,
  releasePixelMapSafe,
  renderEditedPhotoFrame,
  resolveLookStrength,
  rgbaFrameToPixelMap
} from '@artvenn/photo-edit';
import { ComposerPhotoEntry, ComposerStore } from '../state/ComposerStore';

/**
 * Pure native HarmonyOS 6 single-page Xuan-paper Work Composer (Section G.1 / ArtVenn v0.3):
 * - Quiet top bar: leading `✕`, transient draft status (`已保存` / contextual topic/timeline tag),
 *   `草稿箱`, and trailing seal-red `发布`/`更新` capsule.
 * - `186vp` RTL photo strip: empty state renders traditional ruled `BlankScroll` handscroll with
 *   wooden roller rod (`选几张照片 · 从右往左展开`); populated state places Photo 1 (`首图`) at the
 *   rightmost end and unrolls leftward with reorder, `修图`, `原图/标清`, and progress indicators.
 * - `24fp` Song title + `16fp` Song body with `@` mentions above 3 quiet hairline metadata rows
 *   (`作品性质` defaulting to `未设置`, `可见范围`, `时间轴词条`).
 * - Vermilion `SealSheet` (`盖章落款`): carved `76×76vp` `ArtVennPersonalSeal` opening as a faint
 *   watermark impression (`0.16`/`0.30`) and stamping down from `1.5× -> 1.0×` scale on confirm!
 */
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
  @Local private sealAnimStamped: boolean = false;
  @Local private measuredWidthVp: number = 0;
  @Local private editedThumbVersion: number = 0;

  private readonly editedThumbMap: Map<string, PixelMap> = new Map<string, PixelMap>();
  private readonly editedThumbSigMap: Map<string, string> = new Map<string, string>();
  private readonly retiredThumbMaps: PixelMap[] = [];

  @Computed
  get useTwoColumnDesk(): boolean {
    const w = this.measuredWidthVp > 180 ? this.measuredWidthVp : ART_VENN_ADAPTIVE.windowWidthVp;
    return !ART_VENN_ADAPTIVE.isHoverMode && w >= 620;
  }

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

  @Monitor('store.sealConfirmOpen')
  onSealConfirmOpenChanged(): void {
    if (this.store.sealConfirmOpen) {
      this.sealAnimStamped = false;
    }
  }

  aboutToAppear(): void {
    this.modalSheetPresented = this.activeComposerSheetKind.length > 0;
    this.refreshEditedPhotoThumbs();
  }

  aboutToDisappear(): void {
    this.editedThumbMap.forEach((pm: PixelMap) => {
      releasePixelMapSafe(pm);
    });
    this.editedThumbMap.clear();
    this.editedThumbSigMap.clear();
    for (let i = 0; i < this.retiredThumbMaps.length; i++) {
      releasePixelMapSafe(this.retiredThumbMaps[i]);
    }
    this.retiredThumbMaps.length = 0;
  }

  @Monitor('store.photos')
  onStorePhotosChanged(): void {
    this.refreshEditedPhotoThumbs();
  }

  private recipeThumbSignature(photo: ComposerPhotoEntry): string {
    const r = photo.recipe;
    const c = r.crop;
    const l = r.light;
    const p = r.perspective;
    return [
      photo.key,
      r.rotationQuarterTurns,
      r.straightenDeg.toFixed(1),
      c ? `${c.x.toFixed(2)},${c.y.toFixed(2)},${c.width.toFixed(2)},${c.height.toFixed(2)}` : 'full',
      `${p.verticalKeystoneDeg.toFixed(1)},${p.horizontalKeystoneDeg.toFixed(1)},${p.topLeft.x.toFixed(2)},${p.topRight.x.toFixed(2)}`,
      `${l.exposure.toFixed(2)},${l.contrast.toFixed(2)},${l.highlights.toFixed(2)},${l.shadows.toFixed(2)},${l.brilliance.toFixed(2)},${l.brightness.toFixed(2)},${l.blackPoint.toFixed(2)}`,
      r.look,
      resolveLookStrength(r).toFixed(2)
    ].join('|');
  }

  private isPhotoEdited(photo: ComposerPhotoEntry): boolean {
    return (
      photo.recipe.rotationQuarterTurns !== 0 ||
      photo.recipe.crop !== null ||
      hasPixelLevelEdits(photo.recipe)
    );
  }

  private refreshEditedPhotoThumbs(): void {
    const activeKeys: Set<string> = new Set<string>();
    let changed = false;
    for (let i = 0; i < this.store.photos.length; i++) {
      const p = this.store.photos[i];
      activeKeys.add(p.key);
      const hasPixels =
        p.sourceFrame.width > 0 &&
        p.sourceFrame.height > 0 &&
        p.sourceFrame.rgba.length >= p.sourceFrame.width * p.sourceFrame.height * 4;
      if (!hasPixels || !this.isPhotoEdited(p)) {
        const old = this.editedThumbMap.get(p.key);
        if (old !== undefined) {
          this.editedThumbMap.delete(p.key);
          this.editedThumbSigMap.delete(p.key);
          this.retiredThumbMaps.push(old);
          changed = true;
        }
        continue;
      }
      const sig = this.recipeThumbSignature(p);
      if (this.editedThumbSigMap.get(p.key) === sig && this.editedThumbMap.get(p.key) !== undefined) {
        continue;
      }
      const small = downsamplePhotoFrame(p.sourceFrame, 240);
      const rendered = renderEditedPhotoFrame(small, p.recipe);
      const pm = rgbaFrameToPixelMap(rendered);
      if (pm !== undefined) {
        const old = this.editedThumbMap.get(p.key);
        this.editedThumbMap.set(p.key, pm);
        this.editedThumbSigMap.set(p.key, sig);
        if (old !== undefined) {
          this.retiredThumbMaps.push(old);
        }
        changed = true;
      }
    }
    const toRemove: string[] = [];
    this.editedThumbMap.forEach((_pm: PixelMap, k: string) => {
      if (!activeKeys.has(k)) {
        toRemove.push(k);
      }
    });
    for (let i = 0; i < toRemove.length; i++) {
      const k = toRemove[i];
      const old = this.editedThumbMap.get(k);
      this.editedThumbMap.delete(k);
      this.editedThumbSigMap.delete(k);
      if (old !== undefined) {
        this.retiredThumbMaps.push(old);
        changed = true;
      }
    }
    if (changed) {
      this.editedThumbVersion += 1;
      while (this.retiredThumbMaps.length > 4) {
        releasePixelMapSafe(this.retiredThumbMaps.shift());
      }
    }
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

  private quietTopStatus(): string {
    if (this.store.editWorkId.length > 0) {
      return '编辑作品';
    }
    if (this.store.contextThreadTitle.length > 0) {
      return `回答 · ${this.store.contextThreadTitle.slice(0, 12)}`;
    }
    if (this.store.contextTimelineEntryTitle.length > 0) {
      return `时间轴 · ${this.store.contextTimelineEntryTitle.slice(0, 12)}`;
    }
    if (this.store.statusMessage.length > 0) {
      return this.store.statusMessage;
    }
    return this.store.activeDraftId.length > 0 ? '已存草稿' : '';
  }

  private sealSeedName(): string {
    if (this.authorStudioName.trim().length > 0) {
      return this.authorStudioName.trim();
    }
    return this.authorDisplayName.trim().length > 0 ? this.authorDisplayName.trim() : '由于艺';
  }

  private sealSummaryQuestion(): string {
    const vis = this.store.visibility === 'public' ? '公开' : '私密';
    const action = this.store.editWorkId.length > 0 ? '更新' : '发布';
    if (this.store.photos.length > 0) {
      return `${vis}${action} ${this.store.photos.length} 张照片？`;
    }
    return `${vis}${action}这则书法札记？`;
  }

  private authorshipLabel(): string {
    if (this.store.authorshipKind === 'original') return '原创';
    if (this.store.authorshipKind === 'copy_practice') return '临摹习作';
    if (this.store.authorshipKind === 'material_sharing') return '资料分享';
    return '未设置';
  }

  @Builder
  AuthorshipChip(kind: WorkAuthorshipKind | 'none', label: string) {
    Text(label)
      .fontSize(13)
      .fontWeight(this.store.authorshipKind === kind ? FontWeight.Medium : FontWeight.Normal)
      .fontColor(this.store.authorshipKind === kind ? this.palette.onSeal : this.palette.ink)
      .padding({ left: 13, right: 13, top: 8, bottom: 8 })
      .margin({ right: 8, bottom: 8 })
      .borderRadius(HARMONY_RADII.filterCellVp)
      .backgroundColor(this.store.authorshipKind === kind ? this.palette.seal : this.palette.grouped)
      .onClick(() => {
        ArtVennHaptics.trigger('selection_tick');
        this.store.authorshipKind = kind;
        this.store.markDirty();
      })
  }

  @Builder
  BlankScrollEmptyHint() {
    // Traditional ruled handscroll with 13vp wooden roller rod at left + vertical Song invitation
    Row() {
      // Wooden roller rod (`轴杆`)
      Column() {
        Column().width(7).height(10).borderRadius(2).backgroundColor('#795B40')
        Column().width(12).layoutWeight(1).borderRadius(3).backgroundColor('#A98A6B')
          .border({ width: 0.7, color: '#795B40' })
        Column().width(7).height(10).borderRadius(2).backgroundColor('#795B40')
      }
      .height(148)
      .alignItems(HorizontalAlign.Center)

      // Ruled Xuan handscroll sheet
      Row({ space: 12 }) {
        Column()
          .width(0.6)
          .height(108)
          .backgroundColor(this.palette.borderRule)

        Text('从\n右\n往\n左\n展\n开')
          .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
          .fontSize(14)
          .lineHeight(18)
          .fontColor(this.palette.inkThird)
          .textAlign(TextAlign.Center)

        Column()
          .width(0.6)
          .height(108)
          .backgroundColor(this.palette.borderRule)

        Text('选\n几\n张\n照\n片')
          .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
          .fontSize(15)
          .lineHeight(20)
          .fontColor(this.palette.inkSecond)
          .textAlign(TextAlign.Center)
      }
      .height(136)
      .padding({ left: 14, right: 16 })
      .backgroundColor(this.palette.raised)
      .border({
        width: { top: 0.8, right: 0.8, bottom: 0.8 },
        color: this.palette.borderRule
      })
      .borderRadius({ topRight: 8, bottomRight: 8 })
    }
    .alignItems(VerticalAlign.Center)
    .onClick(() => {
      ArtVennHaptics.trigger('selection_tick');
      this.onPickPhotos();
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
        Text('暂无草稿').fontSize(14).fontColor(this.palette.inkThird).padding({ top: 32, bottom: 32 })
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
          }, (d: PublishingDraftSummary) => `${d.id}_${d.updatedAt}_${d.itemCount}`)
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
    Scroll() {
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
      .padding({
        left: HARMONY_SPACING.sideMarginVp,
        right: HARMONY_SPACING.sideMarginVp,
        top: 20,
        bottom: ART_VENN_WINDOW_INSETS.standaloneBottomPadVp + 20
      })
    }
    .width('100%')
    .height('100%')
    .backgroundColor(this.palette.paper)
  }

  @Builder
  HistorySnapshotsSheet() {
    Column({ space: 12 }) {
      Row() {
        Text('版本历史')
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
    // Vermilion SealSheet (`盖章落款`): Left summary & facts, Right 76×76vp carved PersonalSeal
    Scroll() {
      Column({ space: 20 }) {
        Row({ space: 16 }) {
          Column({ space: 8 }) {
            Text(this.sealSummaryQuestion())
              .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
              .fontSize(23)
              .lineHeight(30)
              .fontColor(this.palette.ink)
              .width('100%')

            if (this.store.titleInput.trim().length > 0) {
              Text(`《${this.store.titleInput.trim()}》`)
                .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                .fontSize(16)
                .fontColor(this.palette.inkSecond)
                .maxLines(1)
                .textOverflow({ overflow: TextOverflow.Ellipsis })
                .width('100%')
            }

            Text(`作品性质：${this.authorshipLabel()} · ${this.store.visibility === 'public' ? '公开可见' : '仅自己可见'}`)
              .fontSize(12)
              .fontColor(this.palette.inkThird)
              .width('100%')

            Text('照片传完就自动发布，不用等在这里。')
              .fontSize(12)
              .fontColor(this.palette.inkSecond)
              .width('100%')
          }
          .layoutWeight(1)
          .alignItems(HorizontalAlign.Start)

          // Carved 76×76vp PersonalSeal: faint watermark (0.18/0.30) -> 1.5x -> 1.0x heavy stamp!
          Stack({ alignContent: Alignment.Center }) {
            ArtVennPersonalSeal({
              label: this.sealSeedName(),
              sizeVp: 76,
              isDark: this.isDark,
              watermarkOpacity: (this.sealAnimStamped || this.store.sealStamped) ? 1.0 : (this.isDark ? 0.30 : 0.18)
            })
          }
          .scale({
            x: (this.sealAnimStamped || this.store.sealStamped) ? 1.0 : 1.38,
            y: (this.sealAnimStamped || this.store.sealStamped) ? 1.0 : 1.38
          })
          .animation({ duration: 240, curve: Curve.FastOutSlowIn })
        }
        .width('100%')
        .alignItems(VerticalAlign.Center)

        if (this.store.errorMessage.length > 0) {
          Text(this.store.errorMessage)
            .fontSize(12)
            .fontColor(this.palette.seal)
            .width('100%')
        }

        if (this.store.hasPendingLostSubmission()) {
          Button('核对发布状态')
            .type(ButtonType.Capsule)
            .backgroundColor(this.palette.grouped)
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
          Button('返回修改')
            .type(ButtonType.Capsule)
            .backgroundColor(this.palette.grouped)
            .fontColor(this.palette.ink)
            .layoutWeight(1)
            .height(46)
            .onClick(() => {
              this.store.sealConfirmOpen = false;
            })

          Button(this.store.busy ? '盖章发布中…' : '盖章发布')
            .type(ButtonType.Capsule)
            .backgroundColor(this.palette.seal)
            .fontColor(this.palette.onSeal)
            .fontSize(15)
            .fontWeight(FontWeight.Medium)
            .layoutWeight(2)
            .height(46)
            .enabled(!this.store.busy)
            .onClick(async () => {
              this.sealAnimStamped = true;
              ArtVennHaptics.trigger('rigid_send_or_stamp');
              const ok = await this.store.confirmAndStampPublish();
              if (ok && this.store.lastReceipt !== undefined) {
                ArtVennHaptics.trigger('success');
                this.onPublished(this.store.lastReceipt.workId);
              } else {
                this.sealAnimStamped = false;
              }
            })
        }
        .width('100%')
      }
      .width('100%')
      .padding({ left: 24, right: 24, top: 24, bottom: ART_VENN_WINDOW_INSETS.standaloneBottomPadVp + 12 })
    }
    .scrollBar(BarState.Off)
    .width('100%')
    .constraintSize({ maxWidth: this.useTwoColumnDesk ? 520 : 1200, maxHeight: '86%' })
    .borderRadius(this.useTwoColumnDesk ? 26 : { topLeft: 26, topRight: 26 })
    .margin({ bottom: this.useTwoColumnDesk ? 24 : 0 })
    .backgroundColor(this.palette.paper)
    .shadow(this.isDark ? undefined : ShadowStyle.OUTER_DEFAULT_MD)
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
        // Quiet Top Bar: ✕ | Transient Status | 草稿 / 存稿 | 发布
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

          Text(this.quietTopStatus())
            .fontSize(13)
            .fontColor(this.palette.inkThird)
            .maxLines(1)
            .textOverflow({ overflow: TextOverflow.Ellipsis })
            .layoutWeight(1)

          if (!this.store.noSaveMode) {
            Text('保存')
              .fontSize(13)
              .fontColor(this.palette.inkSecond)
              .maxLines(1)
              .padding({ left: 6, right: 6, top: 10, bottom: 10 })
              .onClick(async () => {
                ArtVennHaptics.trigger('selection_tick');
                await this.store.saveDraft(false);
              })
          }

          Text('草稿箱')
            .fontSize(13)
            .fontColor(this.palette.inkSecond)
            .maxLines(1)
            .padding({ left: 6, right: 8, top: 10, bottom: 10 })
            .onClick(async () => {
              await this.store.loadDrafts(1);
              this.store.draftPickerOpen = true;
            })

          Button(this.store.busy ? '校验…' : (this.store.editWorkId.length > 0 ? '更新' : '发布'))
            .type(ButtonType.Capsule)
            .backgroundColor(this.palette.seal)
            .fontColor(this.palette.onSeal)
            .height(36)
            .fontSize(14)
            .fontWeight(FontWeight.Medium)
            .enabled(!this.store.busy)
            .onClick(async () => {
              await this.store.prepareSubmissionConfirmation();
            })
        }
        .width('100%')
        .padding({
          left: Math.max(10, ART_VENN_WINDOW_INSETS.leftVp),
          right: Math.max(HARMONY_SPACING.sideMarginVp, ART_VENN_WINDOW_INSETS.rightVp),
          top: ART_VENN_WINDOW_INSETS.topBarPadVp,
          bottom: 6
        })

        Scroll() {
          Column({ space: 18 }) {
            if (this.store.errorMessage.length > 0) {
              Text(this.store.errorMessage).fontSize(13).fontColor(this.palette.seal).width('100%')
            }

            // RTL Photo Strip (`首图` stands at right; empty state draws BlankScroll handscroll!)
            Column({ space: 8 }) {
              if (this.store.photos.length > 0 || this.store.activeDraftId.length > 0) {
                Row() {
                  Text(`从右往左展开 · 已选 ${this.store.photos.length} / ${this.store.effectiveMaxItems()} 张`)
                    .fontSize(12)
                    .fontColor(this.palette.inkThird)
                  Blank()
                  if (this.store.activeDraftId.length > 0) {
                    Text('版本历史')
                      .fontSize(12)
                      .fontColor(this.palette.inkSecond)
                      .onClick(async () => {
                        await this.store.loadDraftHistory();
                        this.store.historySheetOpen = true;
                      })
                  }
                }
                .width('100%')
              }

              if (this.store.photos.length === 0) {
                Flex({ wrap: FlexWrap.Wrap, justifyContent: FlexAlign.End, alignItems: ItemAlign.Center }) {
                  Column() {
                    this.BlankScrollEmptyHint()
                  }
                  .margin({ left: 10, bottom: 8 })

                  Column({ space: 6 }) {
                    SymbolGlyph($r('sys.symbol.plus'))
                      .fontSize(24)
                      .fontColor([this.palette.seal])
                    Text('添加照片').fontSize(12).fontColor(this.palette.inkSecond).maxLines(1)
                  }
                  .width(76)
                  .height(136)
                  .margin({ left: 10, bottom: 8 })
                  .borderRadius(HDS_INNER_RADIUS_VP)
                  .justifyContent(FlexAlign.Center)
                  .backgroundColor(this.palette.grouped)
                  .border({ width: 1, color: this.palette.borderRule, style: BorderStyle.Dashed })
                  .onClick(() => {
                    ArtVennHaptics.trigger('selection_tick');
                    this.onPickPhotos();
                  })

                  if (this.qaShowcaseEnabled && this.onAddQaSamplePhoto !== undefined) {
                    Column({ space: 6 }) {
                      SymbolGlyph($r('sys.symbol.paintbrush_pointed'))
                        .fontSize(20)
                        .fontColor([this.palette.seal])
                      Text('模拟样图').fontSize(11).fontColor(this.palette.seal).maxLines(1)
                    }
                    .width(68)
                    .height(136)
                    .margin({ left: 10, bottom: 8 })
                    .borderRadius(HDS_INNER_RADIUS_VP)
                    .justifyContent(FlexAlign.Center)
                    .backgroundColor(this.palette.sealWash)
                    .onClick(() => {
                      ArtVennHaptics.trigger('selection_tick');
                      if (this.onAddQaSamplePhoto !== undefined) {
                        this.onAddQaSamplePhoto();
                      }
                    })
                  }
                }
                .width('100%')
              } else {
                Scroll() {
                  Row({ space: 12 }) {
                    ForEach(this.store.photos.slice(), (photo: ComposerPhotoEntry, idx: number) => {
                      Column({ space: 6 }) {
                        Stack({ alignContent: Alignment.TopEnd }) {
                          if (this.editedThumbVersion >= 0 && this.editedThumbMap.get(photo.key) !== undefined) {
                            Image(this.editedThumbMap.get(photo.key)!)
                              .width(114)
                              .height(128)
                              .objectFit(ImageFit.Cover)
                              .syncLoad(true)
                          } else if (
                            photo.previewUri.length > 0 &&
                            !photo.previewUri.startsWith('memory://') &&
                            (photo.previewUri.startsWith('/') ? this.resolveMediaUrl(photo.previewUri).length > 0 : true)
                          ) {
                            Image(
                              photo.previewUri.startsWith('/')
                                ? this.resolveMediaUrl(photo.previewUri)
                                : photo.previewUri
                            )
                              .width(114)
                              .height(128)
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
                              .width(114)
                              .height(128)
                          } else if (this.qaShowcaseEnabled && photo.previewUri.startsWith('memory://qa-')) {
                            ArtVennArtworkPlate({
                              itemId: '',
                              mediaId: `qa-m-pub-${idx + 1}`,
                              title: `第 ${idx + 1} 图`,
                              subtitle: '',
                              isDark: this.isDark,
                              allowQaShowcase: this.qaShowcaseEnabled
                            })
                              .width(114)
                              .height(128)
                          } else {
                            Column() {
                              Text(`第 ${idx + 1} 图`)
                                .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                                .fontSize(14)
                                .fontColor(this.palette.inkSecond)
                            }
                            .width(114)
                            .height(128)
                            .justifyContent(FlexAlign.Center)
                            .backgroundColor(this.palette.mat)
                          }

                          // Top row: leading 首图 pill + trailing × delete circle (zero badge collision)
                          Row() {
                            if (this.store.coverKey === photo.key) {
                              Text('首图')
                                .fontSize(10)
                                .fontWeight(FontWeight.Medium)
                                .fontColor(this.palette.onSeal)
                                .backgroundColor(this.palette.seal)
                                .padding({ left: 6, right: 6, top: 2, bottom: 2 })
                                .borderRadius(4)
                            }
                            Blank()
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
                          .width('100%')
                          .padding(5)

                          // Bottom-left status badges (`已修` / `实况`) cleanly separated from top row
                          if (this.isPhotoEdited(photo) || photo.kind === 'live') {
                            Row({ space: 4 }) {
                              if (this.isPhotoEdited(photo)) {
                                Text('已修')
                                  .fontSize(9.5)
                                  .fontColor('#F4F0E6')
                                  .backgroundColor('#CC27241F')
                                  .padding({ left: 5, right: 5, top: 2, bottom: 2 })
                                  .borderRadius(4)
                              }
                              if (photo.kind === 'live') {
                                Text('实况')
                                  .fontSize(9.5)
                                  .fontColor(this.palette.ink)
                                  .backgroundColor(this.palette.raised)
                                  .padding({ left: 5, right: 5, top: 2, bottom: 2 })
                                  .borderRadius(4)
                              }
                            }
                            .position({ x: 5, y: 102 })
                          }
                        }
                        .width(114)
                        .height(128)
                        .borderRadius(10)
                        .clip(true)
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
                            .fontWeight(FontWeight.Medium)
                            .fontColor(this.palette.seal)
                            .onClick(() => {
                              this.store.openPhotoEditor(photo.key, false);
                            })
                          if (photo.qualityMode !== 'legacy') {
                            Text(photo.qualityMode === 'original' ? '原图' : '标准')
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
                            Text('首图')
                              .fontSize(11)
                              .fontColor(this.palette.inkThird)
                              .onClick(() => {
                                this.store.setCoverPhoto(photo.key);
                              })
                          }
                        }

                        if (this.store.photos.length > 1) {
                          Row({ space: 8 }) {
                            if (idx < this.store.photos.length - 1) {
                              Text('‹ 后移')
                                .fontSize(10)
                                .fontColor(this.palette.inkThird)
                                .onClick(() => {
                                  ArtVennHaptics.trigger('selection_tick');
                                  this.store.movePhotoByKey(photo.key, 1);
                                })
                            }
                            if (idx > 0) {
                              Text('前移 ›')
                                .fontSize(10)
                                .fontColor(this.palette.inkThird)
                                .onClick(() => {
                                  ArtVennHaptics.trigger('selection_tick');
                                  this.store.movePhotoByKey(photo.key, -1);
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
                          Text(`上传 ${photo.uploadProgress}%`)
                            .fontSize(10)
                            .fontColor(this.palette.inkThird)
                        }
                      }
                      .width(114)
                    }, (p: ComposerPhotoEntry, idx: number) => `${p.key}_${idx}_${this.store.photos.length}_${p.uploadState}_${p.uploadProgress}_${p.qualityMode}_${this.store.coverKey === p.key ? 'c' : 'n'}_${this.editedThumbVersion}`)

                    // Leftmost `+` add tile at end of RTL unroll
                    Column({ space: 6 }) {
                      SymbolGlyph($r('sys.symbol.plus'))
                        .fontSize(22)
                        .fontColor([this.palette.seal])
                      Text('加图').fontSize(11).fontColor(this.palette.inkSecond)
                    }
                    .width(74)
                    .height(128)
                    .borderRadius(10)
                    .justifyContent(FlexAlign.Center)
                    .backgroundColor(this.palette.grouped)
                    .border({ width: 0.8, color: this.palette.borderRule, style: BorderStyle.Dashed })
                    .onClick(() => {
                      ArtVennHaptics.trigger('selection_tick');
                      this.onPickPhotos();
                    })

                    if (this.qaShowcaseEnabled && this.onAddQaSamplePhoto !== undefined) {
                      Column({ space: 6 }) {
                        SymbolGlyph($r('sys.symbol.paintbrush_pointed'))
                          .fontSize(18)
                          .fontColor([this.palette.seal])
                        Text('样图').fontSize(11).fontColor(this.palette.seal)
                      }
                      .width(68)
                      .height(128)
                      .borderRadius(10)
                      .justifyContent(FlexAlign.Center)
                      .backgroundColor(this.palette.sealWash)
                      .onClick(() => {
                        ArtVennHaptics.trigger('selection_tick');
                        if (this.onAddQaSamplePhoto !== undefined) {
                          this.onAddQaSamplePhoto();
                        }
                      })
                    }
                  }
                  .direction(Direction.Rtl)
                }
                .scrollable(ScrollDirection.Horizontal)
                .scrollBar(BarState.Off)
                .width('100%')
              }
            }
            .width('100%')

            // 24fp Song Title + 16fp Song Body directly on Xuan paper
            Column({ space: 4 }) {
              TextInput({ placeholder: '作品标题', text: this.store.titleInput })
                .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                .fontSize(24)
                .fontColor(this.palette.ink)
                .placeholderColor(this.palette.inkThird)
                .caretColor(this.palette.seal)
                .backgroundColor(Color.Transparent)
                .padding({ left: 0, right: 0, top: 6, bottom: 8 })
                .onChange((v: string) => {
                  this.store.titleInput = v;
                  this.store.markDirty();
                })
              if (countCodePoints(this.store.titleInput.trim()) > this.store.limits.titleMax * 0.8) {
                Text(`${countCodePoints(this.store.titleInput.trim())} / ${this.store.limits.titleMax}`)
                  .fontSize(11)
                  .fontColor(this.palette.inkThird)
                  .width('100%')
                  .textAlign(TextAlign.End)
              }
            }
            .width('100%')

            Column({ space: 8 }) {
              TextArea({ placeholder: '记述用笔、纸墨、临摹心得或器物出处（输入 @ 可提及书友）', text: this.store.bodyInput })
                .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                .fontSize(16)
                .lineHeight(25)
                .fontColor(this.palette.ink)
                .placeholderColor(this.palette.inkThird)
                .caretColor(this.palette.seal)
                .backgroundColor(Color.Transparent)
                .height(148)
                .padding({ left: 0, right: 0 })
                .onChange((v: string) => {
                  this.store.bodyInput = v;
                  this.store.markDirty();
                  const atIdx = v.lastIndexOf('@');
                  if (atIdx >= 0 && atIdx < v.length - 1) {
                    const tail = v.slice(atIdx + 1);
                    if (!tail.includes(' ') && !tail.includes('\n')) {
                      this.store.searchMentions(tail);
                    } else {
                      this.store.clearMentionSuggestions();
                    }
                  } else {
                    this.store.clearMentionSuggestions();
                  }
                })

              if (this.store.mentionCandidates.length > 0) {
                Flex({ wrap: FlexWrap.Wrap }) {
                  ForEach(this.store.mentionCandidates.slice(), (cand: MentionCandidate) => {
                    Text(`@${cand.handle} (${cand.displayName})`)
                      .fontSize(12)
                      .fontColor(this.palette.seal)
                      .padding({ left: 10, right: 10, top: 6, bottom: 6 })
                      .margin({ right: 8, bottom: 6 })
                      .borderRadius(HARMONY_RADII.capsuleVp)
                      .backgroundColor(this.palette.sealWash)
                      .onClick(() => {
                        this.store.insertMention(cand);
                      })
                  }, (c: MentionCandidate) => c.id)
                }
                .width('100%')
              }

              Row({ space: 14 }) {
                Text('@ 提及书友')
                  .fontSize(12)
                  .fontColor(this.palette.inkSecond)
                  .onClick(() => {
                    if (!this.store.bodyInput.endsWith('@')) {
                      this.store.bodyInput = `${this.store.bodyInput}@`;
                    }
                    this.store.mentionQuery = '';
                  })
                Blank()
                Text(`${countCodePoints(this.store.bodyInput.trim())} / ${this.store.limits.bodyMax}`)
                  .fontSize(11)
                  .fontColor(this.palette.inkThird)
              }
              .width('100%')
            }
            .width('100%')

            // 3 Quiet Hairline Rows (`作品性质` · `可见范围` · `时间轴词条`)
            Column() {
              Divider().color(this.palette.borderRule)

              // Row 1: 作品性质 (defaults to `未设置`, never silently `原创`!)
              Column({ space: 10 }) {
                Row() {
                  Text('作品性质')
                    .fontSize(15)
                    .fontColor(this.palette.ink)
                  Blank()
                  Text(this.authorshipLabel())
                    .fontSize(14)
                    .fontColor(this.store.authorshipKind === 'none' ? this.palette.inkThird : this.palette.seal)
                }
                .width('100%')

                Flex({ wrap: FlexWrap.Wrap }) {
                  this.AuthorshipChip('none', '未设置')
                  this.AuthorshipChip('original', '原创')
                  this.AuthorshipChip('copy_practice', '临摹习作')
                  this.AuthorshipChip('material_sharing', '资料分享')
                }
                .width('100%')

                if (this.store.authorshipKind === 'copy_practice' || this.store.authorshipKind === 'material_sharing') {
                  Column({ space: 8 }) {
                    TextInput({ placeholder: '原作名称（选填）', text: this.store.referenceTitleInput })
                      .height(42)
                      .borderRadius(HARMONY_RADII.filterCellVp)
                      .backgroundColor(this.palette.grouped)
                      .fontColor(this.palette.ink)
                      .caretColor(this.palette.seal)
                      .padding({ left: 12, right: 12 })
                      .onChange((v: string) => {
                        this.store.referenceTitleInput = v;
                        this.store.dirty = true;
                      })
                    TextInput({ placeholder: '原作者（选填）', text: this.store.originalAuthorInput })
                      .height(42)
                      .borderRadius(HARMONY_RADII.filterCellVp)
                      .backgroundColor(this.palette.grouped)
                      .fontColor(this.palette.ink)
                      .caretColor(this.palette.seal)
                      .padding({ left: 12, right: 12 })
                      .onChange((v: string) => {
                        this.store.originalAuthorInput = v;
                        this.store.dirty = true;
                      })
                    TextInput({ placeholder: '来源与备注（选填）', text: this.store.sourceNoteInput })
                      .height(42)
                      .borderRadius(HARMONY_RADII.filterCellVp)
                      .backgroundColor(this.palette.grouped)
                      .fontColor(this.palette.ink)
                      .caretColor(this.palette.seal)
                      .padding({ left: 12, right: 12 })
                      .onChange((v: string) => {
                        this.store.sourceNoteInput = v;
                        this.store.dirty = true;
                      })
                  }
                  .width('100%')
                }
              }
              .width('100%')
              .padding({ top: 14, bottom: 14 })

              Divider().color(this.palette.borderRule)

              // Row 2: 可见范围 (`公开` / `仅自己可见`)
              Flex({ wrap: FlexWrap.Wrap, justifyContent: FlexAlign.SpaceBetween, alignItems: ItemAlign.Center }) {
                Text('可见范围')
                  .fontSize(15)
                  .fontColor(this.palette.ink)
                  .margin({ right: 12, top: 6, bottom: 6 })
                Row({ space: 8 }) {
                  Text('公开')
                    .fontSize(13)
                    .fontWeight(this.store.visibility === 'public' ? FontWeight.Medium : FontWeight.Normal)
                    .fontColor(this.store.visibility === 'public' ? this.palette.onSeal : this.palette.inkSecond)
                    .padding({ left: 12, right: 12, top: 8, bottom: 8 })
                    .borderRadius(HARMONY_RADII.filterCellVp)
                    .backgroundColor(this.store.visibility === 'public' ? this.palette.seal : this.palette.grouped)
                    .onClick(() => {
                      ArtVennHaptics.trigger('selection_tick');
                      this.store.visibility = 'public';
                      this.store.markDirty();
                    })
                  Text('仅自己可见')
                    .fontSize(13)
                    .fontWeight(this.store.visibility === 'self' ? FontWeight.Medium : FontWeight.Normal)
                    .fontColor(this.store.visibility === 'self' ? this.palette.onSeal : this.palette.inkSecond)
                    .padding({ left: 12, right: 12, top: 8, bottom: 8 })
                    .borderRadius(HARMONY_RADII.filterCellVp)
                    .backgroundColor(this.store.visibility === 'self' ? this.palette.seal : this.palette.grouped)
                    .onClick(() => {
                      ArtVennHaptics.trigger('selection_tick');
                      this.store.visibility = 'self';
                      this.store.markDirty();
                    })
                }
                .margin({ top: 6, bottom: 6 })
              }
              .width('100%')
              .constraintSize({ minHeight: 52 })

              Divider().color(this.palette.borderRule)

              // Row 3: 时间轴词条
              Row({ space: 12 }) {
                Text('时间轴词条')
                  .fontSize(15)
                  .fontColor(this.palette.ink)
                Text(
                  this.store.contextTimelineEntryTitle.length > 0
                    ? this.store.contextTimelineEntryTitle
                    : '未关联（可从时间轴词条进入关联）'
                )
                  .fontSize(13)
                  .fontColor(
                    this.store.contextTimelineEntryTitle.length > 0 ? this.palette.seal : this.palette.inkThird
                  )
                  .textAlign(TextAlign.End)
                  .maxLines(2)
                  .textOverflow({ overflow: TextOverflow.Ellipsis })
                  .layoutWeight(1)
              }
              .width('100%')
              .constraintSize({ minHeight: 50 })

              Divider().color(this.palette.borderRule)
            }
            .width('100%')
          }
        .width('100%')
        .constraintSize({ maxWidth: this.useTwoColumnDesk ? 760 : 1200 })
        .padding({ left: ART_VENN_ADAPTIVE.sideMarginVp, right: ART_VENN_ADAPTIVE.sideMarginVp, top: 8, bottom: ART_VENN_WINDOW_INSETS.standaloneBottomPadVp + 16 })
      }
      .edgeEffect(EdgeEffect.Spring)
      .align(Alignment.Top)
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
        preferType: ART_VENN_ADAPTIVE.sheetPreferType,
        enableHoverMode: true,
        hoverModeArea: HoverModeAreaType.BOTTOM_SCREEN,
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

      // Vermilion SealSheet bottom-anchored confirmation sheet (centered card on unfolded foldables!)
      if (this.store.sealConfirmOpen) {
        Stack({ alignContent: this.useTwoColumnDesk ? Alignment.Center : Alignment.Bottom }) {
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
    .onAreaChange((_oldArea: Area, newArea: Area) => {
      const w = Number(newArea.width);
      if (Number.isFinite(w) && w > 180 && Math.abs(w - this.measuredWidthVp) >= 1) {
        this.measuredWidthVp = w;
      }
    })
  }
}
