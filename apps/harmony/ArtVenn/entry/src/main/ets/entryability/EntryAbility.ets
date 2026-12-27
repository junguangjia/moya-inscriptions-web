import { AbilityConstant, Configuration, ConfigurationConstant, UIAbility, Want } from '@kit.AbilityKit';
import { accessibility } from '@kit.AccessibilityKit';
import { text } from '@kit.ArkGraphics2D';
import { fileIo } from '@kit.CoreFileKit';
import { hilog } from '@kit.PerformanceAnalysisKit';
import { KeyboardAvoidMode, display, window } from '@kit.ArkUI';
import {
  ART_VENN_WINDOW_INSETS,
  ArtVennFontRegistry,
  ArtVennHaptics,
  DEFAULT_EDITORIAL_FONT,
  clampReadableFontScale
} from '@artvenn/design-system';
import { QaScenarioId } from '@artvenn/feature-qa';
import { mapSystemWidthBreakpoint } from '../adaptive/LayoutMetrics';
import { HarmonyVibratorSink } from '../runtime/HarmonyHapticsSink';
import { PreferencesKeyValueDriver } from '../runtime/PreferencesKeyValueDriver';
import { AssetStoreVaultDriver } from '../runtime/AssetStoreVaultDriver';
import { HuksDraftCipherDriver } from '../runtime/HuksDraftCipherDriver';
import { PerfTraceMeter } from '../runtime/PerfTraceMeter';
import {
  AppShellState,
  configureAppShellCredentialVault,
  configureAppShellDraftCipherDriver,
  configureAppShellStorageDriver,
  connectAppShellState
} from '../state/AppShellState';

const DOMAIN = 0x0000;
const TAG = 'ArtVennHarmony';

function describeFoldStatus(status: display.FoldStatus): string {
  switch (status) {
    case display.FoldStatus.FOLD_STATUS_EXPANDED:
      return 'expanded';
    case display.FoldStatus.FOLD_STATUS_FOLDED:
      return 'folded';
    case display.FoldStatus.FOLD_STATUS_HALF_FOLDED:
      return 'half-folded';
    default:
      return 'unknown';
  }
}

export default class EntryAbility extends UIAbility {
  private mainWindow: window.Window | undefined = undefined;
  private windowSizeCallback: ((size: window.Size) => void) | undefined = undefined;
  private avoidAreaCallback: ((data: window.AvoidAreaOptions) => void) | undefined = undefined;
  private foldStatusCallback: ((status: display.FoldStatus) => void) | undefined = undefined;
  private shellState: AppShellState | undefined = undefined;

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
    if (this.shellState !== undefined) {
      this.shellState.close();
    }
    ArtVennHaptics.resetSink();
  }

  onWindowStageCreate(windowStage: window.WindowStage): void {
    hilog.info(DOMAIN, TAG, '%{public}s', 'EntryAbility onWindowStageCreate');
    this.shellState = connectAppShellState();

    try {
      this.context.getApplicationContext().setColorMode(ConfigurationConstant.ColorMode.COLOR_MODE_NOT_SET);
    } catch (err) {
      hilog.error(DOMAIN, TAG, 'Failed to set colorMode: %{public}s', JSON.stringify(err));
    }

    windowStage.loadContent('pages/Index', (err) => {
      if (err.code) {
        hilog.error(DOMAIN, TAG, 'Failed to load Index: %{public}s', JSON.stringify(err));
        return;
      }
      this.attachWindowAndFoldObservers(windowStage);
    });
  }

  onWindowStageDestroy(): void {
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

  private consumeIncomingWant(want: Want): void {
    if (want.parameters !== undefined) {
      const qaParam: Object | undefined = want.parameters['artvennQaScenario'] as Object | undefined;
      if (typeof qaParam === 'string' && qaParam.length > 0 && this.getShellState().isQaAvailable()) {
        this.getShellState().applyQaScenario(qaParam as QaScenarioId);
      }
    }
    if (want.uri !== undefined && want.uri.length > 0) {
      this.getShellState().handleDeepLink(want.uri);
    }
  }

  private attachWindowAndFoldObservers(windowStage: window.WindowStage): void {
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
          return;
        }
        try {
          const sysArea = win.getWindowAvoidArea(window.AvoidAreaType.TYPE_SYSTEM);
          const cutoutArea = win.getWindowAvoidArea(window.AvoidAreaType.TYPE_CUTOUT);
          const navArea = win.getWindowAvoidArea(window.AvoidAreaType.TYPE_NAVIGATION_INDICATOR);
          const topPx = Math.max(
            sysArea.topRect.height,
            cutoutArea.topRect.height > 0 ? cutoutArea.topRect.top + cutoutArea.topRect.height : 0
          );
          const gesturePx = navArea.bottomRect.height;
          const sysNavPx = sysArea.bottomRect.height;
          ART_VENN_WINDOW_INSETS.update(
            uiContext.px2vp(topPx),
            uiContext.px2vp(gesturePx),
            uiContext.px2vp(sysNavPx),
            true
          );
        } catch {
          // Keep current safe-area insets.
        }
      };

      win.setWindowLayoutFullScreen(true).then(() => {
        refreshAvoidAreas(true);
      }).catch((fsErr: Object) => {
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

      const initialBp = mapSystemWidthBreakpoint(uiContext.getWindowWidthBreakpoint());
      state.updateWindowGeometry(uiContext.px2vp(rect.width), uiContext.px2vp(rect.height), initialBp);

      this.windowSizeCallback = (size: window.Size) => {
        const nextW = uiContext.px2vp(size.width);
        const nextH = uiContext.px2vp(size.height);
        const nextBp = mapSystemWidthBreakpoint(uiContext.getWindowWidthBreakpoint());
        state.updateWindowGeometry(nextW, nextH, nextBp);
      };
      win.on('windowSizeChange', this.windowSizeCallback);
    } catch (err) {
      hilog.error(DOMAIN, TAG, 'Failed to attach window observer: %{public}s', JSON.stringify(err));
    }

    try {
      if (display.isFoldable()) {
        state.updateFoldPosture(describeFoldStatus(display.getFoldStatus()));
        this.foldStatusCallback = (status: display.FoldStatus) => {
          state.updateFoldPosture(describeFoldStatus(status));
        };
        display.on('foldStatusChange', this.foldStatusCallback);
      } else {
        state.updateFoldPosture('non-foldable');
      }
    } catch (err) {
      hilog.warn(DOMAIN, TAG, 'Fold observer unavailable: %{public}s', JSON.stringify(err));
      state.updateFoldPosture('unavailable');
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

    if (this.foldStatusCallback) {
      try {
        display.off('foldStatusChange', this.foldStatusCallback);
      } catch {
        // Ignore detach errors.
      }
    }
    this.foldStatusCallback = undefined;
  }
}
