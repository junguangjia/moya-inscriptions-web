import { AbilityConstant, ConfigurationConstant, UIAbility, Want } from '@kit.AbilityKit';
import { hilog } from '@kit.PerformanceAnalysisKit';
import { display, window } from '@kit.ArkUI';
import { mapSystemWidthBreakpoint } from '../adaptive/LayoutMetrics';
import { BootstrapShellState, connectBootstrapShellState } from '../adaptive/BootstrapShellState';

const DOMAIN = 0x0000;
const TAG = 'ArtVennBootstrap';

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
  private foldStatusCallback: ((status: display.FoldStatus) => void) | undefined = undefined;
  private shellState: BootstrapShellState | undefined = undefined;

  onCreate(_want: Want, _launchParam: AbilityConstant.LaunchParam): void {
    hilog.info(DOMAIN, TAG, '%{public}s', 'Ability onCreate');
    this.shellState = connectBootstrapShellState();
  }

  onDestroy(): void {
    hilog.info(DOMAIN, TAG, '%{public}s', 'Ability onDestroy');
  }

  onWindowStageCreate(windowStage: window.WindowStage): void {
    hilog.info(DOMAIN, TAG, '%{public}s', 'Ability onWindowStageCreate');
    this.shellState = connectBootstrapShellState();

    try {
      this.context.getApplicationContext().setColorMode(ConfigurationConstant.ColorMode.COLOR_MODE_NOT_SET);
    } catch (err) {
      hilog.error(DOMAIN, TAG, 'Failed to set colorMode. Cause: %{public}s', JSON.stringify(err));
    }

    windowStage.loadContent('pages/Index', (err) => {
      if (err.code) {
        hilog.error(DOMAIN, TAG, 'Failed to load content. Cause: %{public}s', JSON.stringify(err));
        return;
      }
      hilog.info(DOMAIN, TAG, '%{public}s', 'Succeeded in loading adaptive bootstrap page.');
      this.attachWindowAndFoldObservers(windowStage);
    });
  }

  onWindowStageDestroy(): void {
    hilog.info(DOMAIN, TAG, '%{public}s', 'Ability onWindowStageDestroy');
    this.detachObservers();
  }

  onForeground(): void {
    hilog.info(DOMAIN, TAG, '%{public}s', 'Ability onForeground');
  }

  onBackground(): void {
    hilog.info(DOMAIN, TAG, '%{public}s', 'Ability onBackground');
  }

  private getShellState(): BootstrapShellState {
    if (this.shellState === undefined) {
      this.shellState = connectBootstrapShellState();
    }
    return this.shellState;
  }

  private attachWindowAndFoldObservers(windowStage: window.WindowStage): void {
    const state = this.getShellState();

    try {
      const win = windowStage.getMainWindowSync();
      this.mainWindow = win;
      const uiContext = win.getUIContext();
      const rect = win.getWindowProperties().windowRect;

      const initialBp = mapSystemWidthBreakpoint(uiContext.getWindowWidthBreakpoint());
      state.updateWindowGeometry(uiContext.px2vp(rect.width), uiContext.px2vp(rect.height), initialBp, false);

      this.windowSizeCallback = (size: window.Size) => {
        const nextW = uiContext.px2vp(size.width);
        const nextH = uiContext.px2vp(size.height);
        const nextBp = mapSystemWidthBreakpoint(uiContext.getWindowWidthBreakpoint());
        const transitioned = state.updateWindowGeometry(nextW, nextH, nextBp, true);
        if (transitioned) {
          hilog.info(
            DOMAIN,
            TAG,
            'Window geometry updated: %{public}s x %{public}s vp (bp=%{public}s, transitions=%{public}d)',
            state.windowWidthVp.toFixed(1),
            state.windowHeightVp.toFixed(1),
            state.systemWidthBreakpoint,
            state.geometryTransitions
          );
        }
      };
      win.on('windowSizeChange', this.windowSizeCallback);
    } catch (err) {
      hilog.error(DOMAIN, TAG, 'Failed to attach window size observer: %{public}s', JSON.stringify(err));
    }

    try {
      if (display.isFoldable()) {
        state.updateFoldPosture(describeFoldStatus(display.getFoldStatus()));
        this.foldStatusCallback = (status: display.FoldStatus) => {
          const posture = describeFoldStatus(status);
          state.updateFoldPosture(posture);
          hilog.info(DOMAIN, TAG, 'Diagnostic fold posture observed: %{public}s', posture);
        };
        display.on('foldStatusChange', this.foldStatusCallback);
      } else {
        state.updateFoldPosture('non-foldable');
      }
    } catch (err) {
      hilog.warn(DOMAIN, TAG, 'Fold status observer unavailable: %{public}s', JSON.stringify(err));
      state.updateFoldPosture('unavailable');
    }
  }

  private detachObservers(): void {
    if (this.mainWindow && this.windowSizeCallback) {
      try {
        this.mainWindow.off('windowSizeChange', this.windowSizeCallback);
      } catch (err) {
        hilog.warn(DOMAIN, TAG, 'Failed to detach windowSizeChange: %{public}s', JSON.stringify(err));
      }
    }
    this.windowSizeCallback = undefined;
    this.mainWindow = undefined;

    if (this.foldStatusCallback) {
      try {
        display.off('foldStatusChange', this.foldStatusCallback);
      } catch (err) {
        hilog.warn(DOMAIN, TAG, 'Failed to detach foldStatusChange: %{public}s', JSON.stringify(err));
      }
    }
    this.foldStatusCallback = undefined;
  }
}
