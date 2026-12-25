import type {
  DeviceClass,
  PresentationPlatform,
} from "../shell/device-platform";

// A new namespace resets presentation defaults once without modifying legacy
// choices or unrelated storage. Later choices persist in these same keys.
export const THEME_PREFERENCE_STORAGE_KEY = "yoyi.theme-preference.v2";
export const FEED_LAYOUT_PREFERENCE_STORAGE_KEY = "yoyi.home-feed-layout.v2";
export const DESKTOP_FEED_LAYOUT_PREFERENCE_STORAGE_KEY =
  "yoyi.desktop-feed-layout.v1";

export type ThemePreference = "light" | "dark" | "system";
export const DEFAULT_THEME_PREFERENCE: ThemePreference = "light";
export type FeedLayoutPreference = "single" | "double";

export const feedLayoutLabels = {
  single: "书法模式",
  double: "正常模式",
} as const satisfies Record<FeedLayoutPreference, string>;

export const themePreferences = [
  "light",
  "dark",
  "system",
] as const satisfies readonly ThemePreference[];

export const feedLayoutPreferences = [
  "single",
  "double",
] as const satisfies readonly FeedLayoutPreference[];

export const parseThemePreference = (value: unknown): ThemePreference =>
  themePreferences.includes(value as ThemePreference)
    ? (value as ThemePreference)
    : DEFAULT_THEME_PREFERENCE;

/**
 * An explicit feed layout choice, or null when the viewer never chose one and
 * the platform default applies.
 */
export const parseFeedLayoutPreference = (
  value: unknown,
): FeedLayoutPreference | null =>
  feedLayoutPreferences.includes(value as FeedLayoutPreference)
    ? (value as FeedLayoutPreference)
    : null;

/**
 * Calligraphy is the default; an explicit normal choice remains authoritative.
 * Physical device identity owns this default even in a compact PC window.
 */
const defaultFeedLayouts = {
  phone: "single",
  tablet: "single",
  pc: "single",
} as const satisfies Record<PresentationPlatform, FeedLayoutPreference>;
export const defaultFeedLayoutFor = (
  platform: PresentationPlatform,
  device: DeviceClass = platform === "pc" ? "desktop" : platform,
): FeedLayoutPreference =>
  defaultFeedLayouts[device === "desktop" ? "pc" : platform];

/** Storage scope follows the device, never a resizable presentation width. */
export const feedLayoutStorageKeyFor = (device: DeviceClass): string =>
  device === "desktop"
    ? DESKTOP_FEED_LAYOUT_PREFERENCE_STORAGE_KEY
    : FEED_LAYOUT_PREFERENCE_STORAGE_KEY;

export interface PreferenceStorage {
  readonly getItem: (key: string) => string | null;
  readonly setItem: (key: string, value: string) => void;
}

export const readStoredThemePreference = (
  storage: PreferenceStorage,
): ThemePreference => {
  try {
    return parseThemePreference(storage.getItem(THEME_PREFERENCE_STORAGE_KEY));
  } catch {
    return DEFAULT_THEME_PREFERENCE;
  }
};

export const readStoredFeedLayoutPreference = (
  storage: PreferenceStorage,
  device: DeviceClass = "phone",
): FeedLayoutPreference | null => {
  try {
    return parseFeedLayoutPreference(
      storage.getItem(feedLayoutStorageKeyFor(device)),
    );
  } catch {
    return null;
  }
};

export const persistPreference = (
  storage: PreferenceStorage,
  key: string,
  value: string,
) => {
  try {
    storage.setItem(key, value);
  } catch {
    // Browser privacy settings may disable storage. Session state still works.
  }
};

export const nextThemePreference = (
  current: ThemePreference,
): ThemePreference => {
  const index = themePreferences.indexOf(current);
  return (
    themePreferences[(index + 1) % themePreferences.length] ??
    DEFAULT_THEME_PREFERENCE
  );
};

export const nextFeedLayoutPreference = (
  current: FeedLayoutPreference,
): FeedLayoutPreference => (current === "single" ? "double" : "single");

export const applyThemePreferenceToRoot = (
  root: HTMLElement,
  preference: ThemePreference,
) => {
  root.dataset.themePreference = preference;
  if (preference === "system") {
    root.removeAttribute("data-theme");
  } else {
    root.dataset.theme = preference;
  }
};

export const applyFeedLayoutPreferenceToRoot = (
  root: HTMLElement,
  preference: FeedLayoutPreference,
) => {
  root.dataset.homeLayout = preference;
};

export interface DiscoverPreferences {
  enabled: boolean;
  dismissed: boolean;
  interests: import("@moya/contracts").DiscoverInterests;
}
const discoverStorageKey = "yoyi.discover.preferences.v1";
const defaultDiscover: DiscoverPreferences = {
  enabled: true,
  dismissed: false,
  interests: {},
};
let lastPreferenceText: string | null = null;
let memoryOnly = false;
let lastDiscover = defaultDiscover;
const subscribers = new Set<() => void>();
export function readDiscoverPreferences(): DiscoverPreferences {
  if (typeof window === "undefined") return defaultDiscover;
  if (memoryOnly) return lastDiscover;
  try {
    const raw = localStorage.getItem(discoverStorageKey);
    if (raw === lastPreferenceText) return lastDiscover;
    const data = raw ? JSON.parse(raw) : null;
    const interests: DiscoverPreferences["interests"] = {};
    let remaining = 12;
    for (const d of ["category", "script", "era"] as const) {
      const values: unknown = data?.interests?.[d];
      if (Array.isArray(values)) {
        const valid = [
          ...new Set(
            values.filter(
              (s): s is string =>
                typeof s === "string" && s.length > 0 && s.length <= 32,
            ),
          ),
        ].slice(0, remaining);
        if (valid.length) interests[d] = valid;
        remaining -= valid.length;
      }
    }
    lastDiscover = {
      enabled: data?.enabled !== false,
      dismissed: data?.dismissed === true,
      interests,
    };
    lastPreferenceText = raw;
  } catch {
    /* Retain the user's choice in memory when storage is unavailable. */
  }
  return lastDiscover;
}
export const serverDiscoverPreferences = () => defaultDiscover;
export function setDiscoverPreferences(patch: Partial<DiscoverPreferences>) {
  lastDiscover = { ...readDiscoverPreferences(), ...patch };
  lastPreferenceText = JSON.stringify(lastDiscover);
  try {
    localStorage.setItem(discoverStorageKey, lastPreferenceText);
  } catch {
    memoryOnly = true;
  }
  for (const callback of subscribers) callback();
}
export function subscribeDiscoverPreferences(listener: () => void) {
  subscribers.add(listener);
  const sync = (event: StorageEvent) => {
    if (event.key === null || event.key === discoverStorageKey) listener();
  };
  window.addEventListener("storage", sync);
  return () => {
    subscribers.delete(listener);
    window.removeEventListener("storage", sync);
  };
}
export function discoverRequestPreferences() {
  const p = readDiscoverPreferences();
  return p.enabled
    ? { interests: p.interests }
    : { personalization: "off" as const };
}
