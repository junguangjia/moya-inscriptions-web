import {
  ART_VENN_ADAPTIVE,
  ART_VENN_WINDOW_INSETS,
  ArtVennArtworkPlate,
  ArtVennFontRegistry,
  ArtVennHaptics,
  HARMONY_RADII,
  HARMONY_TYPOGRAPHY,
  HDS_CARD_RADIUS_VP,
  HDS_INNER_RADIUS_VP,
  HarmonyPalette,
  HdsCircularIconButton,
  HdsEmptyStateView,
  resolveHarmonyPalette
} from '@artvenn/design-system';
import {
  ArticleCollectionMember
} from '@artvenn/core-model';
import { NewsStore } from '../state/NewsStore';

/**
 * Pure HarmonyOS 6 HDS Article Collection (`专题`) dossier view:
 * `HdsCircularIconButton` top bar, 20 vp rounded member cards, `SymbolGlyph` chevrons,
 * and `EdgeEffect.Spring`.
 */
@ComponentV2
export struct CollectionDetailScreen {
  @Param @Require store: NewsStore;
  @Param isDark: boolean = false;
  @Param qaShowcaseEnabled: boolean = false;
  @Param resolveMediaUrl: (rawSrc: string) => string = (s: string) => s;
  @Param onBack: () => void = () => {};
  @Param onOpenArticle: (articleId: string) => void = () => {};
  @Param onOpenCatalog: (catalogId: string, titleHint: string) => void = () => {};

  @Computed
  get palette(): HarmonyPalette {
    return resolveHarmonyPalette(this.isDark);
  }

  build() {
    Column() {
      Row({ space: 10 }) {
        HdsCircularIconButton({
          symbol: $r('sys.symbol.chevron_left'),
          label: '返回',
          isDark: this.isDark,
          onTap: () => {
            this.onBack();
          }
        })

        Text(this.store.activeCollection?.category ?? '专题汇编')
          .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
          .fontSize(15)
          .fontColor(this.palette.inkSecond)
          .maxLines(1)
          .textOverflow({ overflow: TextOverflow.Ellipsis })
          .layoutWeight(1)
          .textAlign(TextAlign.Center)

        Row().width(40).height(40)
      }
      .width('100%')
      .padding({
        left: Math.max(14, ART_VENN_WINDOW_INSETS.leftVp),
        right: Math.max(14, ART_VENN_WINDOW_INSETS.rightVp),
        top: ART_VENN_WINDOW_INSETS.topBarPadVp,
        bottom: 6
      })

      if (this.store.collectionDetailLoading && this.store.activeCollection === undefined) {
        Column({ space: 10 }) {
          LoadingProgress().width(28).height(28).color(this.palette.seal)
          Text('正在载入专题…').fontSize(14).fontColor(this.palette.inkThird)
        }
        .width('100%')
        .layoutWeight(1)
        .justifyContent(FlexAlign.Center)
      } else if (this.store.collectionDetailError.length > 0 && this.store.activeCollection === undefined) {
        Column() {
          HdsEmptyStateView({
            symbol: $r('sys.symbol.exclamationmark_circle'),
            headline: '专题暂不可用',
            body: this.store.collectionDetailError,
            primaryActionLabel: '重试',
            isDark: this.isDark,
            onPrimaryAction: () => {
              this.store.openCollection(this.store.activeCollectionId);
            }
          })
        }
        .padding(24)
        .width('100%')
        .layoutWeight(1)
        .justifyContent(FlexAlign.Center)
      } else if (this.store.activeCollection !== undefined) {
        Scroll() {
          Column({ space: 14 }) {
            Column({ space: 12 }) {
              if (this.store.activeCollection.cover !== null && this.resolveMediaUrl(this.store.activeCollection.cover.src).length > 0) {
                Image(this.resolveMediaUrl(this.store.activeCollection.cover.src))
                  .width('100%')
                  .aspectRatio(16 / 9)
                  .borderRadius(HDS_INNER_RADIUS_VP)
                  .objectFit(ImageFit.Cover)
                  .backgroundColor(this.palette.mat)
              } else if (this.qaShowcaseEnabled && this.store.activeCollection.cover !== null) {
                Column() {
                  ArtVennArtworkPlate({
                    itemId: this.store.activeCollection.id,
                    mediaId: this.store.activeCollection.cover.id,
                    title: this.store.activeCollection.title,
                    subtitle: this.store.activeCollection.category ?? '',
                    isDark: this.isDark,
                    allowQaShowcase: this.qaShowcaseEnabled
                  })
                }
                .width('100%')
                .aspectRatio(16 / 9)
                .borderRadius(HDS_INNER_RADIUS_VP)
                .clip(true)
              }

              Row({ space: 8 }) {
                if (this.store.activeCollection.issue !== null) {
                  Text(this.store.activeCollection.issue)
                    .fontSize(11)
                    .fontWeight(FontWeight.Medium)
                    .fontColor(this.palette.seal)
                    .padding({ left: 8, right: 8, top: 3, bottom: 3 })
                    .borderRadius(HARMONY_RADII.sealStampVp)
                    .backgroundColor(this.palette.sealWash)
                }
                Text(`共收录 ${this.store.activeCollection.memberTotal} 篇目`)
                  .fontSize(12)
                  .fontColor(this.palette.inkThird)
              }

              Text(this.store.activeCollection.title)
                .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                .fontSize(HARMONY_TYPOGRAPHY.pageTitleFp)
                .fontColor(this.palette.ink)
                .textShadow(ArtVennFontRegistry.computeHairlineShadow(HARMONY_TYPOGRAPHY.pageTitleFp, this.palette.ink))
                .width('100%')

              if (this.store.activeCollection.subtitle !== null) {
                Text(this.store.activeCollection.subtitle)
                  .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                  .fontSize(16)
                  .fontColor(this.palette.inkSecond)
                  .width('100%')
              }

              if (this.store.activeCollection.summary !== null) {
                Text(this.store.activeCollection.summary)
                  .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                  .fontSize(15)
                  .lineHeight(26)
                  .fontColor(this.palette.inkSecond)
                  .width('100%')
              }
            }
            .width('100%')
            .padding(18)
            .borderRadius(HDS_CARD_RADIUS_VP)
            .backgroundColor(this.palette.raised)
            .shadow(this.isDark ? undefined : ShadowStyle.OUTER_DEFAULT_XS)
            .alignItems(HorizontalAlign.Start)

            ForEach(this.store.activeCollection.members.slice(), (member: ArticleCollectionMember, idx: number) => {
              if (member.kind === 'article' && member.article !== undefined) {
                Row({ space: 12 }) {
                  Column({ space: 5 }) {
                    Text(`文章 · ${member.article.byline}`)
                      .fontSize(11)
                      .fontWeight(FontWeight.Medium)
                      .fontColor(this.palette.seal)
                    Text(member.article.title)
                      .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                      .fontSize(18)
                      .fontColor(this.palette.ink)
                      .maxLines(2)
                      .textOverflow({ overflow: TextOverflow.Ellipsis })
                    if (member.article.summary !== null) {
                      Text(member.article.summary)
                        .fontSize(13)
                        .lineHeight(20)
                        .fontColor(this.palette.inkThird)
                        .maxLines(2)
                        .textOverflow({ overflow: TextOverflow.Ellipsis })
                    }
                  }
                  .alignItems(HorizontalAlign.Start)
                  .layoutWeight(1)

                  SymbolGlyph($r('sys.symbol.chevron_right'))
                    .fontSize(14)
                    .fontColor([this.palette.inkThird])
                }
                .width('100%')
                .padding(16)
                .borderRadius(HDS_CARD_RADIUS_VP)
                .backgroundColor(this.palette.raised)
                .shadow(this.isDark ? undefined : ShadowStyle.OUTER_DEFAULT_XS)
                .clickEffect({ level: ClickEffectLevel.LIGHT, scale: 0.98 })
                .onClick(() => {
                  const artId = member.article?.id;
                  if (artId !== undefined) {
                    ArtVennHaptics.trigger('selection_tick');
                    this.onOpenArticle(artId);
                  }
                })
              } else if (member.kind === 'catalog' && member.record !== undefined) {
                Row({ space: 12 }) {
                  if (member.record.representativeMedia !== undefined && this.resolveMediaUrl(member.record.representativeMedia.src).length > 0) {
                    Image(this.resolveMediaUrl(member.record.representativeMedia.src))
                      .width(56)
                      .height(56)
                      .borderRadius(10)
                      .objectFit(ImageFit.Cover)
                      .backgroundColor(this.palette.mat)
                  } else if (this.qaShowcaseEnabled && member.record.representativeMedia !== undefined) {
                    Column() {
                      ArtVennArtworkPlate({
                        itemId: member.record.id,
                        mediaId: member.record.representativeMedia.id,
                        title: member.record.title,
                        subtitle: '',
                        isDark: this.isDark,
                        allowQaShowcase: this.qaShowcaseEnabled
                      })
                    }
                    .width(56)
                    .height(56)
                    .borderRadius(10)
                    .clip(true)
                  }
                  Column({ space: 4 }) {
                    Text('碑帖档案')
                      .fontSize(11)
                      .fontColor(this.palette.inkThird)
                    Text(member.record.title)
                      .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                      .fontSize(17)
                      .fontColor(this.palette.ink)
                      .maxLines(2)
                      .textOverflow({ overflow: TextOverflow.Ellipsis })
                    if (member.record.periodLabel !== undefined) {
                      Text(member.record.periodLabel).fontSize(12).fontColor(this.palette.inkThird)
                    }
                  }
                  .alignItems(HorizontalAlign.Start)
                  .layoutWeight(1)

                  SymbolGlyph($r('sys.symbol.chevron_right'))
                    .fontSize(14)
                    .fontColor([this.palette.inkThird])
                }
                .width('100%')
                .padding(16)
                .borderRadius(HDS_CARD_RADIUS_VP)
                .backgroundColor(this.palette.raised)
                .shadow(this.isDark ? undefined : ShadowStyle.OUTER_DEFAULT_XS)
                .clickEffect({ level: ClickEffectLevel.LIGHT, scale: 0.98 })
                .onClick(() => {
                  const rec = member.record;
                  if (rec !== undefined) {
                    ArtVennHaptics.trigger('selection_tick');
                    this.onOpenCatalog(rec.id, rec.title);
                  }
                })
              }
            }, (member: ArticleCollectionMember, idx: number) => `cm_${member.kind}_${member.position}_${idx}`)
          }
          .width('100%')
          .constraintSize({ maxWidth: 880 })
          .padding({
            left: Math.max(ART_VENN_ADAPTIVE.sideMarginVp, ART_VENN_WINDOW_INSETS.leftVp),
            right: Math.max(ART_VENN_ADAPTIVE.sideMarginVp, ART_VENN_WINDOW_INSETS.rightVp),
            top: 10,
            bottom: ART_VENN_WINDOW_INSETS.standaloneBottomPadVp + 24
          })
        }
        .edgeEffect(EdgeEffect.Spring)
        .scrollBar(BarState.Off)
        .align(Alignment.Top)
        .width('100%')
        .layoutWeight(1)
      }
    }
    .width('100%')
    .height('100%')
    .backgroundColor(this.palette.paper)
  }
}
