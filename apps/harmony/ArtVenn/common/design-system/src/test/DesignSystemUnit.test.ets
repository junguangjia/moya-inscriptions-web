import { describe, it, expect } from '@ohos/hypium';
import {
  ART_VENN_ADAPTIVE,
  ART_VENN_WINDOW_INSETS,
  ArtVennFontRegistry,
  ArtVennHaptics,
  DEFAULT_EDITORIAL_FONT,
  GENERATED_ARTVENN_ICONS,
  GENERATED_BRAND_MARK,
  HARMONY_DARK_PALETTE,
  HARMONY_LIGHT_PALETTE,
  HARMONY_RADII,
  HARMONY_SEAL_RED_SLOTS,
  HARMONY_SPACING,
  HARMONY_TYPOGRAPHY,
  HapticFeedbackSink,
  HapticVibrationSpec,
  INTERFACE_FONT_FAMILY,
  MIN_TOUCH_TARGET_VP,
  clampReadableFontScale,
  classifyFoldDisplayModeCode,
  classifyFoldStatusCode,
  classifyHeightBreakpointRatio,
  classifyWidthBreakpointVp,
  isAdequateTouchTarget,
  resolveCreaseGeometry,
  resolveGlassSurface,
  resolveHarmonyPalette,
  resolveMaterialTier,
  resolveMotionDurationMs,
  resolveArtworkPlateStyle
} from '../../Index';

class CapturingHapticSink implements HapticFeedbackSink {
  readonly specs: HapticVibrationSpec[] = [];

  emit(spec: HapticVibrationSpec): void {
    this.specs.push(spec);
  }
}

export default function designSystemUnitTest() {
  describe('HarmonyDesignSystemTest', () => {
    it('exposes_canonical_light_and_dark_tokens_with_hd2_extensions', 0, () => {
      expect(HARMONY_LIGHT_PALETTE.paper).assertEqual('#F4F0E6');
      expect(HARMONY_LIGHT_PALETTE.mat).assertEqual('#EFEADF');
      expect(HARMONY_LIGHT_PALETTE.seal).assertEqual('#B34A32');
      expect(HARMONY_LIGHT_PALETTE.onSeal).assertEqual('#FFFFFF');

      expect(HARMONY_DARK_PALETTE.paper).assertEqual('#24231F');
      expect(HARMONY_DARK_PALETTE.mat).assertEqual('#1B1A17');
      expect(HARMONY_DARK_PALETTE.seal).assertEqual('#CE6F54');
      expect(HARMONY_DARK_PALETTE.sealSmallText).assertEqual('#DD866B');

      expect(resolveHarmonyPalette(false).paper).assertEqual('#F4F0E6');
      expect(resolveHarmonyPalette(true).paper).assertEqual('#24231F');
      expect(HARMONY_SEAL_RED_SLOTS.length).assertEqual(9);
      expect(HARMONY_RADII.artworkVp).assertEqual(0);
      expect(HARMONY_SPACING.postGapVp).assertEqual(36);
      expect(HARMONY_TYPOGRAPHY.hairlineBoldStrokeEm).assertEqual(0.003);
    });

    it('provides_generated_brand_mark_and_shared_icon_paths', 0, () => {
      expect(GENERATED_BRAND_MARK.viewWidth > 0).assertTrue();
      expect(GENERATED_BRAND_MARK.arcData.length > 0).assertTrue();
      expect(GENERATED_ARTVENN_ICONS.home.length > 0).assertTrue();
      expect(GENERATED_ARTVENN_ICONS.timeline.length > 1).assertTrue();
      expect(GENERATED_ARTVENN_ICONS.postLike.length > 0).assertTrue();
    });

    it('supports_single_point_editorial_serif_seam_and_hairline_stroke', 0, () => {
      ArtVennFontRegistry.resetToDefault();
      expect(ArtVennFontRegistry.resolveFamily('interface')).assertEqual(INTERFACE_FONT_FAMILY);
      expect(ArtVennFontRegistry.resolveFamily('editorial')).assertEqual('serif');
      ArtVennFontRegistry.markRegistered(true);
      expect(ArtVennFontRegistry.resolveFamily('editorial')).assertEqual(DEFAULT_EDITORIAL_FONT.familyName);
      expect(ArtVennFontRegistry.computeHairlineStrokeFp(24)).assertEqual(0.072);

      ArtVennFontRegistry.setEditorialFontOverride({
        familyName: 'CustomLicensedSerif',
        familySrc: 'rawfile/fonts/Custom.otf',
        licenseVerifiedCommercial: true,
        hairlineBoldStrokeEm: 0.003
      });
      ArtVennFontRegistry.markRegistered(true);
      expect(ArtVennFontRegistry.resolveFamily('editorial')).assertEqual('CustomLicensedSerif');
      ArtVennFontRegistry.resetToDefault();
    });

    it('degrades_hds_material_across_blur_fallback_and_high_contrast', 0, () => {
      const blur = resolveGlassSurface('regular', {
        isDark: false,
        highContrastEnabled: false,
        reducedTransparency: false,
        lowRamDevice: false,
        glassBlurAllowed: true
      });
      expect(blur.tier).assertEqual('BLUR');
      expect(blur.blurRadiusVp).assertEqual(20);
      expect(blur.surfaceOpacity < 1).assertTrue();

      const fallback = resolveGlassSurface('regular', {
        isDark: true,
        highContrastEnabled: false,
        reducedTransparency: true,
        lowRamDevice: false,
        glassBlurAllowed: true
      });
      expect(fallback.tier).assertEqual('FALLBACK');
      expect(fallback.blurRadiusVp).assertEqual(0);
      expect(fallback.surfaceOpacity).assertEqual(1.0);

      const hc = resolveGlassSurface('prominent', {
        isDark: false,
        highContrastEnabled: true,
        reducedTransparency: false,
        lowRamDevice: false,
        glassBlurAllowed: true
      });
      expect(hc.tier).assertEqual('HIGH_CONTRAST');
      expect(hc.borderColor).assertEqual(HARMONY_LIGHT_PALETTE.borderStrong);
      expect(resolveMaterialTier({
        isDark: false,
        highContrastEnabled: false,
        reducedTransparency: false,
        lowRamDevice: true,
        glassBlurAllowed: true
      })).assertEqual('FALLBACK');
    });

    it('dispatches_tiered_haptic_cues_and_honors_disable_toggle', 0, () => {
      const sink = new CapturingHapticSink();
      ArtVennHaptics.attachSink(sink);
      ArtVennHaptics.setEnabled(true);

      expect(ArtVennHaptics.trigger('selection_tick')).assertTrue();
      expect(ArtVennHaptics.trigger('rigid_send_or_stamp')).assertTrue();
      expect(sink.specs.length).assertEqual(2);
      expect(sink.specs[0].intensity < sink.specs[1].intensity).assertTrue();

      ArtVennHaptics.setEnabled(false);
      expect(ArtVennHaptics.trigger('error')).assertFalse();
      expect(sink.specs.length).assertEqual(2);

      ArtVennHaptics.setEnabled(true);
      ArtVennHaptics.resetSink();
    });

    it('enforces_accessibility_motion_reduction_font_scale_and_touch_target_bounds', 0, () => {
      expect(MIN_TOUCH_TARGET_VP).assertEqual(44);
      expect(isAdequateTouchTarget(44, 44)).assertTrue();
      expect(isAdequateTouchTarget(36, 44)).assertFalse();
      expect(resolveMotionDurationMs(250, false)).assertEqual(250);
      expect(resolveMotionDurationMs(250, true)).assertEqual(0);
      expect(clampReadableFontScale(undefined)).assertEqual(1.0);
      expect(clampReadableFontScale(0.8)).assertEqual(1.0);
      expect(clampReadableFontScale(1.3)).assertEqual(1.3);
      expect(clampReadableFontScale(2.4)).assertEqual(1.75);
    });

    it('guards_synthetic_artwork_plates_behind_debug_qa_and_strict_prefix', 0, () => {
      // Release or live-backend mode MUST always return 'no_media' even for synthetic IDs
      expect(resolveArtworkPlateStyle(false, 'qa-synthetic-shimen', 'qa-m-shimen-1')).assertEqual('no_media');
      expect(resolveArtworkPlateStyle(false, 'qa-synthetic-lanting', 'qa-m-lanting-1')).assertEqual('no_media');
      expect(resolveArtworkPlateStyle(false, 'qa-synthetic-caocuan', 'qa-m-cao-1')).assertEqual('no_media');

      // Real catalog slugs containing shimen/lanting/cao MUST NEVER match synthetic QA plates
      expect(resolveArtworkPlateStyle(true, 'inscription-shimen', 'media-shimen-1')).assertEqual('no_media');
      expect(resolveArtworkPlateStyle(true, 'calligraphy-lanting', 'media-lanting-1')).assertEqual('no_media');
      expect(resolveArtworkPlateStyle(true, 'calligraphy-caoquan', 'media-cao-1')).assertEqual('no_media');
      expect(resolveArtworkPlateStyle(true, 'qa-synthetic-missing', '')).assertEqual('no_media');

      // Only Debug QA showcase with exact qa-synthetic-* / qa-m-* IDs renders synthetic plates
      expect(resolveArtworkPlateStyle(true, 'qa-synthetic-shimen', 'qa-m-shimen-1')).assertEqual('rubbing_cliff');
      expect(resolveArtworkPlateStyle(true, 'qa-synthetic-lanting', 'qa-m-lanting-2')).assertEqual('scroll_ink');
      expect(resolveArtworkPlateStyle(true, 'qa-synthetic-caocuan', 'qa-m-cao-1')).assertEqual('rubbing_obsidian');
    });

    it('tracks_edge_to_edge_window_insets_without_double_padding', 0, () => {
      ART_VENN_WINDOW_INSETS.reset();
      expect(ART_VENN_WINDOW_INSETS.topVp).assertEqual(0);
      expect(ART_VENN_WINDOW_INSETS.bottomVp).assertEqual(0);
      expect(ART_VENN_WINDOW_INSETS.edgeToEdge).assertFalse();
      expect(ART_VENN_WINDOW_INSETS.topBarPadVp).assertEqual(2);
      expect(ART_VENN_WINDOW_INSETS.floatingTabBottomMarginVp).assertEqual(8);

      // Gesture-indicator phone (38.9vp status bar, 28vp gesture indicator, 0vp 3-button nav)
      ART_VENN_WINDOW_INSETS.update(38.9, 28, 0, true);
      expect(ART_VENN_WINDOW_INSETS.edgeToEdge).assertTrue();
      expect(ART_VENN_WINDOW_INSETS.topBarPadVp).assertEqual(40.9);
      expect(ART_VENN_WINDOW_INSETS.topBarContentOffsetVp).assertEqual(84.9);
      expect(ART_VENN_WINDOW_INSETS.floatingTabBottomMarginVp).assertEqual(16);
      expect(ART_VENN_WINDOW_INSETS.actionBarBottomPadVp).assertEqual(18);
      expect(ART_VENN_WINDOW_INSETS.floatingTabClearanceVp).assertEqual(72);
      expect(ART_VENN_WINDOW_INSETS.standaloneBottomPadVp).assertEqual(28);
      expect(ART_VENN_WINDOW_INSETS.resolveFloatingCapsuleSideMarginVp(14)).assertEqual(14);
      expect(ART_VENN_WINDOW_INSETS.resolveFloatingCapsuleWidthVp(360, 14)).assertEqual(332);
      expect(ART_VENN_WINDOW_INSETS.resolveFloatingCapsuleWidthVp(332, 14)).assertEqual(304);
      expect(ART_VENN_WINDOW_INSETS.verticalRailTopInsetVp()).assertEqual(47);
      expect(ART_VENN_WINDOW_INSETS.verticalRailBottomInsetVp()).assertEqual(36);

      // 3-button virtual navigation bar phone (38.9vp status bar, 0vp gesture, 48vp 3-button nav)
      ART_VENN_WINDOW_INSETS.update(38.9, 0, 48, true, 12, 10);
      expect(ART_VENN_WINDOW_INSETS.leftVp).assertEqual(12);
      expect(ART_VENN_WINDOW_INSETS.rightVp).assertEqual(10);
      expect(ART_VENN_WINDOW_INSETS.floatingTabBottomMarginVp).assertEqual(54);
      expect(ART_VENN_WINDOW_INSETS.actionBarBottomPadVp).assertEqual(50);
      expect(ART_VENN_WINDOW_INSETS.floatingTabClearanceVp).assertEqual(110);
      expect(ART_VENN_WINDOW_INSETS.standaloneBottomPadVp).assertEqual(48);
      expect(ART_VENN_WINDOW_INSETS.resolveFloatingCapsuleSideMarginVp(14)).assertEqual(26);
      expect(ART_VENN_WINDOW_INSETS.resolveFloatingCapsuleWidthVp(390, 14)).assertEqual(338);
      expect(ART_VENN_WINDOW_INSETS.verticalRailBottomInsetVp()).assertEqual(56);

      // Left vertical rail on unfolded foldable collapses dead bottom tab-bar clearance cleanly
      ART_VENN_WINDOW_INSETS.setFloatingBottomBarActive(false);
      expect(ART_VENN_WINDOW_INSETS.floatingTabClearanceVp).assertEqual(62);
      ART_VENN_WINDOW_INSETS.update(32, 22, 0, true);
      ART_VENN_WINDOW_INSETS.setFloatingBottomBarActive(false);
      expect(ART_VENN_WINDOW_INSETS.floatingTabClearanceVp).assertEqual(36);

      // Invalid/non-finite inset sanitization & narrow 320vp large-cutout floating capsule clamping
      ART_VENN_WINDOW_INSETS.update(Number.NaN, -5, Number.POSITIVE_INFINITY, true, -1, Number.NaN);
      expect(ART_VENN_WINDOW_INSETS.topVp).assertEqual(0);
      expect(ART_VENN_WINDOW_INSETS.bottomVp).assertEqual(0);
      expect(ART_VENN_WINDOW_INSETS.leftVp).assertEqual(0);
      expect(ART_VENN_WINDOW_INSETS.rightVp).assertEqual(0);

      ART_VENN_WINDOW_INSETS.update(38.9, 28, 0, true, 42, 0);
      expect(ART_VENN_WINDOW_INSETS.resolveFloatingCapsuleSideMarginVp(14)).assertEqual(56);
      expect(ART_VENN_WINDOW_INSETS.resolveFloatingCapsuleWidthVp(320, 14)).assertEqual(208);
      ART_VENN_WINDOW_INSETS.reset();
    });

    it('resolves_foldable_dual_axis_breakpoints_crease_avoidance_and_navigation_chrome', 0, () => {
      ART_VENN_ADAPTIVE.reset();
      expect(classifyWidthBreakpointVp(345)).assertEqual('sm');
      expect(classifyWidthBreakpointVp(684)).assertEqual('md');
      expect(classifyWidthBreakpointVp(1024)).assertEqual('lg');
      expect(classifyHeightBreakpointRatio(684, 768)).assertEqual('md');
      expect(classifyHeightBreakpointRatio(768, 520)).assertEqual('sm');
      expect(classifyHeightBreakpointRatio(360, 800)).assertEqual('lg');

      // Tri-fold API 15+ and standard FoldStatus codes
      expect(classifyFoldStatusCode(1)).assertEqual('expanded');
      expect(classifyFoldStatusCode(2)).assertEqual('folded');
      expect(classifyFoldStatusCode(3)).assertEqual('half-folded');
      expect(classifyFoldStatusCode(11)).assertEqual('tri-expanded');
      expect(classifyFoldStatusCode(21)).assertEqual('half-folded');
      expect(classifyFoldDisplayModeCode(1)).assertEqual('full');
      expect(classifyFoldDisplayModeCode(2)).assertEqual('main');

      // 1. Folded outer screen (360 x 835 vp): bottom floating capsule, single leaf
      ART_VENN_ADAPTIVE.updateGeometry(360, 835);
      ART_VENN_ADAPTIVE.updateFoldState(true, 'folded', 'main');
      ART_VENN_ADAPTIVE.updateCreaseRects([]);
      expect(ART_VENN_ADAPTIVE.navigationChrome).assertEqual('bottom-floating');
      expect(ART_VENN_ADAPTIVE.useVerticalTabRail).assertFalse();
      expect(ART_VENN_ADAPTIVE.railWidthVp).assertEqual(0);
      expect(ART_VENN_ADAPTIVE.supportsTwoLeafLayout).assertFalse();
      expect(ART_VENN_ADAPTIVE.supportsFullScreenTwoLeaf).assertFalse();
      expect(ART_VENN_ADAPTIVE.isHoverMode).assertFalse();
      expect(ART_VENN_ADAPTIVE.resolveGridColumns(360, 2, 3, 4)).assertEqual(2);
      expect(ART_VENN_ADAPTIVE.resolveShellContentWidthVp(12, 10)).assertEqual(338);

      // 2. Book-fold unfolded square inner screen (684 x 768 vp) with vertical center hinge
      ART_VENN_ADAPTIVE.updateGeometry(684, 768);
      ART_VENN_ADAPTIVE.updateFoldState(true, 'expanded', 'full');
      ART_VENN_ADAPTIVE.updateCreaseRects([{ left: 332, top: 0, width: 20, height: 768 }]);
      expect(ART_VENN_ADAPTIVE.isSquareUnfolded).assertTrue();
      expect(ART_VENN_ADAPTIVE.navigationChrome).assertEqual('left-rail-compact');
      expect(ART_VENN_ADAPTIVE.useVerticalTabRail).assertTrue();
      expect(ART_VENN_ADAPTIVE.railWidthVp).assertEqual(68);
      expect(ART_VENN_ADAPTIVE.contentWidthVp).assertEqual(616);
      expect(ART_VENN_ADAPTIVE.supportsTwoLeafLayout).assertTrue();
      expect(ART_VENN_ADAPTIVE.supportsFullScreenTwoLeaf).assertTrue();
      expect(ART_VENN_ADAPTIVE.creaseOrientation).assertEqual('vertical');
      expect(ART_VENN_ADAPTIVE.verticalSpineGapVp).assertEqual(20);
      expect(ART_VENN_ADAPTIVE.fullScreenLeftLeafRatio).assertEqual(0.5);
      expect(ART_VENN_ADAPTIVE.resolveGridColumns(616, 2, 3, 4)).assertEqual(3);

      // 3. Half-folded tabletop hover posture with horizontal hinge (and landscape fallback), vs portrait book-fold
      ART_VENN_ADAPTIVE.updateGeometry(768, 684);
      ART_VENN_ADAPTIVE.updateFoldState(true, 'half-folded', 'full');
      ART_VENN_ADAPTIVE.updateCreaseRects([{ left: 0, top: 326, width: 768, height: 32 }]);
      expect(ART_VENN_ADAPTIVE.isHoverMode).assertTrue();
      expect(ART_VENN_ADAPTIVE.creaseOrientation).assertEqual('horizontal');
      expect(ART_VENN_ADAPTIVE.hoverUpperHeightVp).assertEqual(326);
      expect(ART_VENN_ADAPTIVE.hoverCreaseHeightVp).assertEqual(32);
      expect(ART_VENN_ADAPTIVE.supportsFullScreenTwoLeaf).assertFalse();
      ART_VENN_ADAPTIVE.updateCreaseRects([]);
      expect(ART_VENN_ADAPTIVE.isHoverMode).assertTrue();

      // Portrait book half-fold (684 x 768) MUST NOT activate tabletop FolderStack (with vertical or empty crease)
      ART_VENN_ADAPTIVE.updateGeometry(684, 768);
      ART_VENN_ADAPTIVE.updateFoldState(true, 'half-folded', 'full');
      ART_VENN_ADAPTIVE.updateCreaseRects([{ left: 332, top: 0, width: 20, height: 768 }]);
      expect(ART_VENN_ADAPTIVE.isHoverMode).assertFalse();
      ART_VENN_ADAPTIVE.updateCreaseRects([]);
      expect(ART_VENN_ADAPTIVE.isHoverMode).assertFalse();

      // Boundary checks: square (684 x 684) and short height (800 x 479) MUST NOT trigger fallback hover mode
      ART_VENN_ADAPTIVE.updateGeometry(684, 684);
      ART_VENN_ADAPTIVE.updateFoldState(true, 'half-folded', 'full');
      ART_VENN_ADAPTIVE.updateCreaseRects([]);
      expect(ART_VENN_ADAPTIVE.isHoverMode).assertFalse();
      ART_VENN_ADAPTIVE.updateGeometry(800, 479);
      expect(ART_VENN_ADAPTIVE.isHoverMode).assertFalse();

      // 4. Tri-fold / tablet wide display (1080 x 720 vp)
      const emptyCrease = resolveCreaseGeometry([], 1080, 720);
      expect(emptyCrease.orientation).assertEqual('none');
      ART_VENN_ADAPTIVE.updateGeometry(1080, 720);
      ART_VENN_ADAPTIVE.updateFoldState(true, 'tri-expanded', 'full');
      ART_VENN_ADAPTIVE.updateCreaseRects([]);
      expect(ART_VENN_ADAPTIVE.navigationChrome).assertEqual('left-rail-wide');
      expect(ART_VENN_ADAPTIVE.railWidthVp).assertEqual(84);
      expect(ART_VENN_ADAPTIVE.contentWidthVp).assertEqual(996);
      expect(ART_VENN_ADAPTIVE.resolveShellContentWidthVp(18, 12)).assertEqual(966);
      expect(ART_VENN_ADAPTIVE.sideMarginVp).assertEqual(24);
      expect(ART_VENN_ADAPTIVE.resolveGridColumns(996, 2, 3, 4)).assertEqual(4);

      // 5. System breakpoints are preserved when passed explicitly and md -> sm fold resets rail width cleanly
      ART_VENN_ADAPTIVE.updateGeometry(580, 720, 'md', 'md');
      expect(ART_VENN_ADAPTIVE.widthBreakpoint).assertEqual('md');
      expect(ART_VENN_ADAPTIVE.useVerticalTabRail).assertTrue();
      expect(ART_VENN_ADAPTIVE.railWidthVp).assertEqual(68);
      ART_VENN_ADAPTIVE.updateGeometry(360, 835, 'sm', 'lg');
      expect(ART_VENN_ADAPTIVE.useVerticalTabRail).assertFalse();
      expect(ART_VENN_ADAPTIVE.railWidthVp).assertEqual(0);
      expect(ART_VENN_ADAPTIVE.contentWidthVp).assertEqual(360);

      ART_VENN_ADAPTIVE.reset();
    });
  });
}
