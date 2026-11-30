"use client";

import { createContext, useContext, type ReactNode } from "react";

const ReadOnly = createContext(false);

/**
 * A reviewer's view of an Owner page (Issue #441). Pages hide their write controls
 * when useReadOnly() is true. Hiding is presentation only: every endpoint refuses a
 * reviewer's writes by itself.
 */
export const ReadOnlyProvider = ({
  readOnly,
  children,
}: {
  readonly readOnly: boolean;
  readonly children: ReactNode;
}) => (
  <ReadOnly.Provider value={readOnly}>
    {readOnly ? (
      <p className="archive-inline-notice" role="note">
        审核员只能查看，不能修改。
      </p>
    ) : null}
    {children}
  </ReadOnly.Provider>
);

export const useReadOnly = (): boolean => useContext(ReadOnly);
