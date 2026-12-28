import {
  ArticleBlock,
  ArticleDocument,
  ArticleLineSpacing,
  ArticleTextAlignment
} from '@artvenn/core-model';
import {
  ArtVennArtworkPlate,
  ArtVennFontRegistry,
  HarmonyPalette,
  resolveHarmonyPalette
} from '@artvenn/design-system';
import {
  RichSpanDescriptor,
  blockContentToRichSpans,
  resolveArticleHighlightHex,
  resolveArticleTextColorHex
} from './RichEditorSpanMapper';

interface PreviewBlockRow {
  readonly block: ArticleBlock;
  readonly depth: number;
  readonly ordinal: number;
}

function flattenForPreview(blocks: ReadonlyArray<ArticleBlock>, depth: number = 0): PreviewBlockRow[] {
  const out: PreviewBlockRow[] = [];
  let nextNum = 1;
  for (let i = 0; i < blocks.length; i++) {
    const b = blocks[i];
    let ord = 0;
    if (b.type === 'numberedListItem') {
      if (b.props.start !== undefined && b.props.start >= 1) {
        nextNum = b.props.start;
      }
      ord = nextNum;
      nextNum += 1;
    } else {
      nextNum = 1;
    }
    out.push({ block: b, depth, ordinal: ord });
    if (b.children.length > 0 && depth < 2) {
      const sub = flattenForPreview(b.children, depth + 1);
      for (let j = 0; j < sub.length; j++) {
        out.push(sub[j]);
      }
    }
  }
  return out;
}

/**
 * Full-fidelity native WYSIWYG BlockNote v1 preview rendered inside the
 * Article Editor's `校验与发布` sheet so authors inspect the exact published
 * reading appearance (inline styles, links, cropped images, galleries, catalog cards).
 */
@ComponentV2
export struct ArticlePreviewCanvas {
  @Param @Require title: string;
  @Param @Require authorDisplayName: string;
  @Param @Require document: ArticleDocument;
  @Param coverRefId: string | null = null;
  @Param isDark: boolean = false;
  @Param qaShowcaseEnabled: boolean = false;
  @Param resolveRefImageUrl: (refId: string | null | undefined) => string = () => '';
  @Param resolveRefSyntheticId: (refId: string | null | undefined) => string = () => '';
  @Param resolveCatalogTitle: (catalogId: string | undefined) => string = (id?: string) => id ?? '碑帖档案';
  @Param resolveCatalogMeta: (catalogId: string | undefined) => string = () => '';

  @Computed
  get palette(): HarmonyPalette {
    return resolveHarmonyPalette(this.isDark);
  }

  private mapAlign(a: ArticleTextAlignment | undefined): TextAlign {
    if (a === 'center') return TextAlign.Center;
    if (a === 'right') return TextAlign.End;
    if (a === 'justify') return TextAlign.JUSTIFY;
    return TextAlign.Start;
  }

  private mapLineHeight(sp: ArticleLineSpacing | undefined, base: number): number {
    if (sp === 'compact') return Math.round(base * 1.5);
    if (sp === 'relaxed') return Math.round(base * 2.15);
    return Math.round(base * 1.85);
  }

  @Builder
  StyledSpansText(block: ArticleBlock, fontSizeFp: number, defaultColor: string, isHeading: boolean) {
    Text() {
      ForEach(blockContentToRichSpans(block.content), (sp: RichSpanDescriptor, idx: number) => {
        Span(sp.text)
          .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
          .fontSize(fontSizeFp)
          .fontWeight(sp.bold ? FontWeight.Bold : (isHeading ? FontWeight.Medium : FontWeight.Normal))
          .fontStyle(sp.italic ? FontStyle.Italic : FontStyle.Normal)
          .fontColor(
            sp.textColor === 'default' && sp.href === undefined
              ? defaultColor
              : resolveArticleTextColorHex(sp.href !== undefined && sp.textColor === 'default' ? 'red' : sp.textColor, this.palette, this.isDark)
          )
          .decoration({
            type: (sp.underline || sp.href !== undefined) ? TextDecorationType.Underline : TextDecorationType.None,
            color: sp.href !== undefined ? this.palette.seal : defaultColor
          })
          .textBackgroundStyle({
            color: resolveArticleHighlightHex(sp.backgroundColor, this.palette, this.isDark),
            radius: 3
          })
      }, (_sp: RichSpanDescriptor, idx: number) => `pv_sp_${block.id}_${idx}`)
    }
    .width('100%')
    .textAlign(this.mapAlign(block.props.textAlignment))
    .lineHeight(this.mapLineHeight(block.props.lineSpacing, fontSizeFp))
  }

  @Builder
  PreviewBlockView(row: PreviewBlockRow) {
    if (row.block.type === 'heading') {
      Column() {
        this.StyledSpansText(row.block, row.block.props.level === 3 ? 18 : 21, this.palette.ink, true)
      }
      .width('100%')
      .padding({ top: 10, bottom: 2 })
    } else if (row.block.type === 'paragraph') {
      this.StyledSpansText(row.block, 15.5, this.palette.ink, false)
    } else if (row.block.type === 'quote') {
      Column() {
        this.StyledSpansText(row.block, 14.5, this.palette.inkSecond, false)
      }
      .width('100%')
      .padding({ left: 12, right: 10, top: 8, bottom: 8 })
      .backgroundColor(this.palette.grouped)
      .border({ width: { left: 2.5 }, color: this.palette.seal })
    } else if (row.block.type === 'bulletListItem') {
      Row({ space: 8 }) {
        Text(row.depth === 0 ? '·' : (row.depth === 1 ? '◦' : '▪'))
          .fontSize(16)
          .fontColor(this.palette.seal)
          .padding({ top: 2 })
        Column() {
          this.StyledSpansText(row.block, 15.5, this.palette.ink, false)
        }
        .layoutWeight(1)
      }
      .width('100%')
      .alignItems(VerticalAlign.Top)
      .padding({ left: row.depth * 18 })
    } else if (row.block.type === 'numberedListItem') {
      Row({ space: 8 }) {
        Text(`${row.ordinal}.`)
          .fontSize(13.5)
          .fontColor(this.palette.inkSecond)
          .padding({ top: 4 })
        Column() {
          this.StyledSpansText(row.block, 15.5, this.palette.ink, false)
        }
        .layoutWeight(1)
      }
      .width('100%')
      .alignItems(VerticalAlign.Top)
      .padding({ left: row.depth * 18 })
    } else if (row.block.type === 'divider') {
      Divider().color(this.palette.borderRule).margin({ top: 6, bottom: 6 })
    } else if (row.block.type === 'managedImage') {
      Column({ space: 5 }) {
        Column() {
          if (this.resolveRefImageUrl(row.block.props.refId).length > 0) {
            Image(this.resolveRefImageUrl(row.block.props.refId))
              .width(`${Math.round((row.block.props.displayWidth ?? 1) * 100)}%`)
              .aspectRatio(
                row.block.props.cropWidth !== undefined && row.block.props.cropHeight !== undefined
                  ? Math.max(0.4, Math.min(2.6, (1.5 * row.block.props.cropWidth) / Math.max(0.05, row.block.props.cropHeight)))
                  : 1.5
              )
              .objectFit(ImageFit.Cover)
              .backgroundColor(this.palette.mat)
          } else if (this.qaShowcaseEnabled && this.resolveRefSyntheticId(row.block.props.refId).startsWith('qa-m-')) {
            Column() {
              ArtVennArtworkPlate({
                itemId: '',
                mediaId: this.resolveRefSyntheticId(row.block.props.refId),
                title: row.block.props.caption ?? '',
                subtitle: '',
                isDark: this.isDark,
                allowQaShowcase: this.qaShowcaseEnabled
              })
            }
            .width(`${Math.round((row.block.props.displayWidth ?? 1) * 100)}%`)
            .aspectRatio(1.5)
            .clip(true)
          }
        }
        .width('100%')
        .alignItems(HorizontalAlign.Center)

        if ((row.block.props.caption ?? '').length > 0) {
          Text(row.block.props.caption ?? '')
            .fontSize(12)
            .fontColor(this.palette.inkThird)
            .textAlign(TextAlign.Center)
            .width('100%')
        }
      }
      .width('100%')
    } else if (row.block.type === 'imageGallery') {
      Scroll() {
        Row({ space: 8 }) {
          ForEach(
            (this.document.galleries[row.block.props.groupId ?? '']?.referenceIds ?? []).slice(),
            (refId: string) => {
              if (this.resolveRefImageUrl(refId).length > 0) {
                Image(this.resolveRefImageUrl(refId))
                  .width(156)
                  .height(112)
                  .objectFit(ImageFit.Cover)
                  .backgroundColor(this.palette.mat)
              } else if (this.qaShowcaseEnabled && this.resolveRefSyntheticId(refId).startsWith('qa-m-')) {
                Column() {
                  ArtVennArtworkPlate({
                    itemId: '',
                    mediaId: this.resolveRefSyntheticId(refId),
                    title: '',
                    subtitle: '',
                    isDark: this.isDark,
                    allowQaShowcase: this.qaShowcaseEnabled
                  })
                }
                .width(156)
                .height(112)
                .clip(true)
              }
            },
            (refId: string) => `pv_gal_${row.block.id}_${refId}`
          )
        }
      }
      .scrollable(ScrollDirection.Horizontal)
      .scrollBar(BarState.Off)
      .width('100%')
    } else if (row.block.type === 'catalogReference') {
      Row({ space: 10 }) {
        Column({ space: 3 }) {
          Text('引据碑帖档案')
            .fontSize(10)
            .fontColor(this.palette.seal)
          Text(this.resolveCatalogTitle(row.block.props.catalogId))
            .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
            .fontSize(15)
            .fontColor(this.palette.ink)
          if (this.resolveCatalogMeta(row.block.props.catalogId).length > 0) {
            Text(this.resolveCatalogMeta(row.block.props.catalogId))
              .fontSize(11)
              .fontColor(this.palette.inkThird)
          }
        }
        .alignItems(HorizontalAlign.Start)
        .layoutWeight(1)

        SymbolGlyph($r('sys.symbol.chevron_right'))
          .fontSize(13)
          .fontColor([this.palette.seal])
      }
      .width('100%')
      .padding(14)
      .borderRadius(14)
      .backgroundColor(this.palette.raised)
      .border({ width: 0.6, color: this.palette.borderRule })
    }
  }

  build() {
    Column({ space: 12 }) {
      // Cover banner if set
      if (this.coverRefId !== null && this.coverRefId.length > 0) {
        if (this.resolveRefImageUrl(this.coverRefId).length > 0) {
          Image(this.resolveRefImageUrl(this.coverRefId))
            .width('100%')
            .aspectRatio(1.6)
            .objectFit(ImageFit.Cover)
            .borderRadius(10)
            .backgroundColor(this.palette.mat)
        } else if (this.qaShowcaseEnabled && this.resolveRefSyntheticId(this.coverRefId).startsWith('qa-m-')) {
          Column() {
            ArtVennArtworkPlate({
              itemId: '',
              mediaId: this.resolveRefSyntheticId(this.coverRefId),
              title: this.title,
              subtitle: '',
              isDark: this.isDark,
              allowQaShowcase: this.qaShowcaseEnabled
            })
          }
          .width('100%')
          .aspectRatio(1.6)
          .borderRadius(10)
          .clip(true)
        }
      }

      // Editorial title & author byline
      Column({ space: 6 }) {
        Text(this.title.trim().length > 0 ? this.title.trim() : '无题专题')
          .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
          .fontSize(24)
          .lineHeight(32)
          .fontColor(this.palette.ink)
          .width('100%')
        Text(`${this.authorDisplayName} · 专题成文预览`)
          .fontSize(12)
          .fontColor(this.palette.inkThird)
          .width('100%')
      }
      .width('100%')
      .padding({ bottom: 8 })
      .border({ width: { bottom: 0.6 }, color: this.palette.borderRule })

      // Full BlockNote v1 body preview
      ForEach(flattenForPreview(this.document.blocks), (row: PreviewBlockRow) => {
        this.PreviewBlockView(row)
      }, (row: PreviewBlockRow) => `pv_blk_${row.block.id}`)
    }
    .width('100%')
    .padding(16)
    .borderRadius(16)
    .backgroundColor(this.palette.paper)
    .border({ width: 0.6, color: this.palette.borderRule })
  }
}
