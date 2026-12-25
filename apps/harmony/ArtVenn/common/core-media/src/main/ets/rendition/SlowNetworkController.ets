/**
 * Slow-network rendition adaptation (HM04):
 * - Degrades feed slots to smaller renditions when an image load exceeds 1200 ms.
 * - Restores full display renditions once settled for 1000 ms without slow loads.
 */
export const SLOW_NETWORK_DEGRADE_THRESHOLD_MS: number = 1200;
export const SLOW_NETWORK_UPGRADE_SETTLE_MS: number = 1000;

export class SlowNetworkController {
  private degraded: boolean = false;
  private lastSlowEventMs: number = 0;

  isDegraded(): boolean {
    return this.degraded;
  }

  recordLoadDuration(durationMs: number, nowMs: number): boolean {
    if (durationMs >= SLOW_NETWORK_DEGRADE_THRESHOLD_MS) {
      this.degraded = true;
      this.lastSlowEventMs = nowMs;
    }
    return this.degraded;
  }

  evaluateSettleUpgrade(nowMs: number): boolean {
    if (this.degraded && nowMs - this.lastSlowEventMs >= SLOW_NETWORK_UPGRADE_SETTLE_MS) {
      this.degraded = false;
    }
    return this.degraded;
  }

  reset(): void {
    this.degraded = false;
    this.lastSlowEventMs = 0;
  }
}
