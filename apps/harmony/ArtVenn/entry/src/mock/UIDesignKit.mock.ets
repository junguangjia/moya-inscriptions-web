/**
 * Local Previewer unit-test stub for `@kit.UIDesignKit` (`hvigorw test` only).
 * DevEco SDK 26.0.1 desktop Previewer ships a broken `HdsComponent.hsp` stub
 * (`ComponentContentBase` export mismatch), while real HarmonyOS 6/7 devices and
 * emulators ship the full native `HdsComponent.hsp`. This file is referenced solely
 * by `src/mock/mock-config.json5` for local Hypium runs and is NEVER packaged into
 * Debug or Release HAP binaries.
 */

export enum HdsNavigationTitleMode {
  FREE = 0,
  FULL = 1,
  MINI = 2,
  MODAL = 3
}

export enum ScrollEffectType {
  COMMON_BLUR = 0,
  GRADIENT_BLUR = 1,
  IMMERSIVE_GRADIENT_BLUR = 2
}

export enum BlurStrategy {
  ENABLE = 0,
  DISABLE = 1,
  ADAPTIVE = 2
}

export namespace hdsMaterial {
  export enum MaterialType {
    NONE = 0,
    ADAPTIVE = 1,
    IMMERSIVE = 2
  }
  export enum MaterialLevel {
    EXQUISITE = 0,
    GENTLE = 1,
    SMOOTH = 2,
    ADAPTIVE = 3
  }
}

export class HdsTabsController {
  changeIndex(_index: number): void {}
}

export class HdsSideMenuMainItem {
  constructor(_options?: object) {}
}

export class PrefixIcon {
  constructor(_options?: object) {}
}

export class SuffixArrow {
  constructor(_options?: object) {}
}

export class SuffixSwitch {
  constructor(_options?: object) {}
}

export class SuffixTextAndArrow {
  constructor(_options?: object) {}
}

export class ActionBarButton {
  constructor(_options?: object) {}
}

export class ActionBarStyle {
  constructor(_options?: object) {}
}

export const HdsNavigation: object = new Object();
export const HdsNavDestination: object = new Object();
export const HdsTabs: object = new Object();
export const HdsSideBar: object = new Object();
export const HdsSideMenu: object = new Object();
export const HdsListItemCard: object = new Object();
export const HdsActionBar: object = new Object();
