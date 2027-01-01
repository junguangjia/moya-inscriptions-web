import {
  DiscoverInterestSelection,
  EMPTY_INTEREST_SELECTION,
  InterestDimension,
  MAX_DISCOVER_INTERESTS,
  countDiscoverInterests
} from '@artvenn/core-model';
import { KeyValueDriver } from '../storage/KeyValueDriver';

export type ThemePreference = 'light' | 'dark' | 'system';
export type FeedLayoutPreference = 'calligraphy' | 'normal';

const KEY_THEME: string = 'artvenn.pref.theme';
const KEY_FEED_LAYOUT: string = 'artvenn.pref.feed_layout';
const KEY_PERSONALIZATION_OFF: string = 'artvenn.pref.personalization_off';
const KEY_INTERESTS: string = 'artvenn.pref.discover_interests';
const KEY_INTEREST_CARD_DISMISSED: string = 'artvenn.pref.interest_card_dismissed';
const KEY_GUEST_FAVORITES: string = 'artvenn.guest.favorites';
const KEY_REDUCE_MOTION: string = 'artvenn.pref.reduce_motion';
const KEY_HIGH_CONTRAST: string = 'artvenn.pref.high_contrast';

/**
 * Local device preferences store (H1):
 * - Theme defaults to 'light' (HM03 / behavior-theme-device-preference).
 * - Feed layout defaults to 'calligraphy' (single column RTL roll).
 * - Discover interests capped at 12 selections across category/era/script.
 * - Guest favorites live strictly on-device until merged after sign-in in H2.
 */
export class DevicePreferencesStore {
  private readonly driver: KeyValueDriver;

  constructor(driver: KeyValueDriver) {
    this.driver = driver;
  }

  getTheme(): ThemePreference {
    const raw = this.driver.getString(KEY_THEME);
    if (raw === 'dark' || raw === 'system' || raw === 'light') {
      return raw;
    }
    return 'light';
  }

  setTheme(theme: ThemePreference): void {
    this.driver.putString(KEY_THEME, theme);
  }

  getFeedLayout(): FeedLayoutPreference {
    const raw = this.driver.getString(KEY_FEED_LAYOUT);
    if (raw === 'normal' || raw === 'calligraphy') {
      return raw;
    }
    return 'calligraphy';
  }

  setFeedLayout(layout: FeedLayoutPreference): void {
    this.driver.putString(KEY_FEED_LAYOUT, layout);
  }

  isPersonalizationOff(): boolean {
    return this.driver.getString(KEY_PERSONALIZATION_OFF) === '1';
  }

  setPersonalizationOff(off: boolean): void {
    this.driver.putString(KEY_PERSONALIZATION_OFF, off ? '1' : '0');
  }

  isInterestCardDismissed(): boolean {
    return this.driver.getString(KEY_INTEREST_CARD_DISMISSED) === '1';
  }

  setInterestCardDismissed(dismissed: boolean): void {
    this.driver.putString(KEY_INTEREST_CARD_DISMISSED, dismissed ? '1' : '0');
  }

  isReduceMotionEnabled(): boolean {
    return this.driver.getString(KEY_REDUCE_MOTION) === '1';
  }

  setReduceMotionEnabled(enabled: boolean): void {
    this.driver.putString(KEY_REDUCE_MOTION, enabled ? '1' : '0');
  }

  isHighContrastEnabled(): boolean {
    return this.driver.getString(KEY_HIGH_CONTRAST) === '1';
  }

  setHighContrastEnabled(enabled: boolean): void {
    this.driver.putString(KEY_HIGH_CONTRAST, enabled ? '1' : '0');
  }

  getDiscoverInterests(): DiscoverInterestSelection {
    const raw = this.driver.getString(KEY_INTERESTS);
    if (raw === undefined || raw.length === 0) {
      return EMPTY_INTEREST_SELECTION;
    }
    try {
      const parsed = JSON.parse(raw) as Record<string, Object>;
      return {
        category: this.readStringList(parsed['category']),
        era: this.readStringList(parsed['era']),
        script: this.readStringList(parsed['script'])
      };
    } catch {
      return EMPTY_INTEREST_SELECTION;
    }
  }

  toggleDiscoverInterest(dimension: InterestDimension, value: string): DiscoverInterestSelection {
    const current = this.getDiscoverInterests();
    const category = current.category.slice();
    const era = current.era.slice();
    const script = current.script.slice();

    const target = dimension === 'category' ? category : (dimension === 'era' ? era : script);
    const existingIdx = target.indexOf(value);
    if (existingIdx >= 0) {
      target.splice(existingIdx, 1);
    } else if (countDiscoverInterests(current) < MAX_DISCOVER_INTERESTS) {
      target.push(value);
    }

    const updated: DiscoverInterestSelection = { category, era, script };
    this.driver.putString(KEY_INTERESTS, JSON.stringify(updated));
    return updated;
  }

  clearDiscoverInterests(): void {
    this.driver.putString(KEY_INTERESTS, JSON.stringify(EMPTY_INTEREST_SELECTION));
  }

  getGuestFavorites(): string[] {
    const raw = this.driver.getString(KEY_GUEST_FAVORITES);
    if (raw === undefined || raw.length === 0) {
      return [];
    }
    try {
      const parsed = JSON.parse(raw) as Object;
      return this.readStringList(parsed);
    } catch {
      return [];
    }
  }

  isGuestFavorite(contentKey: string): boolean {
    return this.getGuestFavorites().indexOf(contentKey) >= 0;
  }

  toggleGuestFavorite(contentKey: string): boolean {
    const current = this.getGuestFavorites();
    const idx = current.indexOf(contentKey);
    let nextFavorited: boolean;
    if (idx >= 0) {
      current.splice(idx, 1);
      nextFavorited = false;
    } else {
      current.unshift(contentKey);
      nextFavorited = true;
    }
    this.driver.putString(KEY_GUEST_FAVORITES, JSON.stringify(current));
    return nextFavorited;
  }

  private readStringList(raw: Object | undefined): string[] {
    if (!Array.isArray(raw)) {
      return [];
    }
    const out: string[] = [];
    for (let i = 0; i < raw.length; i++) {
      const item: Object = raw[i];
      if (typeof item === 'string' && item.length > 0 && out.indexOf(item) < 0) {
        out.push(item);
      }
    }
    return out;
  }
}
