"use client";

import { useEffect, useRef, useState } from "react";
import { avatarThumbSrc } from "../media/profile-image";
import { useAuthors } from "./author-context";
import { authorClient } from "./author-data";

export const useAuthorAvatarSources = (authorIds: readonly string[]) => {
  const author = useAuthors();
  const viewerId = author.viewer?.id ?? null;
  const suspended = author.checking || author.sessionError;
  const scope = JSON.stringify([viewerId, author.revision, suspended]);
  const ids = JSON.stringify(
    [...new Set(authorIds)].filter((id) => id !== viewerId).sort(),
  );
  const cache = useRef({ scope, avatars: new Map<string, string | null>() });
  const [snapshot, setSnapshot] = useState(cache.current);

  useEffect(() => {
    if (cache.current.scope !== scope)
      cache.current = { scope, avatars: new Map() };
    if (suspended) return;
    const current = cache.current;
    const pending = (JSON.parse(ids) as string[]).filter(
      (id) => !current.avatars.has(id),
    );
    if (pending.length === 0) return;
    const controller = new AbortController();
    let cursor = 0;
    const load = async () => {
      while (!controller.signal.aborted && cursor < pending.length) {
        const id = pending[cursor++];
        if (!id) return;
        let src: string | null = null;
        try {
          const profile = await authorClient.profile(id, controller.signal);
          src = avatarThumbSrc(profile.avatar);
        } catch {
          // An unavailable profile uses the initial-letter fallback.
        }
        if (controller.signal.aborted) return;
        current.avatars.set(id, src);
        setSnapshot({ scope, avatars: new Map(current.avatars) });
      }
    };
    // Resolve each distinct author once per revision with a bounded queue.
    for (let n = 0; n < Math.min(4, pending.length); n++) void load();
    return () => controller.abort();
  }, [ids, scope, suspended]);

  return (id: string) => {
    if (suspended) return null;
    if (id === viewerId) return author.avatarSrc;
    return snapshot.scope === scope ? (snapshot.avatars.get(id) ?? null) : null;
  };
};
