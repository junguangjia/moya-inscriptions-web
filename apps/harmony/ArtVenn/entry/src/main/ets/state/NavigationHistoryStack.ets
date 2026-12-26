/**
 * LIFO Shell Navigation History Stack (`behavior-shell-navigation-history`):
 * - Preserves opener tab and pushed-surface order across WorkPage, Author Profile,
 *   Article Reader, Collection Detail, Composer, and Article Editor so predictive
 *   back returns to the exact prior surface (e.g. Discover -> Author -> WorkPage
 *   -> Back -> Author -> Back -> Discover) while restoring tab scroll anchors.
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

export class NavigationHistoryStack {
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
  }

  pop(): ShellHistoryEntry | undefined {
    return this.stack.pop();
  }

  removeKind(kind: ShellSurfaceKind): void {
    for (let i = this.stack.length - 1; i >= 0; i--) {
      if (this.stack[i].kind === kind) {
        this.stack.splice(i, 1);
      }
    }
  }

  clear(): void {
    this.stack.length = 0;
  }

  snapshot(): ReadonlyArray<ShellHistoryEntry> {
    return this.stack.slice();
  }
}
