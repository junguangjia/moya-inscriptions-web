import { describe, it, expect } from '@ohos/hypium';
import { MediaCrop } from '@artvenn/core-model';
import {
  DEFAULT_PHOTO_EDIT_RECIPE,
  PHOTO_LOOK_OPTIONS,
  PhotoEditStore,
  applyCropHandleDrag,
  applyHomography,
  buildAppleLivePhotoPairing,
  buildEffectiveSourceQuad,
  buildSampleCalligraphyFrame,
  computeBoundedStandardDimensions,
  computeFittedStageRect,
  computeStraightenCoverScale,
  detectMotionPhotoContainer,
  estimateAutoStraightenAngle,
  exportStandardImageV1,
  hasPixelLevelEdits,
  hitTestCropHandle,
  renderEditedPhotoFrame,
  sanitizeCropRect,
  solveUnitSquareToQuadHomography,
  toBackendMediaEdit
} from '../../Index';

export default function photoEditUnitTest() {
  describe('PhotoEditStudioEngineTest', () => {
    it('solves_perspective_homography_and_applies_rubbing_looks_and_7_light_controls', 0, () => {
      expect(PHOTO_LOOK_OPTIONS.length).assertEqual(6);
      const quad = buildEffectiveSourceQuad({
        topLeft: { x: 0, y: 0 },
        topRight: { x: 1, y: 0 },
        bottomRight: { x: 1, y: 1 },
        bottomLeft: { x: 0, y: 1 },
        verticalKeystoneDeg: 20,
        horizontalKeystoneDeg: 0
      });
      const H = solveUnitSquareToQuadHomography(quad);
      const mappedTL = applyHomography(H, 0, 0);
      const mappedBR = applyHomography(H, 1, 1);
      expect(Math.abs(mappedTL.x - quad[0].x) < 1e-5).assertTrue();
      expect(Math.abs(mappedBR.x - quad[2].x) < 1e-5).assertTrue();

      const sample = buildSampleCalligraphyFrame(32, 48);
      const store = new PhotoEditStore();
      store.openForItem('k1', sample, DEFAULT_PHOTO_EDIT_RECIPE);
      store.setLook('vermilion_rubbing');
      store.setLightValue('exposure', 0.2);
      store.setLightValue('contrast', 0.3);
      expect(store.canUndo()).assertTrue();
      expect(hasPixelLevelEdits(store.recipe)).assertTrue();

      const rendered = renderEditedPhotoFrame(sample, store.recipe, 32, 48);
      // Center ink pixel in 朱拓 (`vermilion_rubbing`) MUST have strong cinnabar red > blue!
      const centerIdx = (24 * 32 + 16) * 4;
      expect(rendered.rgba[centerIdx] > rendered.rgba[centerIdx + 2] + 60).assertTrue();

      // Undo/redo stack works cleanly
      expect(store.undo()).assertTrue();
      expect(store.recipe.light.contrast).assertEqual(0);
      expect(store.redo()).assertTrue();
      expect(store.recipe.light.contrast).assertEqual(0.3);
    });

    it('canonicalizes_341_feed_framing_bounds_long_scrolls_and_exports_standard_image_v1', 0, () => {
      const sample = buildSampleCalligraphyFrame(40, 60);
      const store = new PhotoEditStore();
      store.openForItem('k2', sample, DEFAULT_PHOTO_EDIT_RECIPE);

      // Uncropped explicit `contain` equals default -> MUST omit `feed` in Backend MediaEdit!
      store.setFeedFraming({ fit: 'contain' });
      const uncroppedEdit = toBackendMediaEdit(store.recipe);
      expect(uncroppedEdit.feed).assertUndefined();

      // Uncropped explicit `cover` with y=0.25 -> preserved in Backend MediaEdit!
      store.setFeedFraming({ fit: 'cover', y: 0.25 });
      const coverEdit = toBackendMediaEdit(store.recipe);
      expect(coverEdit.feed?.fit).assertEqual('cover');
      expect(coverEdit.feed?.y).assertEqual(0.25);

      // Cropped centred cover (y=0.5) equals cropped default -> MUST omit `feed`!
      store.setAspectPreset('1:1');
      store.setFeedFraming({ fit: 'cover', y: 0.5 });
      const croppedCentred = toBackendMediaEdit(store.recipe);
      expect(croppedCentred.crop !== null).assertTrue();
      expect(croppedCentred.feed).assertUndefined();

      // Baked pixel-level edits (`crop: null`) on a cropped photo MUST preserve centred `cover`
      // and compute output dimensions from post-rotation, post-crop natural dimensions!
      store.rotateClockwise90(); // 40x60 -> 60x40; 1:1 crop -> 40x40
      const unbakedExport = exportStandardImageV1(sample, store.recipe);
      expect(unbakedExport.bakedPixelEdits).assertFalse();
      expect(unbakedExport.width).assertEqual(40);
      expect(unbakedExport.height).assertEqual(60); // Unbaked leaves rotation/crop to Backend!

      store.setLook('xuan_paper');
      const bakedEdit = toBackendMediaEdit(store.recipe, true);
      expect(bakedEdit.crop === null).assertTrue();
      expect(bakedEdit.rotation).assertEqual(0);
      expect(bakedEdit.feed?.fit).assertEqual('cover');
      expect(bakedEdit.feed?.y).assertEqual(0.5);

      // Cropped + baked + explicit `contain` omits `feed` because uncropped default IS `contain`!
      store.setFeedFraming({ fit: 'contain' });
      const bakedContainEdit = toBackendMediaEdit(store.recipe, true);
      expect(bakedContainEdit.crop === null).assertTrue();
      expect(bakedContainEdit.feed).assertUndefined();

      const bakedExport = exportStandardImageV1(sample, store.recipe);
      expect(bakedExport.bakedPixelEdits).assertTrue();
      expect(bakedExport.width).assertEqual(bakedExport.height); // Post-crop 1:1 square, not stretched!

      // Long-scroll bounding preserves aspect while staying within pixel budget
      const scrollDims = computeBoundedStandardDimensions(1200, 12000);
      expect(scrollDims[0] * scrollDims[1] <= 4800000 + 2000).assertTrue();
      expect(scrollDims[1] > scrollDims[0] * 5).assertTrue();

      // standard-image-v1 export produces valid PNG header & 64-hex SHA-256
      expect(bakedExport.ok).assertTrue();
      expect(bakedExport.pngBytes !== undefined && bakedExport.pngBytes.length > 64).assertTrue();
      expect(bakedExport.sha256.length).assertEqual(64);
      expect(bakedExport.standardOutcome).assertEqual('optimized');
    });

    it('detects_motion_photo_containers_and_validates_apple_live_photo_pairing', 0, () => {
      // Synthesize a JPEG + XMP MotionPhoto="1" + appended MP4 `ftyp` container
      const headerStr = 'MotionPhoto="1" MotionPhotoPresentationTimestampUs="250000"';
      const mp4Str = '    ftypisom00000000mp41';
      const container = new Uint8Array(2 + headerStr.length + mp4Str.length);
      container[0] = 0xff;
      container[1] = 0xd8;
      for (let i = 0; i < headerStr.length; i++) {
        container[2 + i] = headerStr.charCodeAt(i);
      }
      for (let i = 0; i < mp4Str.length; i++) {
        container[2 + headerStr.length + i] = mp4Str.charCodeAt(i);
      }
      const det = detectMotionPhotoContainer(container);
      expect(det.isMotionPhoto).assertTrue();
      expect(det.pairing?.method).assertEqual('motion-photo-container');
      expect(det.stillTimeMs).assertEqual(250);
      expect(det.motionBytes !== undefined && det.motionBytes.length === mp4Str.length).assertTrue();

      // Apple Live Photo pairing rejects mismatch and hashes matched ID to 64-hex SHA-256
      const mismatch = buildAppleLivePhotoPairing('ID-A', 'ID-B', 'video/quicktime', 100);
      expect(mismatch.ok).assertFalse();
      expect(mismatch.errorCode).assertEqual('pairing_mismatch');

      const matched = buildAppleLivePhotoPairing('ASSET-123', 'ASSET-123', 'video/quicktime', 300);
      expect(matched.ok).assertTrue();
      expect(matched.pairing?.method).assertEqual('apple-content-identifier');
      expect(matched.pairing?.identifierSha256?.length).assertEqual(64);
      expect(matched.pairing?.stillTimeMs).assertEqual(300);
    });

    it('clamps_boundary_crop_guards_crossed_quad_rejects_truncated_rgba_and_respects_jpeg_eoi', 0, () => {
      // Boundary & NaN crop sanitization keeps x+width <= 1 and minimum >= MEDIA_CROP_MINIMUM (0.01)
      const safeCrop = sanitizeCropRect({ x: 0.99, y: Number.NaN, width: 0.5, height: 0.001 });
      expect(safeCrop.width >= 0.01).assertTrue();
      expect(safeCrop.height >= 0.01).assertTrue();
      expect(safeCrop.x + safeCrop.width <= 1.0001).assertTrue();
      expect(safeCrop.y + safeCrop.height <= 1.0001).assertTrue();

      // Crossed bow-tie quad falls back to non-crossed unit square
      const safeQuad = buildEffectiveSourceQuad({
        topLeft: { x: 0.9, y: 0.1 },
        topRight: { x: 0.1, y: 0.1 },
        bottomRight: { x: 0.9, y: 0.9 },
        bottomLeft: { x: 0.1, y: 0.9 },
        verticalKeystoneDeg: 0,
        horizontalKeystoneDeg: 0
      });
      expect(safeQuad[0].x < safeQuad[1].x).assertTrue();

      // Truncated RGBA buffer fails closed without throwing
      const badExport = exportStandardImageV1(
        { width: 20, height: 20, rgba: new Uint8Array(4), sourceUri: 'unit://truncated' },
        DEFAULT_PHOTO_EDIT_RECIPE
      );
      expect(badExport.ok).assertFalse();

      // Fake 'ftyp' inside XMP after an EXIF thumbnail EOI (FF D9) is skipped in favor of real MP4 after final EOI!
      const exifThumb = [0xff, 0xd8, 0x00, 0x01, 0xff, 0xd9];
      const xmp = 'MotionPhoto="1" comment="fakeftypinside"';
      const mp4 = '    ftypisom00000000mp41';
      const bytes = new Uint8Array(2 + exifThumb.length + xmp.length + 2 + mp4.length);
      bytes[0] = 0xff;
      bytes[1] = 0xd8;
      for (let i = 0; i < exifThumb.length; i++) {
        bytes[2 + i] = exifThumb[i];
      }
      for (let i = 0; i < xmp.length; i++) {
        bytes[2 + exifThumb.length + i] = xmp.charCodeAt(i);
      }
      bytes[2 + exifThumb.length + xmp.length] = 0xff;
      bytes[2 + exifThumb.length + xmp.length + 1] = 0xd9;
      for (let i = 0; i < mp4.length; i++) {
        bytes[4 + exifThumb.length + xmp.length + i] = mp4.charCodeAt(i);
      }
      const det = detectMotionPhotoContainer(bytes);
      expect(det.isMotionPhoto).assertTrue();
      expect(det.motionBytes?.length).assertEqual(mp4.length);
      expect(det.stillBytes.length).assertEqual(4 + exifThumb.length + xmp.length);

      // CW 90-degree rotation maps keystone angles clockwise: bottom (-4v) -> left (+4h) -> top (+4v) -> right (-4h) -> bottom (-4v)
      const rotStore = new PhotoEditStore();
      rotStore.openForItem('k-rot', buildSampleCalligraphyFrame(32, 48), DEFAULT_PHOTO_EDIT_RECIPE);
      rotStore.applySmartStraighten(true);
      expect(rotStore.recipe.perspective.verticalKeystoneDeg).assertEqual(-4);
      expect(rotStore.recipe.perspective.horizontalKeystoneDeg).assertEqual(0);
      rotStore.rotateClockwise90();
      expect(rotStore.recipe.perspective.verticalKeystoneDeg).assertEqual(0);
      expect(rotStore.recipe.perspective.horizontalKeystoneDeg).assertEqual(4);
      rotStore.rotateClockwise90();
      expect(rotStore.recipe.perspective.verticalKeystoneDeg).assertEqual(4);
      expect(rotStore.recipe.perspective.horizontalKeystoneDeg).assertEqual(0);
      rotStore.rotateClockwise90();
      expect(rotStore.recipe.perspective.verticalKeystoneDeg).assertEqual(0);
      expect(rotStore.recipe.perspective.horizontalKeystoneDeg).assertEqual(-4);
      rotStore.rotateClockwise90();
      expect(rotStore.recipe.perspective.verticalKeystoneDeg).assertEqual(-4);
      expect(rotStore.recipe.perspective.horizontalKeystoneDeg).assertEqual(0);
    });

    it('handles_interactive_crop_geometry_look_strength_blending_auto_level_and_batched_gesture_undo', 0, () => {
      // 1. Fitted stage rect & handle hit-testing + aspect-locked drag
      const rect = computeFittedStageRect(360, 400, 0.75, 20);
      expect(Math.abs(rect.width / rect.height - 0.75) < 0.02).assertTrue();
      const fullCrop: MediaCrop = { x: 0, y: 0, width: 1, height: 1 };
      expect(hitTestCropHandle(rect.x + 2, rect.y + 2, rect, fullCrop, 24)).assertEqual('tl');
      expect(hitTestCropHandle(rect.x + rect.width * 0.5, rect.y + rect.height * 0.5, rect, fullCrop, 24)).assertEqual('move');

      const startCrop: MediaCrop = { x: 0.1, y: 0.1, width: 0.8, height: 0.6 };
      const draggedSquare = applyCropHandleDrag(startCrop, 'br', -0.2, -0.1, 0.75, '1:1');
      const actualAspect = (draggedSquare.width * 0.75) / draggedSquare.height;
      expect(Math.abs(actualAspect - 1.0) < 0.02).assertTrue();
      expect(computeStraightenCoverScale(10, 1.0) > 1.1).assertTrue();

      // 2. Continuous drag batching produces ONE clean undo entry instead of flooding the 20-step stack
      const sample = buildSampleCalligraphyFrame(48, 64);
      const store = new PhotoEditStore();
      store.openForItem('k-batch', sample, DEFAULT_PHOTO_EDIT_RECIPE);
      store.beginContinuousEdit();
      for (let i = 1; i <= 15; i++) {
        store.previewLightValue('exposure', i * 0.04);
      }
      store.commitContinuousEdit();
      expect(store.undoDepth).assertEqual(1);
      expect(Math.abs(store.recipe.light.exposure - 0.6) < 0.01).assertTrue();
      expect(store.undo()).assertTrue();
      expect(store.recipe.light.exposure).assertEqual(0);

      // 3. Look strength blending: 0% strength matches original pixels while 100% applies full vermilion rubbing
      store.setLook('vermilion_rubbing');
      store.setLookStrength(0);
      expect(hasPixelLevelEdits(store.recipe)).assertFalse();
      const zeroStrength = renderEditedPhotoFrame(sample, store.recipe, 48, 64);
      const centerIdx = (32 * 48 + 24) * 4;
      expect(Math.abs(zeroStrength.rgba[centerIdx] - zeroStrength.rgba[centerIdx + 2]) < 15).assertTrue();
      store.setLookStrength(1.0);
      expect(hasPixelLevelEdits(store.recipe)).assertTrue();

      // 4. Sobel auto-straighten returns bounded angle (0 for upright sample strokes)
      const uprightDeg = estimateAutoStraightenAngle(sample);
      expect(Math.abs(uprightDeg) <= 1.0).assertTrue();
    });
  });
}
