import { describe, expect, it } from '@ohos/hypium';
import {
  ArticleBlock,
  ArticleBlockEdit,
  ArticleDocument,
  ArticleGalleryGroup,
  ArticleMediaReference,
  createEmptyArticleDocument
} from '@artvenn/core-model';
import {
  ARTICLE_UNDO_MAX_STEPS,
  ArticleUndoHistory,
  appendSafeLinkToBlock,
  applyLinkToRange,
  applyLocalBlockEdits,
  applyStyleToRange,
  convertBlockType,
  detectMarkdownBlockShortcut,
  extractBlockPlainText,
  extractStyleAtRange,
  indentListItemBlock,
  insertBlockAfter,
  insertImageGalleryIntoDoc,
  insertManagedImageIntoDoc,
  mergeBlockWithPrevious,
  outdentListItemBlock,
  pruneUnusedReferencesAndGalleries,
  splitBlockAtOffset,
  updateBlockInlineStyle,
  updateBlockTextPreservingStyle,
  updateManagedImageBlockFrame,
  validateArticleDraftLocal
} from '../main/ets/BlockNoteDocumentEngine';

export default function articleEditorEngineUnitTest(): void {
  describe('EngineArticleEditorBlockNoteSuite', () => {
    it('constructs all 9 BlockNote v1 block types, enforces depth-3 nesting, safe links, and crop bounds', 0, () => {
      let doc: ArticleDocument = createEmptyArticleDocument();
      const firstId = doc.blocks[0].id;
      doc = convertBlockType(doc, firstId, 'heading', 2);
      doc = updateBlockTextPreservingStyle(doc, firstId, '论颜鲁公行书');
      doc = updateBlockInlineStyle(doc, firstId, { bold: true, textColor: 'red', backgroundColor: 'gray' });

      const pBlock: ArticleBlock = {
        id: 'p_body',
        type: 'paragraph',
        props: { lineSpacing: 'relaxed', textAlignment: 'justify' },
        content: [{ type: 'text', text: '颜真卿书风雄浑，', styles: {} }],
        children: []
      };
      doc = insertBlockAfter(doc, firstId, pBlock);
      const withSafeLink = appendSafeLinkToBlock(doc, 'p_body', '参见拓本', 'http://archive.example.org/yan');
      expect(withSafeLink !== undefined).assertTrue();
      doc = withSafeLink!;
      // Reject unsafe javascript: link cleanly
      expect(appendSafeLinkToBlock(doc, 'p_body', 'bad', 'javascript:alert(1)')).assertUndefined();

      // Nested lists up to depth 3
      const l1: ArticleBlock = { id: 'l1', type: 'bulletListItem', props: {}, content: [{ type: 'text', text: '一级', styles: {} }], children: [] };
      const l2: ArticleBlock = { id: 'l2', type: 'numberedListItem', props: { start: 1 }, content: [{ type: 'text', text: '二级', styles: {} }], children: [] };
      const l3: ArticleBlock = { id: 'l3', type: 'bulletListItem', props: {}, content: [{ type: 'text', text: '三级', styles: {} }], children: [] };
      doc = insertBlockAfter(doc, 'p_body', l1);
      doc = insertBlockAfter(doc, 'l1', l2);
      doc = insertBlockAfter(doc, 'l2', l3);
      doc = indentListItemBlock(doc, 'l2');
      doc = indentListItemBlock(doc, 'l3'); // now depth 2 under l1
      // Nest l3 under l2 -> depth 3
      doc = indentListItemBlock(doc, 'l3');
      expect(validateArticleDraftLocal('颜真卿论', null, doc).ok).assertTrue();
      doc = outdentListItemBlock(doc, 'l3');

      // Quote, Divider, ManagedImage with resize & crop, ImageGallery, CatalogReference
      doc = insertBlockAfter(doc, 'l1', { id: 'q1', type: 'quote', props: {}, content: [{ type: 'text', text: '引文', styles: {} }], children: [] });
      doc = insertBlockAfter(doc, 'q1', { id: 'd1', type: 'divider', props: {}, children: [] });
      doc = insertManagedImageIntoDoc(
        doc,
        'd1',
        { type: 'managed', itemId: 'media-item-0123456789abcdef0123456789abcdef' },
        '祭侄文稿局部',
        '局部图',
        0.75
      );
      const imgBlock = doc.blocks.find((b) => b.type === 'managedImage')!;
      doc = updateManagedImageBlockFrame(doc, imgBlock.id, {
        displayWidth: 0.6,
        cropX: 0.1,
        cropY: 0.1,
        cropWidth: 0.5,
        cropHeight: 0.5
      });
      doc = insertImageGalleryIntoDoc(doc, imgBlock.id, [
        { type: 'catalog', catalogId: 'cat-1', mediaId: 'm-1' },
        { type: 'catalog', catalogId: 'cat-1', mediaId: 'm-2' }
      ]);
      doc = insertBlockAfter(doc, doc.blocks[doc.blocks.length - 1].id, {
        id: 'catref1',
        type: 'catalogReference',
        props: { catalogId: 'cat-1' },
        children: []
      });

      const validation = validateArticleDraftLocal('颜真卿行书研究', null, doc);
      expect(validation.ok).assertTrue();
      expect(validation.blockCount >= 9).assertTrue();
      expect(extractBlockPlainText(doc.blocks[0])).assertEqual('论颜鲁公行书');

      // Invalid crop fails validation
      const badCropDoc = updateManagedImageBlockFrame(doc, imgBlock.id, {
        cropX: 0.8,
        cropY: 0.8,
        cropWidth: 0.5,
        cropHeight: 0.5
      });
      expect(validateArticleDraftLocal('颜真卿行书研究', null, badCropDoc).ok).assertFalse();
    });

    it('applies contract block edits (insert/replace/move/remove) and enforces 20-step undo/redo', 0, () => {
      const base = createEmptyArticleDocument();
      const startId = base.blocks[0].id;
      const edits: ArticleBlockEdit[] = [
        {
          type: 'insert',
          afterBlockId: startId,
          block: { id: 'b2', type: 'paragraph', props: {}, content: [{ type: 'text', text: '第二段', styles: {} }], children: [] }
        },
        {
          type: 'replace',
          block: { id: startId, type: 'paragraph', props: {}, content: [{ type: 'text', text: '首段', styles: {} }], children: [] }
        },
        {
          type: 'move',
          blockId: 'b2',
          afterBlockId: null
        }
      ];
      const edited = applyLocalBlockEdits(base, edits);
      expect(edited !== undefined).assertTrue();
      expect(edited!.blocks[0].id).assertEqual('b2');
      expect(edited!.blocks[1].id).assertEqual(startId);

      // 20-step undo history caps at ARTICLE_UNDO_MAX_STEPS
      const history = new ArticleUndoHistory();
      let title = '第0版';
      for (let i = 1; i <= 25; i++) {
        history.record({ title, coverRefId: null, document: base });
        title = `第${i}版`;
      }
      expect(history.undoDepth()).assertEqual(ARTICLE_UNDO_MAX_STEPS);
      const undone = history.undo({ title, coverRefId: null, document: base });
      expect(undone?.title).assertEqual('第24版');
      expect(history.canRedo()).assertTrue();
      const redone = history.redo(undone!);
      expect(redone?.title).assertEqual('第25版');
    });

    it('lifts_non_list_insert_out_of_nested_list_guards_managed_image_convert_and_prunes_unused_refs', 0, () => {
      let doc: ArticleDocument = createEmptyArticleDocument();
      const firstId = doc.blocks[0].id;
      const l1: ArticleBlock = { id: 'nl1', type: 'bulletListItem', props: {}, content: [{ type: 'text', text: '外层', styles: {} }], children: [] };
      const l2: ArticleBlock = { id: 'nl2', type: 'bulletListItem', props: {}, content: [{ type: 'text', text: '内层', styles: {} }], children: [] };
      doc = insertBlockAfter(doc, firstId, l1);
      doc = insertBlockAfter(doc, 'nl1', l2);
      doc = indentListItemBlock(doc, 'nl2');

      // Inserting a non-list block after a nested list item MUST lift it to root so schema stays valid!
      const para: ArticleBlock = { id: 'p_after_nest', type: 'paragraph', props: {}, content: [{ type: 'text', text: '正文回归根级', styles: {} }], children: [] };
      doc = insertBlockAfter(doc, 'nl2', para);
      expect(validateArticleDraftLocal('嵌套测试', null, doc).ok).assertTrue();
      expect(doc.blocks.some((b) => b.id === 'p_after_nest')).assertTrue();

      // Converting a managedImage block into a paragraph MUST be refused to avoid wiping media references!
      doc = insertManagedImageIntoDoc(
        doc,
        'p_after_nest',
        { type: 'managed', itemId: 'media-item-0123456789abcdef0123456789abcdef' },
        '图注',
        '替代文本',
        0.8
      );
      const img = doc.blocks.find((b) => b.type === 'managedImage')!;
      const afterConvert = convertBlockType(doc, img.id, 'paragraph');
      expect(afterConvert.blocks.find((b) => b.id === img.id)?.type).assertEqual('managedImage');

      // Orphaned reference / gallery entries are pruned while referenced ones (and coverRefId) stay intact!
      const refs: Record<string, ArticleMediaReference> = {};
      refs['ref_keep'] = { type: 'managed', itemId: 'media-item-0123456789abcdef0123456789abcdef' };
      refs['ref_orphan'] = { type: 'managed', itemId: 'media-item-ffffffffffffffffffffffffffffffff' };
      const gals: Record<string, ArticleGalleryGroup> = {};
      gals['gal_orphan'] = { referenceIds: ['ref_orphan'] };
      const withOrphans: ArticleDocument = {
        format: 'blocknote',
        version: 1,
        blocks: doc.blocks,
        references: refs,
        galleries: gals
      };
      const pruned = pruneUnusedReferencesAndGalleries(withOrphans, 'ref_keep');
      expect(pruned.references['ref_keep'] !== undefined).assertTrue();
      expect(pruned.references['ref_orphan']).assertUndefined();
      expect(pruned.galleries['gal_orphan']).assertUndefined();
    });

    it('applies_character_range_styles_and_inline_links_splits_merges_and_detects_markdown_shortcuts', 0, () => {
      let doc: ArticleDocument = createEmptyArticleDocument();
      const firstId = doc.blocks[0].id;
      doc = updateBlockTextPreservingStyle(doc, firstId, '永和九年岁在癸丑');

      // Apply bold + red strictly to substring [2, 4) ("九年"), leaving "永和" and "岁在癸丑" unstyled!
      doc = applyStyleToRange(doc, firstId, 2, 4, { bold: true, textColor: 'red' });
      const runs = doc.blocks[0].content ?? [];
      expect(runs.length).assertEqual(3);
      expect(extractStyleAtRange(runs, 0, 1).bold).assertFalse();
      expect(extractStyleAtRange(runs, 2, 4).bold).assertTrue();
      expect(extractStyleAtRange(runs, 2, 4).textColor).assertEqual('red');
      expect(extractStyleAtRange(runs, 5, 6).bold).assertFalse();

      // Wrap [4, 8) ("岁在癸丑") with an inline HTTPS link, then verify validation passes
      const linked = applyLinkToRange(doc, firstId, 4, 8, 'https://archive.example.org/lanting');
      expect(linked !== undefined).assertTrue();
      doc = linked!;
      expect(extractStyleAtRange(doc.blocks[0].content, 5, 6).linkHref).assertEqual('https://archive.example.org/lanting');
      expect(validateArticleDraftLocal('兰亭考', null, doc).ok).assertTrue();

      // Split block at offset 4: first half keeps "永和九年" (bold red on "九年"), second half gets linked "岁在癸丑"!
      const splitRes = splitBlockAtOffset(doc, firstId, 4);
      doc = splitRes.doc;
      expect(doc.blocks.length).assertEqual(2);
      expect(extractBlockPlainText(doc.blocks[0])).assertEqual('永和九年');
      expect(extractBlockPlainText(doc.blocks[1])).assertEqual('岁在癸丑');
      expect(extractStyleAtRange(doc.blocks[1].content, 1, 2).linkHref).assertEqual('https://archive.example.org/lanting');

      // Merge second block back with previous via Backspace at offset 0
      const mergeRes = mergeBlockWithPrevious(doc, splitRes.targetBlockId);
      expect(mergeRes.handled).assertTrue();
      expect(mergeRes.targetBlockId).assertEqual(firstId);
      expect(mergeRes.caretOffset).assertEqual(4);
      expect(mergeRes.doc.blocks.length).assertEqual(1);
      expect(extractBlockPlainText(mergeRes.doc.blocks[0])).assertEqual('永和九年岁在癸丑');

      // Markdown block shortcut detection
      expect(detectMarkdownBlockShortcut('## 第一章')?.targetType).assertEqual('heading');
      expect(detectMarkdownBlockShortcut('### 小节')?.headingLevel).assertEqual(3);
      expect(detectMarkdownBlockShortcut('- 列表项')?.targetType).assertEqual('bulletListItem');
      expect(detectMarkdownBlockShortcut('1. 编号')?.targetType).assertEqual('numberedListItem');
      expect(detectMarkdownBlockShortcut('> 碑文')?.targetType).assertEqual('quote');
      expect(detectMarkdownBlockShortcut('---')?.kind).assertEqual('divider');
    });
  });
}
