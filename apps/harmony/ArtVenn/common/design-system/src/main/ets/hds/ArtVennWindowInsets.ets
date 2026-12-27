/**
 * Reactive hardware-measured window safe-area insets for native HarmonyOS 6 edge-to-edge layout.
 * Updated by `EntryAbility` from `window.setWindowLayoutFullScreen(true)` +
 * `win.getWindowAvoidArea(TYPE_SYSTEM | TYPE_CUTOUT | TYPE_NAVIGATION_INDICATOR)` and
 * `win.on('avoidAreaChange')`. Defaults to `0 / 0` in non-fullscreen or headless unit-test hosts
 * so components never double-pad below an already-inset system bar.
 */
@ObservedV2
export class ArtVennWindowInsetsState {
  @Trace topVp: number = 0;
  @Trace bottomVp: number = 0;
  @Trace edgeToEdge: boolean = false;

  /** Top padding for single-row top bars sitting right beneath the status bar / cutout. */
  get topBarPadVp(): number {
    return this.topVp + 2;
  }

  /** Total height occupied by a compact single-row top bar (`topVp + 2 + 40 + 4 = topVp + 46`). */
  get topBarContentOffsetVp(): number {
    return this.topVp + 46;
  }

  /** Scroll-end clearance so list content scrolls cleanly past the compact floating `HdsTabs` capsule. */
  get floatingTabClearanceVp(): number {
    return Math.max(66, this.bottomVp + 54);
  }

  /** Bottom padding for standalone full-screen action / composer bars above the home indicator. */
  get standaloneBottomPadVp(): number {
    return Math.max(8, this.bottomVp);
  }

  update(topVp: number, bottomVp: number, edgeToEdge: boolean): void {
    this.topVp = Number.isFinite(topVp) && topVp > 0 ? Math.round(topVp * 10) / 10 : 0;
    this.bottomVp = Number.isFinite(bottomVp) && bottomVp > 0 ? Math.round(bottomVp * 10) / 10 : 0;
    this.edgeToEdge = edgeToEdge;
  }

  reset(): void {
    this.topVp = 0;
    this.bottomVp = 0;
    this.edgeToEdge = false;
  }
}

export const ART_VENN_WINDOW_INSETS: ArtVennWindowInsetsState = new ArtVennWindowInsetsState();
