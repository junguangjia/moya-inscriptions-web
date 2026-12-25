import { describe, it, expect } from '@ohos/hypium';
import {
  DEFAULT_COLOPHON_REPLY_VERTICAL_CONFIG,
  chunkVerticalColumns,
  layoutVerticalText,
  tokenizeVerticalParagraph
} from '../../Index';

export default function verticalTextUnitTest() {
  describe('VerticalTextUnitTest', () => {
    it('tokenizes_surrogate_pairs_tate_chu_yoko_and_classical_punctuation', 0, () => {
      const extB = '\uD842\uDFB7';
      const tokens = tokenizeVerticalParagraph(`永和9年「${extB}」。`);
      expect(tokens[0].text).assertEqual('永');
      expect(tokens[2].kind).assertEqual('tate_chu_yoko');
      expect(tokens[2].text).assertEqual('9');
      expect(tokens[4].kind).assertEqual('punctuation_rotate');
      expect(tokens[4].rotateDeg).assertEqual(90);
      expect(tokens[5].text).assertEqual(extB);
      expect(tokens[7].kind).assertEqual('punctuation_corner');
    });

    it('enforces_strict_kinsoku_no_leading_period_and_no_orphan_opening_bracket', 0, () => {
      // 3 chars per column: height 72 / step 24 = 3
      const cols = layoutVerticalText('甲乙丙。丁戊', {
        fontSizeFp: 20,
        columnWidthVp: 36,
        maxColumnHeightVp: 72,
        glyphStepVp: 24,
        showColumnRules: true,
        indentTopChars: 0
      });
      // Period hangs at foot of col 0 rather than leading col 1.
      expect(cols.length).assertEqual(2);
      expect(cols[0].tokens.length).assertEqual(4);
      expect(cols[0].tokens[3].text).assertEqual('。');
      expect(cols[1].tokens[0].text).assertEqual('丁');

      // Consecutive closing punctuation (」。) at column end both hang so neither starts col 1.
      const pairCols = layoutVerticalText('甲乙丙」。丁戊', {
        fontSizeFp: 20,
        columnWidthVp: 36,
        maxColumnHeightVp: 72,
        glyphStepVp: 24,
        showColumnRules: true,
        indentTopChars: 0
      });
      expect(pairCols.length).assertEqual(2);
      expect(pairCols[0].tokens.length).assertEqual(5);
      expect(pairCols[1].tokens[0].text).assertEqual('丁');

      // Opening bracket '「' at char 3 moves cleanly to top of col 1.
      const bracketCols = layoutVerticalText('甲乙「丙丁', {
        fontSizeFp: 20,
        columnWidthVp: 36,
        maxColumnHeightVp: 72,
        glyphStepVp: 24,
        showColumnRules: true,
        indentTopChars: 0
      });
      expect(bracketCols[0].tokens.length).assertEqual(2);
      expect(bracketCols[1].tokens[0].text).assertEqual('「');
    });

    it('supports_two_char_reply_indent_and_chunks_long_transcriptions', 0, () => {
      const replyCols = layoutVerticalText('此拓极精，墨色沉厚。', DEFAULT_COLOPHON_REPLY_VERTICAL_CONFIG);
      expect(replyCols.length > 0).assertTrue();
      expect(replyCols[0].indentTopChars).assertEqual(2);

      const longText = '永和九年岁在癸丑暮春之初会于会稽山阴之兰亭修禊事也。'.repeat(60);
      const cols = layoutVerticalText(longText);
      const chunks = chunkVerticalColumns(cols, 10);
      expect(chunks.length > 5).assertTrue();
    });
  });
}
