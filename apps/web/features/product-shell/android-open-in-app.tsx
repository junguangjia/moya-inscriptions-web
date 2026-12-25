"use client";

import { createContext, useContext } from "react";
import type { ReactNode } from "react";
import {
  androidOpenInAppUrl,
  type AndroidOpenInAppDestination,
} from "./android-open-in-app-url";
import styles from "./android-open-in-app.module.css";

const AndroidAppLinkHost = createContext<string | null>(null);

export function AndroidOpenInAppProvider({
  children,
  host,
}: {
  readonly children: ReactNode;
  readonly host: string | null;
}) {
  return (
    <AndroidAppLinkHost.Provider value={host}>
      {children}
    </AndroidAppLinkHost.Provider>
  );
}

export function AndroidOpenInApp({
  className,
  ...destination
}: AndroidOpenInAppDestination & { readonly className?: string | undefined }) {
  const host = useContext(AndroidAppLinkHost);
  if (host === null) return null;
  return (
    <a
      className={className ? `${styles.link} ${className}` : styles.link}
      href={androidOpenInAppUrl(host, destination)}
    >
      在 ArtVenn 中打开
    </a>
  );
}
