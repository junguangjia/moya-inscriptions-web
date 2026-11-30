"use client";

import { createContext, useContext } from "react";

import { useThreadProposal } from "./use-thread-proposal";

import type { ReactNode } from "react";
import type { ThreadProposal } from "./use-thread-proposal";

const ThreadProposalContext = createContext<ThreadProposal | null>(null);

/**
 * Holds the one 提出话题 proposal above the layout-dependent navigation
 * (#390 r2 M-3). The dock entry that opens the composer is remounted when a
 * desktop window crosses the wide-layout width (the PC rail and the phone dock
 * are different trees), and a proposal whose outcome is unknown must keep its
 * locked text and its requestId through that, so a retry confirms the same
 * Thread instead of publishing a second one. Typed text survives the remount
 * too. The dock entry reads it with `useThreadProposalState` and still hands
 * it to the composer as a prop.
 *
 * It needs the author context (`useThreadProposal` reads `useAuthors`), so it
 * renders inside `AuthorProvider`; an account change clears it as before.
 */
export const ThreadProposalProvider = ({
  children,
}: {
  readonly children: ReactNode;
}) => {
  const proposal = useThreadProposal();
  return (
    <ThreadProposalContext.Provider value={proposal}>
      {children}
    </ThreadProposalContext.Provider>
  );
};

/** The proposal held by the nearest `ThreadProposalProvider`, else null. */
export const useThreadProposalState = (): ThreadProposal | null =>
  useContext(ThreadProposalContext);
