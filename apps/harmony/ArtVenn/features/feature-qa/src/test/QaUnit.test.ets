import { describe, it, expect } from '@ohos/hypium';
import { isQaSyntheticId } from '@artvenn/core-model';
import {
  buildQaCatalogDetail,
  buildQaCatalogItems,
  buildQaDiscoverItems,
  buildQaFilterOptions,
  buildQaInterestOptions,
  getQaScenarioOptions,
  isQaEnabledForEnvironment
} from '../../Index';

export default function qaUnitTest() {
  describe('FeatureQaIsolationTest', () => {
    it('locks_qa_out_of_production_and_release_builds_and_isolates_synthetic_ids', 0, () => {
      expect(isQaEnabledForEnvironment('development', true)).assertTrue();
      expect(isQaEnabledForEnvironment('production', true)).assertFalse();
      expect(isQaEnabledForEnvironment('development', false)).assertFalse();
      expect(isQaEnabledForEnvironment('production', false)).assertFalse();

      // Release build (`isDebugBuild = false`) must expose ZERO QA options or synthetic fixtures
      expect(getQaScenarioOptions('development', false).length).assertEqual(0);
      expect(buildQaDiscoverItems('visual', false).length).assertEqual(0);
      expect(buildQaCatalogItems('visual', undefined, false).length).assertEqual(0);
      expect(buildQaCatalogDetail('qa-synthetic-shimen', false)).assertUndefined();
      expect(buildQaInterestOptions(false).length).assertEqual(0);
      expect(buildQaFilterOptions(false).dynasty.values.length).assertEqual(0);

      // Debug + Development preserves synthetic QA fixtures with strict qa-synthetic- ID prefix
      const items = buildQaDiscoverItems('visual', true);
      expect(items.length > 0).assertTrue();
      for (let i = 0; i < items.length; i++) {
        expect(isQaSyntheticId(items[i].target.id)).assertTrue();
      }
      expect(buildQaCatalogDetail('real-catalog-id-1', true)).assertUndefined();
      expect(buildQaCatalogDetail(items[0].target.id, true) !== undefined).assertTrue();
    });
  });
}
