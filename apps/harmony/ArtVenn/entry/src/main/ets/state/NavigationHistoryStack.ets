/**
 * LIFO Shell Navigation History Stack (`behavior-shell-navigation-history`):
 * - Preserves opener tab and pushed-surface order across WorkPage, Author Profile,
 *   Article Reader, Collection Detail, Composer, and Article Editor so predictive
 *   back returns to the exact prior surface (e.g. Discover -> Author -> WorkPage
 *   -> Back -> Author -> Back -> Discover) while mirroring cleanly into HarmonyOS
 *   `HdsNavigation` + `NavPathStack`.
 */

export type ShellSurfaceKind =
  | 'work_page'
  | 'author_profile'
  | 'article_reader'
  | 'collection_detail'
  | 'composer'
  | 'article_editor';

export interface ShellHistoryEntry {
  readonly kind: ShellSurfaceKind;
  readonly targetId: string;
  readonly openerTab: string;
  readonly openerFocusKey: string;
}

const MAX_HISTORY_DEPTH: number = 24;

@ObservedV2
export class NavigationHistoryStack {
  @Trace revision: number = 0;
  private readonly stack: ShellHistoryEntry[] = [];

  depth(): number {
    return this.stack.length;
  }

  peek(): ShellHistoryEntry | undefined {
    if (this.stack.length === 0) {
      return undefined;
    }
    return this.stack[this.stack.length - 1];
  }

  push(entry: ShellHistoryEntry): void {
    const top = this.peek();
    if (top !== undefined && top.kind === entry.kind && top.targetId === entry.targetId) {
      return;
    }
    this.stack.push(entry);
    while (this.stack.length > MAX_HISTORY_DEPTH) {
      this.stack.shift();
    }
    this.revision += 1;
  }

  pop(): ShellHistoryEntry | undefined {
    const popped = this.stack.pop();
    if (popped !== undefined) {
      this.revision += 1;
    }
    return popped;
  }

  removeKind(kind: ShellSurfaceKind): void {
    let changed = false;
    for (let i = this.stack.length - 1; i >= 0; i--) {
      if (this.stack[i].kind === kind) {
        this.stack.splice(i, 1);
        changed = true;
      }
    }
    if (changed) {
      this.revision += 1;
    }
  }

  clear(): void {
    if (this.stack.length > 0) {
      this.stack.length = 0;
      this.revision += 1;
    }
  }

  snapshot(): ReadonlyArray<ShellHistoryEntry> {
    return this.stack.slice();
  }
}
