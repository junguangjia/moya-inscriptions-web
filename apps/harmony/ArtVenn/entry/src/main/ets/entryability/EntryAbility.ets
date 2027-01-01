import { AbilityConstant, Configuration, ConfigurationConstant, UIAbility, Want } from '@kit.AbilityKit';
import { accessibility } from '@kit.AccessibilityKit';
import { text } from '@kit.ArkGraphics2D';
import { fileIo } from '@kit.CoreFileKit';
import { hilog } from '@kit.PerformanceAnalysisKit';
import { AppStorageV2, KeyboardAvoidMode, display, window } from '@kit.ArkUI';
import {
  ART_VENN_ADAPTIVE,
  ART_VENN_WINDOW_INSETS,
  ArtVennFontRegistry,
  ArtVennHaptics,
  CreaseRectVp,
  DEFAULT_EDITORIAL_FONT,
  clampReadableFontScale,
  classifyFoldDisplayModeCode,
  classifyFoldStatusCode,
  mapSystemHeightBreakpointEnum
} from '@artvenn/design-system';
import { QA_SCENARIO_OPTIONS, QaScenarioId } from '@artvenn/feature-qa';
import { mapSystemWidthBreakpoint } from '../adaptive/LayoutMetrics';
import { HarmonyVibratorSink } from '../runtime/HarmonyHapticsSink';
import { PreferencesKeyValueDriver } from '../runtime/PreferencesKeyValueDriver';
import { AssetStoreVaultDriver } from '../runtime/AssetStoreVaultDriver';
import { HuksDraftCipherDriver } from '../runtime/HuksDraftCipherDriver';
import { PerfTraceMeter } from '../runtime/PerfTraceMeter';
import {
  APP_SHELL_STORAGE_KEY,
  AppShellState,
  configureAppShellCredentialVault,
  configureAppShellDraftCipherDriver,
  configureAppShellStorageDriver,
  connectAppShellState
} from '../state/AppShellState';

const DOMAIN = 0x0000;
const TAG = 'ArtVennHarmony';

export default class EntryAbility extends UIAbility {
  private mainWindow: window.Window | undefined = undefined;
  private windowSizeCallback: ((size: window.Size) => void) | undefined = undefined;
  private avoidAreaCallback: ((data: window.AvoidAreaOptions) => void) | undefined = undefined;
  private foldStatusCallback: ((status: display.FoldStatus) => void) | undefined = undefined;
  private foldDisplayModeCallback: ((mode: display.FoldDisplayMode) => void) | undefined = undefined;
  private shellState: AppShellState | undefined = undefined;
  private windowStageGeneration: number = 0;

  onCreate(want: Want, _launchParam: AbilityConstant.LaunchParam): void {
    const traceId = PerfTraceMeter.begin(PerfTraceMeter.HP1_COLD_START);
    hilog.info(DOMAIN, TAG, '%{public}s', 'EntryAbility onCreate');
    this.registerSystemEditorialSerifFont();
    ArtVennHaptics.attachSink(new HarmonyVibratorSink());
    configureAppShellCredentialVault(new AssetStoreVaultDriver());
    configureAppShellDraftCipherDriver(new HuksDraftCipherDriver());
    const driver = PreferencesKeyValueDriver.openSync(this.context);
    if (driver !== undefined) {
      configureAppShellStorageDriver(driver);
    } else {
      hilog.warn(DOMAIN, TAG, '%{public}s', 'Preferences unavailable, falling back to memory store');
    }
    this.shellState = connectAppShellState();
    this.syncSystemConfiguration(this.context.config);
    this.consumeIncomingWant(want);
    PerfTraceMeter.end(PerfTraceMeter.HP1_COLD_START, traceId);
  }

  onNewWant(want: Want, _launchParam: AbilityConstant.LaunchParam): void {
    this.consumeIncomingWant(want);
  }

  onConfigurationUpdate(newConfig: Configuration): void {
    this.syncSystemConfiguration(newConfig);
  }

  onForeground(): void {
    this.getShellState().onForegroundResume();
  }

  onBackground(): void {
    this.shellState?.onBackgroundSuspend();
  }

  onDestroy(): void {
    hilog.info(DOMAIN, TAG, '%{public}s', 'EntryAbility onDestroy');
    this.windowStageGeneration += 1;
    this.detachObservers();
    if (this.shellState !== undefined) {
      this.shellState.close();
      this.shellState = undefined;
    }
    try {
      AppStorageV2.remove(APP_SHELL_STORAGE_KEY);
    } catch {
      // Safe fallback when AppStorageV2 entry was never connected.
    }
    ArtVennHaptics.resetSink();
  }

  onWindowStageCreate(windowStage: window.WindowStage): void {
    hilog.info(DOMAIN, TAG, '%{public}s', 'EntryAbility onWindowStageCreate');
    this.windowStageGeneration += 1;
    const stageGen = this.windowStageGeneration;
    this.shellState = connectAppShellState();

    try {
      this.context.getApplicationContext().setColorMode(ConfigurationConstant.ColorMode.COLOR_MODE_NOT_SET);
    } catch (err) {
      hilog.error(DOMAIN, TAG, 'Failed to set colorMode: %{public}s', JSON.stringify(err));
    }

    windowStage.loadContent('pages/Index', (err) => {
      if (stageGen !== this.windowStageGeneration) {
        return;
      }
      if (err.code) {
        hilog.error(DOMAIN, TAG, 'Failed to load Index: %{public}s', JSON.stringify(err));
        return;
      }
      this.attachWindowAndFoldObservers(windowStage, stageGen);
    });
  }

  onWindowStageDestroy(): void {
    this.windowStageGeneration += 1;
    this.detachObservers();
  }

  private loadedEditorialFontSrc: string | Resource | undefined = undefined;
  private loadedEditorialFontIndex: number = 0;

  private ensureCachedBundledFontUri(): string {
    try {
      const targetPath = `${this.context.cacheDir}/KingHwa_OldSong_v2002.ttf`;
      let exists = false;
      try {
        exists = fileIo.accessSync(targetPath);
      } catch {
        exists = false;
      }
      if (!exists) {
        const bytes = this.context.resourceManager.getRawFileContentSync('fonts/KingHwa_OldSong.ttf');
        const out = fileIo.openSync(targetPath, fileIo.OpenMode.CREATE | fileIo.OpenMode.READ_WRITE | fileIo.OpenMode.TRUNC);
        try {
          fileIo.writeSync(out.fd, bytes.buffer);
        } finally {
          fileIo.closeSync(out);
        }
      }
      return `file://${targetPath}`;
    } catch {
      return '';
    }
  }

  private registerSystemEditorialSerifFont(): void {
    const fc = text.FontCollection.getGlobalInstance();
    const alias = DEFAULT_EDITORIAL_FONT.familyName;

    // 1. Primary: bundled iOS-identical `京華老宋体` (`KingHwa_OldSong` v2.002) via `$rawfile`
    try {
      const rawFont: Resource = $rawfile('fonts/KingHwa_OldSong.ttf');
      fc.loadFontSyncWithCheck(alias, rawFont, 0);
      this.loadedEditorialFontSrc = rawFont;
      this.loadedEditorialFontIndex = 0;
      ArtVennFontRegistry.markRegistered(true);
      hilog.info(DOMAIN, TAG, '%{public}s', 'Loaded bundled KingHwa_OldSong v2.002 via $rawfile');
      return;
    } catch {
      // Fall through to extracted cacheDir file:// path before system fallbacks.
    }

    // 2. Extracted `file://` path for bundled `KingHwa_OldSong` v2.002 (if `$rawfile` needed WindowStage context)
    const cachedUri = this.ensureCachedBundledFontUri();
    if (cachedUri.length > 0) {
      try {
        fc.loadFontSyncWithCheck(alias, cachedUri, 0);
        this.loadedEditorialFontSrc = cachedUri;
        this.loadedEditorialFontIndex = 0;
        ArtVennFontRegistry.markRegistered(true);
        hilog.info(DOMAIN, TAG, 'Loaded bundled KingHwa_OldSong v2.002 via %{public}s', cachedUri);
        return;
      } catch {
        // Fall through to system Songti fallbacks.
      }
    }

    // 3. System Songti fallbacks (Source Han Serif / ShuSong)
    const candidates: ReadonlyArray<[string, number]> = [
      ['file:///system/fonts/ShuS-SC.ttf', 0],
      ['file:///system/fonts/FZShuS-SC.ttf', 0],
      ['file:///system/fonts/NotoSerifCJK-Regular.ttc', 2],
      ['file:///system/fonts/NotoSerifCJK-Regular.ttc', 0]
    ];

    for (let i = 0; i < candidates.length; i++) {
      const uri = candidates[i][0];
      const ttcIndex = candidates[i][1];
      try {
        fc.loadFontSyncWithCheck(alias, uri, ttcIndex);
        this.loadedEditorialFontSrc = uri;
        this.loadedEditorialFontIndex = ttcIndex;
        ArtVennFontRegistry.markRegistered(true);
        hilog.info(DOMAIN, TAG, 'Loaded fallback system Songti font %{public}s (idx=%{public}d)', uri, ttcIndex);
        return;
      } catch {
        // Try next system Songti candidate.
      }
    }
    hilog.warn(DOMAIN, TAG, '%{public}s', 'No editorial Songti font loaded; keeping generic serif fallback');
  }

  private getShellState(): AppShellState {
    if (this.shellState === undefined) {
      this.shellState = connectAppShellState();
    }
    return this.shellState;
  }

  private syncSystemConfiguration(config: Configuration): void {
    const state = this.getShellState();
    state.systemIsDark = config.colorMode === ConfigurationConstant.ColorMode.COLOR_MODE_DARK;
    state.updateSystemAccessibility(
      clampReadableFontScale(config.fontSizeScale),
      this.readScreenReaderState()
    );
  }

  private readScreenReaderState(): boolean {
    try {
      return accessibility.isOpenAccessibilitySync();
    } catch {
      return false;
    }
  }

  private parseValidatedQaScenario(raw: string): QaScenarioId | undefined {
    for (let i = 0; i < QA_SCENARIO_OPTIONS.length; i++) {
      if (QA_SCENARIO_OPTIONS[i].id === raw) {
        return QA_SCENARIO_OPTIONS[i].id;
      }
    }
    return undefined;
  }

  private consumeIncomingWant(want: Want): void {
    if (want.parameters !== undefined) {
      const qaParam: Object | undefined = want.parameters['artvennQaScenario'] as Object | undefined;
      if (typeof qaParam === 'string' && qaParam.length > 0 && this.getShellState().isQaAvailable()) {
        const validated = this.parseValidatedQaScenario(qaParam);
        if (validated !== undefined) {
          this.getShellState().applyQaScenario(validated);
        }
      }
    }
    if (want.uri !== undefined && want.uri.length > 0) {
      this.getShellState().handleDeepLink(want.uri);
    }
  }

  private attachWindowAndFoldObservers(windowStage: window.WindowStage, stageGen: number): void {
    if (stageGen !== this.windowStageGeneration) {
      return;
    }
    this.detachObservers();
    const state = this.getShellState();

    try {
      const win = windowStage.getMainWindowSync();
      this.mainWindow = win;
      const uiContext = win.getUIContext();
      try {
        uiContext.setKeyboardAvoidMode(KeyboardAvoidMode.RESIZE);
      } catch {
        // Safe fallback if window does not support resize keyboard avoid mode.
      }
      if (this.loadedEditorialFontSrc !== undefined && this.loadedEditorialFontIndex === 0) {
        try {
          uiContext.getFont().registerFont({
            familyName: DEFAULT_EDITORIAL_FONT.familyName,
            familySrc: this.loadedEditorialFontSrc
          });
        } catch (fontErr) {
          hilog.warn(DOMAIN, TAG, 'UIContext registerFont notice: %{public}s', JSON.stringify(fontErr));
        }
      }

      const refreshAvoidAreas = (edgeToEdge: boolean): void => {
        if (!edgeToEdge) {
          ART_VENN_WINDOW_INSETS.reset();
          ART_VENN_WINDOW_INSETS.setFloatingBottomBarActive(!ART_VENN_ADAPTIVE.useVerticalTabRail);
          return;
        }
        try {
          const sysArea = win.getWindowAvoidArea(window.AvoidAreaType.TYPE_SYSTEM);
          const cutoutArea = win.getWindowAvoidArea(window.AvoidAreaType.TYPE_CUTOUT);
          const navArea = win.getWindowAvoidArea(window.AvoidAreaType.TYPE_NAVIGATION_INDICATOR);
          const winRect = win.getWindowProperties().windowRect;
          const topPx = Math.max(
            sysArea.topRect.height,
            cutoutArea.topRect.height > 0 ? cutoutArea.topRect.top + cutoutArea.topRect.height : 0
          );
          const gesturePx = navArea.bottomRect.height;
          const sysNavPx = sysArea.bottomRect.height;
          const leftPx = Math.max(
            sysArea.leftRect.width,
            cutoutArea.leftRect.width > 0 ? cutoutArea.leftRect.left + cutoutArea.leftRect.width : 0
          );
          const cutoutRightPx = cutoutArea.rightRect.width > 0
            ? (winRect.width > 0 && cutoutArea.rightRect.left > winRect.width * 0.5
                ? Math.max(cutoutArea.rightRect.width, winRect.width - cutoutArea.rightRect.left)
                : cutoutArea.rightRect.width)
            : 0;
          const rightPx = Math.max(sysArea.rightRect.width, cutoutRightPx);
          ART_VENN_WINDOW_INSETS.update(
            uiContext.px2vp(topPx),
            uiContext.px2vp(gesturePx),
            uiContext.px2vp(sysNavPx),
            true,
            uiContext.px2vp(leftPx),
            uiContext.px2vp(rightPx)
          );
          ART_VENN_WINDOW_INSETS.setFloatingBottomBarActive(!ART_VENN_ADAPTIVE.useVerticalTabRail);
        } catch {
          // Keep current safe-area insets.
        }
      };

      const refreshCreaseGeometry = (): void => {
        try {
          if (!display.isFoldable()) {
            ART_VENN_ADAPTIVE.updateCreaseRects([]);
            return;
          }
          const winRect = win.getWindowProperties().windowRect;
          const region = display.getCurrentFoldCreaseRegion();
          const rects: CreaseRectVp[] = [];
          if (region !== undefined && region.creaseRects !== undefined) {
            for (let i = 0; i < region.creaseRects.length; i++) {
              const r = region.creaseRects[i];
              rects.push({
                left: uiContext.px2vp(r.left - winRect.left),
                top: uiContext.px2vp(r.top - winRect.top),
                width: uiContext.px2vp(r.width),
                height: uiContext.px2vp(r.height)
              });
            }
          }
          ART_VENN_ADAPTIVE.updateCreaseRects(rects);
        } catch {
          ART_VENN_ADAPTIVE.updateCreaseRects([]);
        }
      };

      const syncWindowGeometry = (widthPx: number, heightPx: number): void => {
        const nextW = uiContext.px2vp(widthPx);
        const nextH = uiContext.px2vp(heightPx);
        const nextWidthBp = mapSystemWidthBreakpoint(uiContext.getWindowWidthBreakpoint());
        let rawHeightBp = -1;
        try {
          rawHeightBp = uiContext.getWindowHeightBreakpoint() as number;
        } catch {
          rawHeightBp = -1;
        }
        const nextHeightBp = mapSystemHeightBreakpointEnum(rawHeightBp, nextW, nextH);
        ART_VENN_ADAPTIVE.updateGeometry(nextW, nextH, nextWidthBp, nextHeightBp);
        ART_VENN_WINDOW_INSETS.setFloatingBottomBarActive(!ART_VENN_ADAPTIVE.useVerticalTabRail);
        state.updateWindowGeometry(nextW, nextH, nextWidthBp);
        refreshCreaseGeometry();
      };

      win.setWindowLayoutFullScreen(true).then(() => {
        if (stageGen !== this.windowStageGeneration) {
          return;
        }
        refreshAvoidAreas(true);
      }).catch((fsErr: Object) => {
        if (stageGen !== this.windowStageGeneration) {
          return;
        }
        hilog.warn(DOMAIN, TAG, 'setWindowLayoutFullScreen fallback: %{public}s', JSON.stringify(fsErr));
        refreshAvoidAreas(false);
      });
      refreshAvoidAreas(true);

      this.avoidAreaCallback = (_data: window.AvoidAreaOptions) => {
        if (ART_VENN_WINDOW_INSETS.edgeToEdge) {
          refreshAvoidAreas(true);
        }
      };
      win.on('avoidAreaChange', this.avoidAreaCallback);

      const rect = win.getWindowProperties().windowRect;
      syncWindowGeometry(rect.width, rect.height);

      this.windowSizeCallback = (size: window.Size) => {
        syncWindowGeometry(size.width, size.height);
        if (ART_VENN_WINDOW_INSETS.edgeToEdge) {
          refreshAvoidAreas(true);
        }
      };
      win.on('windowSizeChange', this.windowSizeCallback);

      try {
        if (display.isFoldable()) {
          const initialPosture = classifyFoldStatusCode(display.getFoldStatus() as number);
          let initialMode = classifyFoldDisplayModeCode(0);
          try {
            initialMode = classifyFoldDisplayModeCode(display.getFoldDisplayMode() as number);
          } catch {
            initialMode = classifyFoldDisplayModeCode(0);
          }
          ART_VENN_ADAPTIVE.updateFoldState(true, initialPosture, initialMode);
          state.updateFoldPosture(initialPosture);
          refreshCreaseGeometry();

          const syncLatestWindowRect = (): void => {
            try {
              const latestRect = win.getWindowProperties().windowRect;
              if (latestRect.width > 0 && latestRect.height > 0) {
                syncWindowGeometry(latestRect.width, latestRect.height);
              }
            } catch {
              // Ignore if window rect is temporarily unavailable during fold transition.
            }
          };

          this.foldStatusCallback = (status: display.FoldStatus) => {
            const posture = classifyFoldStatusCode(status as number);
            let nextMode = ART_VENN_ADAPTIVE.foldDisplayMode;
            try {
              nextMode = classifyFoldDisplayModeCode(display.getFoldDisplayMode() as number);
            } catch {
              nextMode = ART_VENN_ADAPTIVE.foldDisplayMode;
            }
            ART_VENN_ADAPTIVE.updateFoldState(true, posture, nextMode);
            state.updateFoldPosture(posture);
            syncLatestWindowRect();
            refreshCreaseGeometry();
            if (ART_VENN_WINDOW_INSETS.edgeToEdge) {
              refreshAvoidAreas(true);
            }
          };
          display.on('foldStatusChange', this.foldStatusCallback);

          this.foldDisplayModeCallback = (mode: display.FoldDisplayMode) => {
            const mapped = classifyFoldDisplayModeCode(mode as number);
            ART_VENN_ADAPTIVE.updateFoldState(true, ART_VENN_ADAPTIVE.foldPosture, mapped);
            syncLatestWindowRect();
            refreshCreaseGeometry();
            if (ART_VENN_WINDOW_INSETS.edgeToEdge) {
              refreshAvoidAreas(true);
            }
          };
          display.on('foldDisplayModeChange', this.foldDisplayModeCallback);
        } else {
          ART_VENN_ADAPTIVE.updateFoldState(false, 'non-foldable', 'unknown');
          state.updateFoldPosture('non-foldable');
        }
      } catch (foldErr) {
        hilog.warn(DOMAIN, TAG, 'Fold observer unavailable: %{public}s', JSON.stringify(foldErr));
        ART_VENN_ADAPTIVE.updateFoldState(false, 'unknown', 'unknown');
        state.updateFoldPosture('unavailable');
      }
    } catch (err) {
      hilog.error(DOMAIN, TAG, 'Failed to attach window observer: %{public}s', JSON.stringify(err));
    }
  }

  private detachObservers(): void {
    if (this.mainWindow && this.windowSizeCallback) {
      try {
        this.mainWindow.off('windowSizeChange', this.windowSizeCallback);
      } catch {
        // Ignore detach errors.
      }
    }
    if (this.mainWindow && this.avoidAreaCallback) {
      try {
        this.mainWindow.off('avoidAreaChange', this.avoidAreaCallback);
      } catch {
        // Ignore detach errors.
      }
    }
    this.avoidAreaCallback = undefined;
    this.windowSizeCallback = undefined;
    this.mainWindow = undefined;
    ART_VENN_WINDOW_INSETS.reset();
    ART_VENN_ADAPTIVE.reset();

    if (this.foldStatusCallback) {
      try {
        display.off('foldStatusChange', this.foldStatusCallback);
      } catch {
        // Ignore detach errors.
      }
    }
    this.foldStatusCallback = undefined;

    if (this.foldDisplayModeCallback) {
      try {
        display.off('foldDisplayModeChange', this.foldDisplayModeCallback);
      } catch {
        // Ignore detach errors.
      }
    }
    this.foldDisplayModeCallback = undefined;
  }
}
