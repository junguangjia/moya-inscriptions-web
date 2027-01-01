import {
  ArtVennArtworkPlate,
  ArtVennFontRegistry,
  ArtVennHaptics,
  HARMONY_RADII,
  HARMONY_TYPOGRAPHY,
  HarmonyPalette,
  resolveHarmonyPalette
} from '@artvenn/design-system';
import {
  ArticleBlock,
  ArticleCitation,
  ArticleDetail,
  ArticleDocument,
  ArticleInlineColor,
  ArticleInlineContent,
  ArticleLineSpacing,
  ArticleResolvedReference,
  ArticleSection,
  ArticleStyledText,
  ArticleTextAlignment
} from '@artvenn/core-model';

export interface FlattenedInlineRun {
  readonly key: string;
  readonly text: string;
  readonly bold: boolean;
  readonly italic: boolean;
  readonly underline: boolean;
  readonly textColor: ArticleInlineColor;
  readonly backgroundColor: ArticleInlineColor;
  readonly href: string | undefined;
}

export interface ArticleCropPlacement {
  readonly aspectRatio: number;
  readonly hasCrop: boolean;
  readonly imageWidthPercent: number;
  readonly imageHeightPercent: number;
  readonly offsetXPercent: number;
  readonly offsetYPercent: number;
}

/**
 * Computes clipped-frame crop placement matching Web `previewPlacement`
 * (`apps/web/features/publishing/ui/media/media-geometry.ts:326`):
 * uses the unclamped `naturalAspect = width / height` so tall steles (`0.25`)
 * and wide handscrolls (`5.0`) never distort strokes under `ImageFit.Fill`.
 */
export function computeArticleCropPlacement(
  naturalAspect: number,
  cropX?: number,
  cropY?: number,
  cropWidth?: number,
  cropHeight?: number
): ArticleCropPlacement {
  const rawAspect = Number.isFinite(naturalAspect) && naturalAspect > 0 ? naturalAspect : 1.5;
  if (
    cropX !== undefined &&
    cropY !== undefined &&
    cropWidth !== undefined &&
    cropHeight !== undefined &&
    Number.isFinite(cropX) &&
    Number.isFinite(cropY) &&
    Number.isFinite(cropWidth) &&
    Number.isFinite(cropHeight) &&
    cropX >= 0 &&
    cropY >= 0 &&
    cropWidth > 0 &&
    cropHeight > 0 &&
    cropX + cropWidth <= 1.0001 &&
    cropY + cropHeight <= 1.0001
  ) {
    const rawCroppedAspect = (rawAspect * cropWidth) / cropHeight;
    const croppedAspect = Math.max(0.15, Math.min(6.0, Number.isFinite(rawCroppedAspect) ? rawCroppedAspect : rawAspect));
    return {
      aspectRatio: croppedAspect,
      hasCrop: true,
      imageWidthPercent: (1 / cropWidth) * 100,
      imageHeightPercent: (1 / cropHeight) * 100,
      offsetXPercent: (-cropX / cropWidth) * 100,
      offsetYPercent: (-cropY / cropHeight) * 100
    };
  }
  return {
    aspectRatio: Math.max(0.5, Math.min(2.4, rawAspect)),
    hasCrop: false,
    imageWidthPercent: 100,
    imageHeightPercent: 100,
    offsetXPercent: 0,
    offsetYPercent: 0
  };
}

export interface NumberedBlockRow {
  readonly block: ArticleBlock;
  readonly depth: number;
  readonly listOrdinal: number;
}

/**
 * Flattens BlockNote v1 inline content (plain styled runs + safe links) into
 * ArkUI `Span`-ready segments while preserving every style attribute.
 */
export function flattenArticleInlineContent(
  content: ReadonlyArray<ArticleInlineContent> | undefined,
  blockId: string
): FlattenedInlineRun[] {
  if (content === undefined || content.length === 0) {
    return [];
  }
  const out: FlattenedInlineRun[] = [];
  let seq = 0;
  for (let i = 0; i < content.length; i++) {
    const part = content[i];
    if (part.type === 'text') {
      out.push({
        key: `${blockId}_r_${seq++}`,
        text: part.text,
        bold: part.styles.bold === true,
        italic: part.styles.italic === true,
        underline: part.styles.underline === true,
        textColor: part.styles.textColor ?? 'default',
        backgroundColor: part.styles.backgroundColor ?? 'default',
        href: undefined
      });
    } else if (part.type === 'link') {
      for (let j = 0; j < part.content.length; j++) {
        const sub: ArticleStyledText = part.content[j];
        out.push({
          key: `${blockId}_l_${seq++}`,
          text: sub.text,
          bold: sub.styles.bold === true,
          italic: sub.styles.italic === true,
          underline: true,
          textColor: sub.styles.textColor ?? 'red',
          backgroundColor: sub.styles.backgroundColor ?? 'default',
          href: part.href
        });
      }
    }
  }
  return out;
}

/**
 * Flattens nested BlockNote v1 blocks (up to depth 3) into an ordered display list,
 * computing exact consecutive numbered list ordinals (honoring `props.start`).
 */
export function flattenArticleBlocks(
  blocks: ReadonlyArray<ArticleBlock>,
  depth: number = 0
): NumberedBlockRow[] {
  const out: NumberedBlockRow[] = [];
  let nextNum = 1;
  for (let i = 0; i < blocks.length; i++) {
    const b = blocks[i];
    let ordinal = 0;
    if (b.type === 'numberedListItem') {
      if (b.props.start !== undefined && b.props.start >= 1) {
        nextNum = b.props.start;
      }
      ordinal = nextNum;
      nextNum += 1;
    } else {
      nextNum = 1;
    }
    out.push({ block: b, depth, listOrdinal: ordinal });
    if (b.children.length > 0 && depth < 2) {
      const nested = flattenArticleBlocks(b.children, depth + 1);
      for (let j = 0; j < nested.length; j++) {
        out.push(nested[j]);
      }
    }
  }
  return out;
}

/**
 * 100% Pure-Native ArkUI BlockNote v1 & Legacy Editorial Reader (`behavior-article-reading-semantics`):
 * - Zero WebView; renders all 9 BlockNote v1 block types on Xuan paper.
 * - Supports bold/italic/underline, 4 palette text colors, safe clickable HTTP(S) links,
 *   nested bullet/numbered lists up to depth 3, displayWidth/crop image framing,
 *   galleries, catalog references, and retained legacy sections + citations.
 */
@ComponentV2
export struct BlockNoteReaderView {
  @Param @Require article: ArticleDetail;
  @Param isDark: boolean = false;
  @Param qaShowcaseEnabled: boolean = false;
  @Param resolveMediaUrl: (rawSrc: string) => string = (s: string) => s;
  @Param onOpenUrl: (url: string) => void = () => {};
  @Param onOpenCatalog: (catalogId: string, titleHint: string) => void = () => {};

  @Computed
  get palette(): HarmonyPalette {
    return resolveHarmonyPalette(this.isDark);
  }

  private resolveColor(colorName: ArticleInlineColor): string {
    if (colorName === 'red') {
      return this.palette.seal;
    }
    if (colorName === 'gray') {
      return this.palette.inkThird;
    }
    if (colorName === 'brown') {
      return this.isDark ? '#C49A76' : '#6B4A30';
    }
    return this.palette.ink;
  }

  private resolveHighlightBackground(colorName: ArticleInlineColor): string {
    if (colorName === 'red') {
      return this.palette.sealWash;
    }
    if (colorName === 'gray') {
      return this.palette.slot;
    }
    if (colorName === 'brown') {
      return this.isDark ? '#3F3328' : '#ECE2D4';
    }
    return '#00000000';
  }

  private resolveAlignment(alignment: ArticleTextAlignment | undefined): TextAlign {
    if (alignment === 'center') {
      return TextAlign.Center;
    }
    if (alignment === 'right') {
      return TextAlign.End;
    }
    if (alignment === 'justify') {
      return TextAlign.JUSTIFY;
    }
    return TextAlign.Start;
  }

  private resolveLineHeight(spacing: ArticleLineSpacing | undefined, base: number): number {
    if (spacing === 'compact') {
      return Math.round(base * 1.5);
    }
    if (spacing === 'relaxed') {
      return Math.round(base * 2.2);
    }
    return Math.round(base * 1.9);
  }

  private resolveRefMediaSrc(
    refId: string | undefined,
    resolvedRefs: Record<string, ArticleResolvedReference> | undefined
  ): string {
    if (refId === undefined || resolvedRefs === undefined) {
      return '';
    }
    const entry = resolvedRefs[refId];
    if (entry === undefined) {
      return '';
    }
    if (entry.type === 'managed' && entry.workMedia !== undefined) {
      return this.resolveMediaUrl(entry.workMedia.src);
    }
    if (entry.type === 'catalog' && entry.catalogMedia !== undefined) {
      return this.resolveMediaUrl(entry.catalogMedia.src);
    }
    return '';
  }

  private resolveRefAspect(
    refId: string | undefined,
    resolvedRefs: Record<string, ArticleResolvedReference> | undefined
  ): number {
    if (refId === undefined || resolvedRefs === undefined) {
      return 16 / 10;
    }
    const entry = resolvedRefs[refId];
    if (entry?.type === 'managed' && entry.workMedia !== undefined && entry.workMedia.width > 0 && entry.workMedia.height > 0) {
      return entry.workMedia.width / entry.workMedia.height;
    }
    if (entry?.type === 'catalog' && entry.catalogMedia !== undefined && entry.catalogMedia.width > 0 && entry.catalogMedia.height > 0) {
      return entry.catalogMedia.width / entry.catalogMedia.height;
    }
    return 16 / 10;
  }

  private refCatalogId(doc: ArticleDocument, refId: string | undefined): string | undefined {
    if (refId === undefined) {
      return undefined;
    }
    const ref = doc.references[refId];
    return ref !== undefined && ref.type === 'catalog' ? ref.catalogId : undefined;
  }

  private resolveRefMediaId(
    refId: string | undefined,
    resolvedRefs: Record<string, ArticleResolvedReference> | undefined
  ): string {
    if (refId === undefined || resolvedRefs === undefined) {
      return '';
    }
    const entry = resolvedRefs[refId];
    if (entry === undefined) {
      return '';
    }
    if (entry.type === 'managed' && entry.workMedia !== undefined) {
      return entry.workMedia.id;
    }
    if (entry.type === 'catalog' && entry.catalogMedia !== undefined) {
      return entry.catalogMedia.id;
    }
    return '';
  }

  private isRefUnavailable(
    refId: string | undefined,
    resolvedRefs: Record<string, ArticleResolvedReference> | undefined
  ): boolean {
    if (refId === undefined || resolvedRefs === undefined) {
      return true;
    }
    const entry = resolvedRefs[refId];
    return entry === undefined || entry.type === 'unavailable';
  }

  @Builder
  RichInlineText(
    block: ArticleBlock,
    fontSizeFp: number,
    defaultColor: string
  ) {
    Text() {
      ForEach(flattenArticleInlineContent(block.content, block.id), (run: FlattenedInlineRun) => {
        Span(run.text)
          .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
          .fontSize(fontSizeFp)
          .fontWeight(run.bold ? FontWeight.Medium : FontWeight.Normal)
          .fontStyle(run.italic ? FontStyle.Italic : FontStyle.Normal)
          .decoration({
            type: run.underline ? TextDecorationType.Underline : TextDecorationType.None,
            color: run.href !== undefined ? this.palette.seal : defaultColor
          })
          .fontColor(run.textColor === 'default' && run.href === undefined ? defaultColor : this.resolveColor(run.textColor))
          .textBackgroundStyle({
            color: this.resolveHighlightBackground(run.backgroundColor),
            radius: 3
          })
          .onClick(() => {
            if (run.href !== undefined) {
              ArtVennHaptics.trigger('selection_tick');
              this.onOpenUrl(run.href);
            }
          })
      }, (run: FlattenedInlineRun) => run.key)
    }
    .width('100%')
    .textAlign(this.resolveAlignment(block.props.textAlignment))
    .lineHeight(this.resolveLineHeight(block.props.lineSpacing, fontSizeFp))
  }

  @Builder
  CroppedManagedImageFrame(
    src: string,
    mediaId: string,
    widthPercent: number,
    placement: ArticleCropPlacement,
    catId: string | undefined,
    caption: string
  ) {
    Column() {
      Stack({ alignContent: Alignment.TopStart }) {
        if (src.length === 0 && this.qaShowcaseEnabled) {
          ArtVennArtworkPlate({
            itemId: catId ?? this.article.id,
            mediaId: mediaId,
            title: caption,
            subtitle: '',
            isDark: this.isDark,
            allowQaShowcase: this.qaShowcaseEnabled
          })
            .width('100%')
            .height('100%')
        } else if (placement.hasCrop) {
          Image(src)
            .width(`${placement.imageWidthPercent.toFixed(3)}%`)
            .height(`${placement.imageHeightPercent.toFixed(3)}%`)
            .position({
              x: `${placement.offsetXPercent.toFixed(3)}%`,
              y: `${placement.offsetYPercent.toFixed(3)}%`
            })
            .objectFit(ImageFit.Fill)
        } else {
          Image(src)
            .width('100%')
            .height('100%')
            .objectFit(ImageFit.Contain)
        }
      }
      .width(`${widthPercent}%`)
      .aspectRatio(placement.aspectRatio)
      .clip(true)
      .backgroundColor(this.palette.mat)
      .onClick(() => {
        if (catId !== undefined) {
          ArtVennHaptics.trigger('selection_tick');
          this.onOpenCatalog(catId, caption);
        }
      })
    }
    .width('100%')
    .alignItems(HorizontalAlign.Center)
  }

  @Builder
  ManagedImageBlockView(block: ArticleBlock, doc: ArticleDocument) {
    Column({ space: 6 }) {
      if (this.isRefUnavailable(block.props.refId, this.article.resolvedReferences)) {
        Text('关联图片暂不可见')
          .fontSize(13)
          .fontColor(this.palette.inkThird)
          .width('100%')
          .padding(18)
          .textAlign(TextAlign.Center)
          .backgroundColor(this.palette.grouped)
          .border({ width: 0.6, color: this.palette.borderRule })
      } else {
        this.CroppedManagedImageFrame(
          this.resolveRefMediaSrc(block.props.refId, this.article.resolvedReferences),
          this.resolveRefMediaId(block.props.refId, this.article.resolvedReferences),
          Math.round(Math.max(15, Math.min(100, (Number.isFinite(block.props.displayWidth) ? (block.props.displayWidth as number) : 1) * 100))),
          computeArticleCropPlacement(
            this.resolveRefAspect(block.props.refId, this.article.resolvedReferences),
            block.props.cropX,
            block.props.cropY,
            block.props.cropWidth,
            block.props.cropHeight
          ),
          this.refCatalogId(doc, block.props.refId),
          block.props.caption ?? ''
        )
      }

      if (block.props.caption !== undefined && block.props.caption.length > 0) {
        Text(block.props.caption)
          .fontSize(12)
          .lineHeight(18)
          .fontColor(this.palette.inkThird)
          .textAlign(TextAlign.Center)
          .width('100%')
      }
    }
    .width('100%')
    .padding({ top: 6, bottom: 6 })
  }

  @Builder
  ImageGalleryBlockView(block: ArticleBlock, doc: ArticleDocument) {
    if (block.props.groupId !== undefined && doc.galleries[block.props.groupId] !== undefined) {
      Scroll() {
        Row({ space: 10 }) {
          ForEach(doc.galleries[block.props.groupId].referenceIds.slice(), (refId: string) => {
            if (!this.isRefUnavailable(refId, this.article.resolvedReferences)) {
              if (this.resolveRefMediaSrc(refId, this.article.resolvedReferences).length > 0) {
                Image(this.resolveRefMediaSrc(refId, this.article.resolvedReferences))
                  .width(240)
                  .height(176)
                  .objectFit(ImageFit.Contain)
                  .backgroundColor(this.palette.mat)
                  .onClick(() => {
                    const catId = this.refCatalogId(doc, refId);
                    if (catId !== undefined) {
                      ArtVennHaptics.trigger('selection_tick');
                      this.onOpenCatalog(catId, '');
                    }
                  })
              } else if (this.qaShowcaseEnabled) {
                Column() {
                  ArtVennArtworkPlate({
                    itemId: this.refCatalogId(doc, refId) ?? this.article.id,
                    mediaId: this.resolveRefMediaId(refId, this.article.resolvedReferences),
                    title: '',
                    subtitle: '',
                    isDark: this.isDark,
                    allowQaShowcase: this.qaShowcaseEnabled
                  })
                }
                .width(240)
                .height(176)
                .borderRadius(12)
                .clip(true)
                .onClick(() => {
                  const catId = this.refCatalogId(doc, refId);
                  if (catId !== undefined) {
                    ArtVennHaptics.trigger('selection_tick');
                    this.onOpenCatalog(catId, '');
                  }
                })
              }
            } else {
              Column() {
                Text('图片暂不可见').fontSize(12).fontColor(this.palette.inkThird)
              }
              .width(200)
              .height(176)
              .justifyContent(FlexAlign.Center)
              .backgroundColor(this.palette.grouped)
            }
          }, (refId: string) => `${block.id}_gal_${refId}`)
        }
      }
      .scrollable(ScrollDirection.Horizontal)
      .scrollBar(BarState.Off)
      .width('100%')
      .padding({ top: 6, bottom: 6 })
    } else {
      Text('图集暂不可见')
        .fontSize(13)
        .fontColor(this.palette.inkThird)
        .width('100%')
        .padding(14)
        .textAlign(TextAlign.Center)
        .backgroundColor(this.palette.grouped)
        .border({ width: 0.6, color: this.palette.borderRule })
    }
  }

  @Builder
  DocumentBlockRow(row: NumberedBlockRow, doc: ArticleDocument) {
    if (row.block.type === 'heading') {
      Column() {
        this.RichInlineText(
          row.block,
          row.block.props.level === 3 ? 18 : HARMONY_TYPOGRAPHY.sectionTitleFp,
          this.palette.ink
        )
      }
      .width('100%')
      .padding({ top: row.block.props.level === 3 ? 12 : 18, bottom: 4 })
    } else if (row.block.type === 'paragraph') {
      this.RichInlineText(row.block, HARMONY_TYPOGRAPHY.bodyFp, this.palette.ink)
    } else if (row.block.type === 'bulletListItem') {
      Row({ space: 8 }) {
        Text(row.depth === 0 ? '·' : (row.depth === 1 ? '◦' : '▪'))
          .fontSize(16)
          .fontColor(this.palette.seal)
          .padding({ top: 3 })
        Column() {
          this.RichInlineText(row.block, HARMONY_TYPOGRAPHY.bodyFp, this.palette.ink)
        }
        .layoutWeight(1)
      }
      .width('100%')
      .alignItems(VerticalAlign.Top)
      .padding({ left: row.depth * 18 })
    } else if (row.block.type === 'numberedListItem') {
      Row({ space: 8 }) {
        Text(`${row.listOrdinal}.`)
          .fontSize(14)
          .fontColor(this.palette.inkSecond)
          .padding({ top: 5 })
        Column() {
          this.RichInlineText(row.block, HARMONY_TYPOGRAPHY.bodyFp, this.palette.ink)
        }
        .layoutWeight(1)
      }
      .width('100%')
      .alignItems(VerticalAlign.Top)
      .padding({ left: row.depth * 18 })
    } else if (row.block.type === 'quote') {
      Column() {
        this.RichInlineText(row.block, 15, this.palette.inkSecond)
      }
      .width('100%')
      .padding({ left: 14, right: 12, top: 10, bottom: 10 })
      .backgroundColor(this.palette.grouped)
      .border({ width: { left: 2.5 }, color: this.palette.seal })
    } else if (row.block.type === 'divider') {
      Divider()
        .color(this.palette.borderRule)
        .margin({ top: 10, bottom: 10 })
    } else if (row.block.type === 'managedImage') {
      this.ManagedImageBlockView(row.block, doc)
    } else if (row.block.type === 'imageGallery') {
      this.ImageGalleryBlockView(row.block, doc)
    } else if (row.block.type === 'catalogReference' && row.block.props.catalogId !== undefined) {
      Row({ space: 10 }) {
        Column({ space: 3 }) {
          Text('引据碑帖档案')
            .fontSize(11)
            .fontColor(this.palette.seal)
          Text('查看关联碑帖与释文')
            .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
            .fontSize(15)
            .fontColor(this.palette.ink)
        }
        .alignItems(HorizontalAlign.Start)
        .layoutWeight(1)

        Row({ space: 3 }) {
          Text('展阅档案')
            .fontSize(13)
            .fontWeight(FontWeight.Medium)
            .fontColor(this.palette.seal)
          SymbolGlyph($r('sys.symbol.chevron_right'))
            .fontSize(13)
            .fontColor([this.palette.seal])
        }
      }
      .width('100%')
      .padding(16)
      .backgroundColor(this.palette.raised)
      .border({ width: 0.6, color: this.palette.borderRule })
      .borderRadius(20)
      .onClick(() => {
        const catId = row.block.props.catalogId;
        if (catId !== undefined) {
          ArtVennHaptics.trigger('selection_tick');
          this.onOpenCatalog(catId, '');
        }
      })
    }
  }

  build() {
    Column({ space: 14 }) {
      // Optional intro lead
      if (this.article.intro !== null && this.article.intro.length > 0) {
        Text(this.article.intro)
          .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
          .fontSize(16)
          .lineHeight(28)
          .fontColor(this.palette.inkSecond)
          .width('100%')
          .padding({ left: 12, top: 8, bottom: 8 })
          .border({ width: { left: 2 }, color: this.palette.borderRule })
      }

      // Rich BlockNote v1 document OR retained legacy sections
      if (this.article.document !== undefined) {
        ForEach(flattenArticleBlocks(this.article.document.blocks), (row: NumberedBlockRow) => {
          this.DocumentBlockRow(row, this.article.document!)
        }, (row: NumberedBlockRow) => `bn_${row.block.id}`)
      } else {
        ForEach(this.article.sections.slice(), (sec: ArticleSection, idx: number) => {
          Column({ space: 10 }) {
            if (sec.heading !== null && sec.heading.length > 0) {
              Text(sec.heading)
                .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                .fontSize(HARMONY_TYPOGRAPHY.sectionTitleFp)
                .fontColor(this.palette.ink)
                .width('100%')
                .padding({ top: 10 })
            }
            ForEach(sec.paragraphs.slice(), (para: string, pIdx: number) => {
              Text(para)
                .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                .fontSize(HARMONY_TYPOGRAPHY.bodyFp)
                .lineHeight(28)
                .fontColor(this.palette.ink)
                .width('100%')
            }, (para: string, pIdx: number) => `sec_${idx}_p_${pIdx}`)

            if (sec.image !== null && this.resolveMediaUrl(sec.image.src).length > 0) {
              Image(this.resolveMediaUrl(sec.image.src))
                .width('100%')
                .aspectRatio(sec.image.height > 0 ? Math.max(0.5, Math.min(2.4, sec.image.width / sec.image.height)) : 1.5)
                .objectFit(ImageFit.Contain)
                .backgroundColor(this.palette.mat)
              if (sec.imageCaption !== null && sec.imageCaption.length > 0) {
                Text(sec.imageCaption)
                  .fontSize(12)
                  .fontColor(this.palette.inkThird)
                  .textAlign(TextAlign.Center)
                  .width('100%')
              }
            }
          }
          .width('100%')
        }, (_sec: ArticleSection, idx: number) => `legacy_sec_${idx}`)
      }

      // Scholarly citations
      if (this.article.citations.length > 0) {
        Column({ space: 8 }) {
          Divider().color(this.palette.borderRule).margin({ top: 8 })
          Text('参考与征引')
            .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
            .fontSize(16)
            .fontColor(this.palette.ink)
            .width('100%')
          ForEach(this.article.citations.slice(), (cite: ArticleCitation, idx: number) => {
            Column({ space: 3 }) {
              Text(`${idx + 1}. ${cite.text}`)
                .fontSize(13)
                .lineHeight(20)
                .fontColor(this.palette.inkSecond)
                .width('100%')
              if (cite.url !== null) {
                Row({ space: 4 }) {
                  Text('查看外部出处')
                    .fontSize(12)
                    .fontColor(this.palette.seal)
                  SymbolGlyph($r('sys.symbol.arrow_up_right'))
                    .fontSize(12)
                    .fontColor([this.palette.seal])
                }
                .onClick(() => {
                  if (cite.url !== null) {
                    ArtVennHaptics.trigger('selection_tick');
                    this.onOpenUrl(cite.url);
                  }
                })
              }
            }
            .width('100%')
            .alignItems(HorizontalAlign.Start)
          }, (cite: ArticleCitation, idx: number) => `acite_${idx}_${cite.text}`)
        }
        .width('100%')
      }
    }
    .width('100%')
  }
}
