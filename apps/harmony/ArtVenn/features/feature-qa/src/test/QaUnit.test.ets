import { describe, it, expect } from '@ohos/hypium';
import { isQaSyntheticId } from '@artvenn/core-model';
import {
  buildQaCatalogDetail,
  buildQaDiscoverItems,
  isQaEnabledForEnvironment
} from '../../Index';

export default function qaUnitTest() {
  describe('FeatureQaIsolationTest', () => {
    it('locks_qa_out_of_production_and_isolates_synthetic_catalog_ids', 0, () => {
      expect(isQaEnabledForEnvironment('development')).assertTrue();
      expect(isQaEnabledForEnvironment('production')).assertFalse();

      const items = buildQaDiscoverItems('visual');
      expect(items.length > 0).assertTrue();
      for (let i = 0; i < items.length; i++) {
        expect(isQaSyntheticId(items[i].target.id)).assertTrue();
      }
      expect(buildQaCatalogDetail('real-catalog-id-1')).assertUndefined();
      expect(buildQaCatalogDetail(items[0].target.id) !== undefined).assertTrue();
    });
  });
}
