import { describe, expect, it } from '@ohos/hypium';
import {
  ArticleBlock,
  ArticleBlockEdit,
  ArticleDocument,
  createEmptyArticleDocument
} from '@artvenn/core-model';
import {
  ARTICLE_UNDO_MAX_STEPS,
  ArticleUndoHistory,
  appendSafeLinkToBlock,
  applyLocalBlockEdits,
  convertBlockType,
  extractBlockPlainText,
  indentListItemBlock,
  insertBlockAfter,
  insertImageGalleryIntoDoc,
  insertManagedImageIntoDoc,
  outdentListItemBlock,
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
  });
}
