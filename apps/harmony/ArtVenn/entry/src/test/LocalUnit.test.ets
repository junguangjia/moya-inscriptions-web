import { describe, it, expect } from '@ohos/hypium';
import { HARMONY_LIGHT_PALETTE, HARMONY_SEAL_RED_SLOTS } from '@artvenn/design-system';
import { OPENAPI_OPERATION_COUNT, resolveBackendMediaUrl } from '@artvenn/core-model';
import { DEFAULT_DEV_NETWORK_CONFIG, InMemoryMockTransport } from '@artvenn/core-network';
import { MemoryKeyValueDriver } from '@artvenn/core-storage';
import { AppShellState } from '../main/ets/state/AppShellState';
import {
  BOOTSTRAP_PROBES,
  classifyBreakpoint,
  classifyOrientation,
  classifyWidthClass,
  computeShellMetrics,
  findProbeById,
  mapSystemWidthBreakpoint,
  resolveLayoutMode,
  sanitizeDimensionVp
} from '../main/ets/adaptive/LayoutMetrics';

export default function localUnitTest() {
  describe('LayoutMetricsBootstrapTest', () => {
    it('classifies_official_harmony_five_tier_width_breakpoints', 0, () => {
      expect(classifyBreakpoint(280)).assertEqual('xs');
      expect(classifyBreakpoint(319.9)).assertEqual('xs');
      expect(classifyBreakpoint(320)).assertEqual('sm');
      expect(classifyBreakpoint(390)).assertEqual('sm');
      expect(classifyBreakpoint(599.9)).assertEqual('sm');
      expect(classifyBreakpoint(600)).assertEqual('md');
      expect(classifyBreakpoint(712)).assertEqual('md');
      expect(classifyBreakpoint(839.9)).assertEqual('md');
      expect(classifyBreakpoint(840)).assertEqual('lg');
      expect(classifyBreakpoint(1280)).assertEqual('lg');
      expect(classifyBreakpoint(1439.9)).assertEqual('lg');
      expect(classifyBreakpoint(1440)).assertEqual('xl');
    });

    it('maps_system_width_breakpoint_enum_values_accurately', 0, () => {
      expect(mapSystemWidthBreakpoint(0)).assertEqual('xs');
      expect(mapSystemWidthBreakpoint(1)).assertEqual('sm');
      expect(mapSystemWidthBreakpoint(2)).assertEqual('md');
      expect(mapSystemWidthBreakpoint(3)).assertEqual('lg');
      expect(mapSystemWidthBreakpoint(4)).assertEqual('xl');
      expect(mapSystemWidthBreakpoint(-1)).assertEqual('sm');
    });

    it('maps_breakpoints_to_compact_medium_wide_width_classes', 0, () => {
      expect(classifyWidthClass(300)).assertEqual('compact');
      expect(classifyWidthClass(412)).assertEqual('compact');
      expect(classifyWidthClass(599.9)).assertEqual('compact');
      expect(classifyWidthClass(600)).assertEqual('medium');
      expect(classifyWidthClass(839.9)).assertEqual('medium');
      expect(classifyWidthClass(840)).assertEqual('wide');
      expect(classifyWidthClass(1440)).assertEqual('wide');
    });

    it('handles_non_positive_and_invalid_vp_safely', 0, () => {
      expect(sanitizeDimensionVp(-42)).assertEqual(0);
      expect(sanitizeDimensionVp(Number.NaN)).assertEqual(0);
      expect(classifyBreakpoint(0)).assertEqual('xs');
      expect(classifyWidthClass(0)).assertEqual('compact');
      expect(classifyOrientation(0, 800)).assertEqual('square');
    });

    it('resolves_single_column_for_compact_and_split_pane_for_medium_wide', 0, () => {
      expect(resolveLayoutMode('compact')).assertEqual('single-column');
      expect(resolveLayoutMode('medium')).assertEqual('split-pane');
      expect(resolveLayoutMode('wide')).assertEqual('split-pane');

      const phonePortrait = computeShellMetrics(390, 844);
      expect(phonePortrait.breakpoint).assertEqual('sm');
      expect(phonePortrait.widthClass).assertEqual('compact');
      expect(phonePortrait.layoutMode).assertEqual('single-column');
      expect(phonePortrait.orientation).assertEqual('portrait');
      expect(phonePortrait.masterPaneWidthVp).assertEqual(0);

      const foldableExpanded = computeShellMetrics(712, 799);
      expect(foldableExpanded.breakpoint).assertEqual('md');
      expect(foldableExpanded.widthClass).assertEqual('medium');
      expect(foldableExpanded.layoutMode).assertEqual('split-pane');
      expect(foldableExpanded.masterPaneWidthVp >= 240).assertTrue();
      expect(foldableExpanded.masterPaneWidthVp <= 300).assertTrue();

      const tabletLandscape = computeShellMetrics(1440, 960);
      expect(tabletLandscape.breakpoint).assertEqual('xl');
      expect(tabletLandscape.widthClass).assertEqual('wide');
      expect(tabletLandscape.layoutMode).assertEqual('split-pane');
      expect(tabletLandscape.orientation).assertEqual('landscape');
      expect(tabletLandscape.masterPaneWidthVp >= 280).assertTrue();
      expect(tabletLandscape.masterPaneWidthVp <= 360).assertTrue();
    });

    it('preserves_probe_lookup_and_fallback_behavior', 0, () => {
      expect(BOOTSTRAP_PROBES.length).assertEqual(4);
      expect(findProbeById('continuity').id).assertEqual('continuity');
      expect(findProbeById('non-existent').id).assertEqual(BOOTSTRAP_PROBES[0].id);
    });

    it('consumes_shared_design_system_and_core_model_hars', 0, () => {
      expect(HARMONY_LIGHT_PALETTE.paper).assertEqual('#F4F0E6');
      expect(HARMONY_SEAL_RED_SLOTS.length).assertEqual(9);
      expect(OPENAPI_OPERATION_COUNT).assertEqual(159);
      expect(
        resolveBackendMediaUrl('/api/community/media/test/thumb', 'https://api.example.invalid')
      ).assertEqual('https://api.example.invalid/v1/community/media/test/thumb');
    });

    it('enforces_hp5_startup_isolation_and_routes_deep_links_across_5_tabs', 0, () => {
      const mock = new InMemoryMockTransport();
      const driver = new MemoryKeyValueDriver();
      const shell = new AppShellState(DEFAULT_DEV_NETWORK_CONFIG, driver, mock);

      // HP5: construction and first-frame hydration fire ZERO network requests and default to live backend (no QA).
      expect(mock.recordedRequests.length).assertEqual(0);
      expect(shell.qaScenario).assertEqual('live_backend');
      expect(shell.themePreference).assertEqual('light');
      expect(shell.feedLayout).assertEqual('calligraphy');
      expect(shell.activeTab).assertEqual('discover');

      // Deep-link routing covers both path shapes and primary Web query-param shapes.
      shell.handleDeepLink('https://artvenn.example.invalid/?catalogId=cat-99&image=m2#viewer');
      expect(shell.workPageOpen).assertTrue();
      expect(shell.workPageStore.catalogId).assertEqual('cat-99');

      shell.handleDeepLink('https://artvenn.example.invalid/?feed=inscriptions');
      expect(shell.workPageOpen).assertFalse();
      expect(shell.activeTab).assertEqual('catalog');
      expect(shell.catalogStore.activeTab).assertEqual('inscription');

      shell.handleDeepLink('https://artvenn.example.invalid/?feed=nearby');
      expect(shell.activeTab).assertEqual('timeline');

      shell.handleDeepLink('https://artvenn.example.invalid/#settings');
      expect(shell.settingsSheetOpen).assertTrue();

      shell.handleDeepLink('https://artvenn.example.invalid/threads');
      expect(shell.activeTab).assertEqual('news');
      expect(shell.discussionSubTab).assertEqual('threads');
    });
  });
}
