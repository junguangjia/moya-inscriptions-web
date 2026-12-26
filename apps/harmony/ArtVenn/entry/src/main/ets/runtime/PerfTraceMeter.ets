import { hiTraceMeter } from '@kit.PerformanceAnalysisKit';

/**
 * HP1-HP6 release-baseline performance trace instrumentation (`behavior-release-baseline-profiles`):
 * - Uses official `@kit.PerformanceAnalysisKit` (`hiTraceMeter`) with safe try/catch
 *   so DevEco Profiler Launch/Frame/Allocation captures exact phase spans on device
 *   while unit-test hosts remain zero-overhead and exception-free.
 */
export class PerfTraceMeter {
  static readonly HP1_COLD_START: string = 'ArtVenn.HP1.ColdStartHydrate';
  static readonly HP2_TAB_SWITCH: string = 'ArtVenn.HP2.TabSwitch';
  static readonly HP3_WORKPAGE_OPEN: string = 'ArtVenn.HP3.WorkPageOpen';
  static readonly HP4_ARTICLE_OPEN: string = 'ArtVenn.HP4.ArticleReaderOpen';
  static readonly HP5_POST_FIRST_FRAME: string = 'ArtVenn.HP5.PostFirstFrameLoad';
  static readonly HP6_EDITOR_SAVE: string = 'ArtVenn.HP6.ArticleEditorSave';

  private static nextTaskId: number = 100;

  static begin(name: string): number {
    const id = PerfTraceMeter.nextTaskId++;
    try {
      hiTraceMeter.startTrace(name, id);
    } catch {
      // Safe no-op in host unit test runtime.
    }
    return id;
  }

  static end(name: string, taskId: number): void {
    try {
      hiTraceMeter.finishTrace(name, taskId);
    } catch {
      // Safe no-op in host unit test runtime.
    }
  }
}
