import { AppStorageV2 } from '@kit.ArkUI';
import {
  BOOTSTRAP_PROBES,
  BOOTSTRAP_STATE_STORAGE_KEY,
  BreakpointName,
  DiagnosticProbe,
  sanitizeDimensionVp
} from './LayoutMetrics';

@ObservedV2
export class BootstrapShellState {
  @Trace windowWidthVp: number = 0;
  @Trace windowHeightVp: number = 0;
  @Trace systemWidthBreakpoint: BreakpointName = 'sm';
  @Trace foldPosture: string = 'non-foldable';
  @Trace selectedProbeId: string = BOOTSTRAP_PROBES[0].id;
  @Trace continuityCounter: number = 0;
  @Trace geometryTransitions: number = 0;
  @Trace lastAction: string = '已就绪 · 等待交互或尺寸变化';

  updateWindowGeometry(
    widthVp: number,
    heightVp: number,
    systemBp: BreakpointName,
    countTransition: boolean
  ): boolean {
    const nextW = sanitizeDimensionVp(widthVp);
    const nextH = sanitizeDimensionVp(heightVp);
    const changed = Math.abs(nextW - this.windowWidthVp) >= 1 || Math.abs(nextH - this.windowHeightVp) >= 1;

    this.windowWidthVp = nextW;
    this.windowHeightVp = nextH;
    this.systemWidthBreakpoint = systemBp;

    if (countTransition && changed) {
      this.geometryTransitions += 1;
      return true;
    }
    return false;
  }

  updateFoldPosture(posture: string): void {
    this.foldPosture = posture;
  }

  adjustCounter(delta: number, label: string): void {
    this.continuityCounter += delta;
    this.lastAction = `${label}（当前计数 ${this.continuityCounter}）`;
  }

  resetCounter(): void {
    this.continuityCounter = 0;
    this.lastAction = '已重置状态计数器（当前计数 0）';
  }

  selectProbe(probe: DiagnosticProbe): void {
    this.selectedProbeId = probe.id;
    this.lastAction = `已选择诊断项 ${probe.code} · ${probe.title}`;
  }
}

export function connectBootstrapShellState(): BootstrapShellState {
  const connected = AppStorageV2.connect(
    BootstrapShellState,
    BOOTSTRAP_STATE_STORAGE_KEY,
    () => new BootstrapShellState()
  );
  return connected !== undefined ? connected : new BootstrapShellState();
}
