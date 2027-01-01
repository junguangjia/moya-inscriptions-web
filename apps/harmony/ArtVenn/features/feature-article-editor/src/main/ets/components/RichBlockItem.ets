import {
  ArticleBlock,
  ArticleBlockType,
  ArticleInlineColor,
  ArticleInlineContent,
  ArticleLineSpacing,
  ArticleTextAlignment
} from '@artvenn/core-model';
import {
  ArtVennFontRegistry,
  ArtVennHaptics,
  HarmonyPalette,
  resolveHarmonyPalette
} from '@artvenn/design-system';
import {
  RawRichSpanReadback,
  RichSpanDescriptor,
  blockContentToRichSpans,
  resolveArticleHighlightHex,
  resolveArticleTextColorHex,
  richSpanReadbacksToBlockContent
} from './RichEditorSpanMapper';

export interface ActiveTypingStyleState {
  readonly bold: boolean;
  readonly italic: boolean;
  readonly underline: boolean;
  readonly textColor: ArticleInlineColor;
  readonly backgroundColor: ArticleInlineColor;
}

/**
 * Native HarmonyOS 6 `RichEditor` block surface (`RichBlockItem` — r14):
 * - True character-level inline formatting (bold, italic, underline, 4 ink colors, 4 highlight
 *   washes, and clickable inline links) inside every textual BlockNote v1 block.
 * - Zero IME flicker: typing updates store via `onSyncContent` WITHOUT forcing re-hydration;
 *   re-hydration runs ONLY when `documentEpoch` or block typography/alignment changes.
 * - Natural `Enter` splits blocks cleanly; `Backspace` at offset 0 outdents / unwraps / merges!
 * - Native `.bindMenu(...)` action handle replaces layout-jumping inline text strips.
 */
@ComponentV2
export struct RichBlockItem {
  @Param @Require block: ArticleBlock;
  @Param depth: number = 0;
  @Param ordinal: number = 1;
  @Param isActive: boolean = false;
  @Param isDark: boolean = false;
  @Param documentEpoch: number = 0;
  @Param focusTargetBlockId: string = '';
  @Param focusTargetCaretOffset: number = -1;
  @Param focusRequestSeq: number = 0;
  @Param typingStyle: ActiveTypingStyleState = {
    bold: false,
    italic: false,
    underline: false,
    textColor: 'default',
    backgroundColor: 'default'
  };
  @Param typingStyleSeq: number = 0;
  @Param canDelete: boolean = true;

  @Param onSelectBlock: (blockId: string) => void = () => {};
  @Param onSelectionChanged: (blockId: string, start: number, end: number) => void = () => {};
  @Param onSyncContent: (blockId: string, content: ReadonlyArray<ArticleInlineContent>) => void = () => {};
  @Param onEnterSplit: (blockId: string, offset: number) => void = () => {};
  @Param onBackspaceAtStart: (blockId: string) => void = () => {};
  @Param onCheckMarkdownShortcut: (blockId: string, plainText: string) => boolean = () => false;
  @Param onConvertBlock: (blockId: string, type: ArticleBlockType, level?: 2 | 3) => void = () => {};
  @Param onMoveBlock: (blockId: string, delta: -1 | 1) => void = () => {};
  @Param onInsertBelow: (blockId: string) => void = () => {};
  @Param onDeleteBlock: (blockId: string) => void = () => {};

  private readonly controller: RichEditorController = new RichEditorController();
  private editorReady: boolean = false;
  private hydrating: boolean = false;
  private lastHydratedKey: string = '';

  @Computed
  get palette(): HarmonyPalette {
    return resolveHarmonyPalette(this.isDark);
  }

  private blockFontSizeFp(): number {
    if (this.block.type === 'heading') {
      return this.block.props.level === 3 ? 19 : 22;
    }
    if (this.block.type === 'quote') {
      return 15.5;
    }
    return 16.5;
  }

  private blockLineHeightFp(): number {
    const base = this.blockFontSizeFp();
    const sp: ArticleLineSpacing | undefined = this.block.props.lineSpacing;
    if (sp === 'compact') {
      return Math.round(base * 1.48);
    }
    if (sp === 'relaxed') {
      return Math.round(base * 2.12);
    }
    return Math.round(base * 1.78);
  }

  private baseFontWeight(): FontWeight {
    return this.block.type === 'heading' ? FontWeight.Medium : FontWeight.Normal;
  }

  private mapTextAlign(align: ArticleTextAlignment | undefined): TextAlign {
    if (align === 'center') return TextAlign.Center;
    if (align === 'right') return TextAlign.End;
    if (align === 'justify') return TextAlign.JUSTIFY;
    return TextAlign.Start;
  }

  private buildRichTextStyle(
    bold: boolean,
    italic: boolean,
    underline: boolean,
    textColor: ArticleInlineColor,
    backgroundColor: ArticleInlineColor,
    isLink: boolean
  ): RichEditorTextStyle {
    const defaultHex = this.block.type === 'quote' ? this.palette.inkSecond : this.palette.ink;
    const fg = textColor === 'default' && !isLink
      ? defaultHex
      : resolveArticleTextColorHex(isLink && textColor === 'default' ? 'red' : textColor, this.palette, this.isDark);
    const bg = resolveArticleHighlightHex(backgroundColor, this.palette, this.isDark);
    const style: RichEditorTextStyle = {
      fontFamily: ArtVennFontRegistry.resolveFamily('editorial'),
      fontSize: this.blockFontSizeFp(),
      lineHeight: this.blockLineHeightFp(),
      fontWeight: bold ? FontWeight.Bold : this.baseFontWeight(),
      fontStyle: italic ? FontStyle.Italic : FontStyle.Normal,
      fontColor: fg,
      decoration: {
        type: (underline || isLink) ? TextDecorationType.Underline : TextDecorationType.None,
        color: fg
      },
      textBackgroundStyle: {
        color: bg,
        radius: 3
      }
    };
    return style;
  }

  private hydrationKey(): string {
    return `${this.block.id}|${this.block.type}|${this.block.props.level ?? ''}|${this.block.props.textAlignment ?? ''}|${this.block.props.lineSpacing ?? ''}|${this.documentEpoch}|${this.isDark ? 'd' : 'l'}`;
  }

  private hydrateControllerFromBlock(force: boolean): void {
    if (!this.editorReady) {
      return;
    }
    const key = this.hydrationKey();
    if (!force && key === this.lastHydratedKey) {
      return;
    }
    this.lastHydratedKey = key;
    this.hydrating = true;
    try {
      this.controller.deleteSpans();
      const spans: RichSpanDescriptor[] = blockContentToRichSpans(this.block.content);
      const textAlign = this.mapTextAlign(this.block.props.textAlignment);
      for (let i = 0; i < spans.length; i++) {
        const sp = spans[i];
        const isLink = sp.href !== undefined && sp.href.length > 0;
        const opts: RichEditorTextSpanOptions = {
          style: this.buildRichTextStyle(sp.bold, sp.italic, sp.underline, sp.textColor, sp.backgroundColor, isLink),
          paragraphStyle: { textAlign },
          urlStyle: isLink ? { url: sp.href! } : undefined
        };
        this.controller.addTextSpan(sp.text, opts);
      }
      this.controller.setTypingStyle(
        this.buildRichTextStyle(false, false, false, 'default', 'default', false)
      );
      if (spans.length > 0) {
        this.controller.updateParagraphStyle({
          start: 0,
          end: -1,
          style: { textAlign }
        });
      }
    } catch {
      // Headless unit-test hosts without full RichEditor runtime ignore controller errors.
    } finally {
      this.hydrating = false;
    }
  }

  private applyTypingStyleToController(): void {
    if (!this.editorReady || !this.isActive) {
      return;
    }
    try {
      this.controller.setTypingStyle(
        this.buildRichTextStyle(
          this.typingStyle.bold,
          this.typingStyle.italic,
          this.typingStyle.underline,
          this.typingStyle.textColor,
          this.typingStyle.backgroundColor,
          false
        )
      );
    } catch {
      // Ignore if controller detached.
    }
  }

  private applyFocusIfTargeted(): void {
    if (!this.editorReady || this.focusTargetBlockId !== this.block.id) {
      return;
    }
    try {
      focusControl.requestFocus(`art_blk_${this.block.id}`);
      if (this.focusTargetCaretOffset >= 0) {
        this.controller.setCaretOffset(this.focusTargetCaretOffset);
      }
    } catch {
      // Ignore focus failures on detached nodes.
    }
  }

  @Monitor('documentEpoch', 'isDark', 'block')
  onStructuralOrEpochChanged(): void {
    this.hydrateControllerFromBlock(false);
    this.applyFocusIfTargeted();
  }

  @Monitor('focusRequestSeq')
  onFocusRequestSeqChanged(): void {
    this.applyFocusIfTargeted();
  }

  @Monitor('typingStyleSeq')
  onTypingStyleSeqChanged(): void {
    this.applyTypingStyleToController();
  }

  private readSpansBack(): ArticleInlineContent[] {
    const raw: RawRichSpanReadback[] = [];
    try {
      const spans = this.controller.getSpans();
      if (spans === undefined) {
        return [];
      }
      for (let i = 0; i < spans.length; i++) {
        const sp = spans[i] as RichEditorTextSpanResult;
        if (sp.value === undefined || sp.textStyle === undefined) {
          continue;
        }
        const fg = typeof sp.textStyle.fontColor === 'string' ? sp.textStyle.fontColor : '';
        const bgRaw = sp.textStyle.textBackgroundStyle?.color;
        const bg = typeof bgRaw === 'string' ? bgRaw : '';
        const urlRaw = sp.urlStyle?.url;
        const url = typeof urlRaw === 'string' ? urlRaw : '';
        raw.push({
          value: sp.value,
          fontWeight: typeof sp.textStyle.fontWeight === 'number' ? sp.textStyle.fontWeight : 400,
          isItalic: sp.textStyle.fontStyle === FontStyle.Italic,
          isUnderlined: sp.textStyle.decoration?.type === TextDecorationType.Underline,
          fontColorHex: fg,
          bgColorHex: bg,
          url
        });
      }
    } catch {
      return [];
    }
    return richSpanReadbacksToBlockContent(raw, this.palette, this.isDark);
  }

  private extractPlainFromReadback(content: ReadonlyArray<ArticleInlineContent>): string {
    let out = '';
    for (let i = 0; i < content.length; i++) {
      const part = content[i];
      if (part.type === 'text') {
        out += part.text;
      } else {
        for (let j = 0; j < part.content.length; j++) {
          out += part.content[j].text;
        }
      }
    }
    return out;
  }

  private placeholderCopy(): string {
    if (this.block.type === 'heading') {
      return this.block.props.level === 3 ? '三级小节标题…' : '二级章节标题…';
    }
    if (this.block.type === 'quote') {
      return '输入引文或碑刻录文…';
    }
    if (this.block.type === 'bulletListItem' || this.block.type === 'numberedListItem') {
      return '列表条目…';
    }
    return '落笔成文（输入 ## 标题、- 列表、> 引文）…';
  }

  @Builder
  BlockActionMenu() {
    Menu() {
      MenuItem({ content: '正文段落' })
        .onClick(() => {
          this.onConvertBlock(this.block.id, 'paragraph');
        })
      MenuItem({ content: '二级标题 (H2)' })
        .onClick(() => {
          this.onConvertBlock(this.block.id, 'heading', 2);
        })
      MenuItem({ content: '三级标题 (H3)' })
        .onClick(() => {
          this.onConvertBlock(this.block.id, 'heading', 3);
        })
      MenuItem({ content: '引文块' })
        .onClick(() => {
          this.onConvertBlock(this.block.id, 'quote');
        })
      MenuItem({ content: '无序列表' })
        .onClick(() => {
          this.onConvertBlock(this.block.id, 'bulletListItem');
        })
      MenuItem({ content: '有序列表' })
        .onClick(() => {
          this.onConvertBlock(this.block.id, 'numberedListItem');
        })
      MenuItem({ content: '上移一段' })
        .onClick(() => {
          this.onMoveBlock(this.block.id, -1);
        })
      MenuItem({ content: '下移一段' })
        .onClick(() => {
          this.onMoveBlock(this.block.id, 1);
        })
      MenuItem({ content: '下方插入空段' })
        .onClick(() => {
          this.onInsertBelow(this.block.id);
        })
      if (this.canDelete) {
        MenuItem({ content: '删除此块' })
          .contentFontColor(this.palette.seal)
          .onClick(() => {
            this.onDeleteBlock(this.block.id);
          })
      }
    }
  }

  build() {
    Row({ space: 8 }) {
      // Quiet block-type leading indicator
      if (this.block.type === 'quote') {
        Column()
          .width(2.5)
          .constraintSize({ minHeight: 28 })
          .backgroundColor(this.palette.seal)
          .borderRadius(1.25)
          .margin({ top: 6, bottom: 4 })
      } else if (this.block.type === 'bulletListItem') {
        Text(this.depth === 0 ? '·' : (this.depth === 1 ? '◦' : '▪'))
          .fontSize(18)
          .fontWeight(FontWeight.Bold)
          .fontColor(this.palette.seal)
          .padding({ top: 4 })
      } else if (this.block.type === 'numberedListItem') {
        Text(`${this.ordinal}.`)
          .fontSize(14)
          .fontWeight(FontWeight.Medium)
          .fontColor(this.palette.inkSecond)
          .padding({ top: 7 })
      } else if (this.block.type === 'heading') {
        Text(this.block.props.level === 3 ? 'H3' : 'H2')
          .fontSize(10)
          .fontWeight(FontWeight.Medium)
          .fontColor(this.palette.seal)
          .padding({ left: 4, right: 4, top: 2, bottom: 2 })
          .margin({ top: 8 })
          .borderRadius(4)
          .backgroundColor(this.palette.sealWash)
      }

      // Genuine native HarmonyOS RichEditor for per-character inline styles & links!
      RichEditor({ controller: this.controller })
        .id(`art_blk_${this.block.id}`)
        .placeholder(this.placeholderCopy(), {
          fontColor: this.palette.inkThird,
          font: {
            size: this.blockFontSizeFp(),
            family: ArtVennFontRegistry.resolveFamily('editorial'),
            weight: this.baseFontWeight(),
            style: FontStyle.Normal
          }
        })
        .caretColor(this.palette.seal)
        .backgroundColor(Color.Transparent)
        .padding({ left: 2, right: 2, top: 4, bottom: 4 })
        .constraintSize({ minHeight: this.block.type === 'heading' ? 40 : 34 })
        .layoutWeight(1)
        .onReady(() => {
          this.editorReady = true;
          this.hydrateControllerFromBlock(true);
          this.applyFocusIfTargeted();
        })
        .onFocus(() => {
          this.onSelectBlock(this.block.id);
        })
        .onSelectionChange((range: RichEditorRange) => {
          const s = range.start ?? 0;
          const e = range.end ?? s;
          this.onSelectionChanged(this.block.id, s, e);
        })
        .aboutToIMEInput((value: RichEditorInsertValue): boolean => {
          if (value.insertValue === '\n' || value.insertValue === '\r\n') {
            const content = this.readSpansBack();
            this.onSyncContent(this.block.id, content);
            this.onEnterSplit(this.block.id, value.insertOffset);
            return false;
          }
          return true;
        })
        .aboutToDelete((value: RichEditorDeleteValue): boolean => {
          if (
            value.direction === RichEditorDeleteDirection.BACKWARD &&
            value.offset === 0 &&
            value.length === 0
          ) {
            this.onBackspaceAtStart(this.block.id);
            return false;
          }
          return true;
        })
        .onKeyEvent((e: KeyEvent) => {
          // Catch Backspace on empty block where IME may not emit aboutToDelete
          if (e.type === KeyType.Down && e.keyCode === 2055) {
            const caret = this.controller.getCaretOffset();
            if (caret <= 0) {
              this.onBackspaceAtStart(this.block.id);
            }
          }
        })
        .onDidChange(() => {
          if (this.hydrating || !this.editorReady) {
            return;
          }
          const content = this.readSpansBack();
          const plain = this.extractPlainFromReadback(content);
          if (plain.length <= 16 && this.onCheckMarkdownShortcut(this.block.id, plain)) {
            return;
          }
          this.onSyncContent(this.block.id, content);
        })

      // Subtle quiet action menu button (appears on active block only — zero layout jump!)
      if (this.isActive) {
        Row() {
          SymbolGlyph($r('sys.symbol.ellipsis_circle'))
            .fontSize(17)
            .fontColor([this.palette.inkThird])
        }
        .width(28)
        .height(28)
        .margin({ top: 4 })
        .justifyContent(FlexAlign.Center)
        .bindMenu(this.BlockActionMenu())
        .onClick(() => {
          ArtVennHaptics.trigger('selection_tick');
        })
      }
    }
    .width('100%')
    .alignItems(VerticalAlign.Top)
    .padding({
      left: (this.block.type === 'quote' ? 12 : 8) + this.depth * 20,
      right: 4,
      top: this.block.type === 'heading' ? 10 : (this.block.type === 'quote' ? 8 : 2),
      bottom: this.block.type === 'quote' ? 8 : 2
    })
    .backgroundColor(this.block.type === 'quote' ? this.palette.grouped : Color.Transparent)
    .borderRadius(this.block.type === 'quote' ? 8 : 0)
    .border({
      width: { left: this.isActive && this.block.type !== 'quote' ? 2 : 0 },
      color: this.palette.seal
    })
    .onClick(() => {
      this.onSelectBlock(this.block.id);
    })
  }
}
