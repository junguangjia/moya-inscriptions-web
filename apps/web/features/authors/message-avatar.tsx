"use client";

import { useState } from "react";
import styles from "./message-preview.module.css";

export function MessageAvatar({
  name,
  src,
  small = false,
  className = "",
}: {
  name: string | undefined;
  src: string | null;
  small?: boolean;
  className?: string | undefined;
}) {
  const [failedSource, setFailedSource] = useState<string | null>(null);
  const size = small ? 36 : 48;
  return (
    <span
      className={`${styles.avatar}${small ? ` ${styles.smallAvatar}` : ""}${className ? ` ${className}` : ""}`}
      aria-hidden="true"
    >
      {src && src !== failedSource ? (
        <img
          key={src}
          className={styles.avatarImage}
          src={src}
          alt=""
          width={size}
          height={size}
          loading="lazy"
          decoding="async"
          onError={() => setFailedSource(src)}
        />
      ) : (
        (Array.from(name?.trim() ?? "")[0] ?? "友")
      )}
    </span>
  );
}
