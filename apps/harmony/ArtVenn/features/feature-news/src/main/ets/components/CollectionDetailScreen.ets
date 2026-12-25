import {
  ArtVennFontRegistry,
  ArtVennHaptics,
  HARMONY_RADII,
  HARMONY_SPACING,
  HARMONY_TYPOGRAPHY,
  HarmonyPalette,
  resolveHarmonyPalette
} from '@artvenn/design-system';
import {
  ArticleCollectionMember
} from '@artvenn/core-model';
import { NewsStore } from '../state/NewsStore';

/**
 * Full-screen native Article Collection (`专题`) dossier view:
 * displays editorial metadata and ordered `article` + `catalog` members.
 */
@ComponentV2
export struct CollectionDetailScreen {
  @Param @Require store: NewsStore;
  @Param isDark: boolean = false;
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
        Text('←')
          .fontSize(20)
          .fontColor(this.palette.ink)
          .width(44)
          .height(44)
          .textAlign(TextAlign.Center)
          .onClick(() => {
            ArtVennHaptics.trigger('selection_tick');
            this.onBack();
          })

        Text(this.store.activeCollection?.category ?? '专题汇编')
          .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
          .fontSize(15)
          .fontColor(this.palette.inkSecond)
          .layoutWeight(1)
          .textAlign(TextAlign.Center)

        Row().width(44).height(44)
      }
      .width('100%')
      .padding({ left: 10, right: 14, top: 8, bottom: 8 })
      .border({ width: { bottom: 0.5 }, color: this.palette.borderRule })

      if (this.store.collectionDetailLoading && this.store.activeCollection === undefined) {
        Column({ space: 10 }) {
          LoadingProgress().width(28).height(28).color(this.palette.seal)
          Text('正在载入专题…').fontSize(14).fontColor(this.palette.inkThird)
        }
        .width('100%')
        .layoutWeight(1)
        .justifyContent(FlexAlign.Center)
      } else if (this.store.collectionDetailError.length > 0 && this.store.activeCollection === undefined) {
        Column({ space: 12 }) {
          Text(this.store.collectionDetailError).fontSize(14).fontColor(this.palette.inkSecond)
          Button('重试')
            .type(ButtonType.Capsule)
            .backgroundColor(this.palette.seal)
            .fontColor(this.palette.onSeal)
            .height(38)
            .onClick(() => {
              this.store.openCollection(this.store.activeCollectionId);
            })
        }
        .width('100%')
        .layoutWeight(1)
        .justifyContent(FlexAlign.Center)
      } else if (this.store.activeCollection !== undefined) {
        Scroll() {
          Column({ space: 18 }) {
            if (this.store.activeCollection.cover !== null && this.resolveMediaUrl(this.store.activeCollection.cover.src).length > 0) {
              Image(this.resolveMediaUrl(this.store.activeCollection.cover.src))
                .width('100%')
                .aspectRatio(16 / 9)
                .objectFit(ImageFit.Cover)
                .backgroundColor(this.palette.mat)
            }

            Column({ space: 8 }) {
              Row({ space: 8 }) {
                if (this.store.activeCollection.issue !== null) {
                  Text(this.store.activeCollection.issue)
                    .fontSize(11)
                    .fontColor(this.palette.seal)
                    .padding({ left: 7, right: 7, top: 2, bottom: 2 })
                    .borderRadius(HARMONY_RADII.sealStampVp)
                    .border({ width: 0.6, color: this.palette.seal })
                }
                Text(`共收录 ${this.store.activeCollection.memberTotal} 篇目`)
                  .fontSize(12)
                  .fontColor(this.palette.inkThird)
              }

              Text(this.store.activeCollection.title)
                .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                .fontSize(HARMONY_TYPOGRAPHY.pageTitleFp)
                .fontColor(this.palette.ink)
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
            .alignItems(HorizontalAlign.Start)
            .padding({ bottom: 12 })
            .border({ width: { bottom: 0.5 }, color: this.palette.borderRule })

            ForEach(this.store.activeCollection.members.slice(), (member: ArticleCollectionMember, idx: number) => {
              if (member.kind === 'article' && member.article !== undefined) {
                Row({ space: 12 }) {
                  Column({ space: 5 }) {
                    Text(`文章 · ${member.article.byline}`)
                      .fontSize(11)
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

                  Text('展阅 →').fontSize(12).fontColor(this.palette.inkThird)
                }
                .width('100%')
                .padding({ top: 10, bottom: 12 })
                .border({ width: { bottom: 0.5 }, color: this.palette.borderRule })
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
                      .objectFit(ImageFit.Cover)
                      .backgroundColor(this.palette.mat)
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

                  Text('→').fontSize(14).fontColor(this.palette.inkThird)
                }
                .width('100%')
                .padding({ top: 10, bottom: 12 })
                .border({ width: { bottom: 0.5 }, color: this.palette.borderRule })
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
          .padding({
            left: HARMONY_SPACING.sideMarginVp,
            right: HARMONY_SPACING.sideMarginVp,
            top: 14,
            bottom: 40
          })
        }
        .width('100%')
        .layoutWeight(1)
      }
    }
    .width('100%')
    .height('100%')
    .backgroundColor(this.palette.paper)
  }
}
