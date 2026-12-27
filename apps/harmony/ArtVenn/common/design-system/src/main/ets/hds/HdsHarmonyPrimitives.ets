import { LengthMetrics, curves } from '@kit.ArkUI';
import {
  BlurStrategy,
  HdsNavigationTitleBarStyle,
  ScrollEffectType,
  TitleBarStyleOptions,
  hdsMaterial
} from '@kit.UIDesignKit';
import {
  HARMONY_RADII,
  HarmonyPalette,
  resolveHarmonyPalette
} from '../tokens/GeneratedHarmonyTokens';
import { ArtVennFontRegistry } from '../typography/ArtVennFontRegistry';
import { ArtVennHaptics } from '../haptics/ArtVennHaptics';
import { MIN_TOUCH_TARGET_VP } from '../accessibility/AccessibilityRuntime';

export const HDS_CARD_RADIUS_VP: number = 20;
export const HDS_INNER_RADIUS_VP: number = 14;
export const HDS_ICON_BUTTON_VP: number = 38;
export const HDS_FLOATING_TAB_CLEARANCE_VP: number = 78;
export const HDS_HEADER_CLEARANCE_VP: number = 96;

export interface HdsSegmentOption {
  readonly id: string;
  readonly label: string;
  readonly symbol?: Resource;
}

export function resolveHdsSpringCurve(reduceMotion: boolean): ICurve | Curve {
  if (reduceMotion) {
    return Curve.Linear;
  }
  return curves.springMotion(0.32, 0.86);
}

/**
 * Builds the canonical HarmonyOS 6 HDS title bar style (`HdsNavigation` / `HdsNavDestination`):
 * - Uses `ScrollEffectType.IMMERSIVE_GRADIENT_BLUR` + `hdsMaterial.MaterialType.IMMERSIVE`
 *   so scrolling content glides smoothly beneath the translucent header with real optical blur.
 * - Degrades cleanly to opaque high-contrast surface when `highContrast` is enabled.
 */
export function buildHdsTitleBarStyle(
  palette: HarmonyPalette,
  isDark: boolean,
  highContrast: boolean
): TitleBarStyleOptions {
  const originalStyle: HdsNavigationTitleBarStyle = {
    backgroundStyle: {
      backgroundColor: highContrast ? palette.paper : Color.Transparent,
      maskExtraHeight: 28,
      blurRadius: highContrast ? 0 : 32
    },
    contentStyle: {
      titleStyle: {
        mainTitleColor: palette.ink,
        subTitleColor: palette.inkThird
      },
      menuStyle: {
        backgroundColor: highContrast ? palette.slot : (isDark ? '#33E7E1D6' : '#1F27241F'),
        iconColor: palette.ink,
        textColor: palette.ink
      },
      backIconStyle: {
        backgroundColor: highContrast ? palette.slot : (isDark ? '#33E7E1D6' : '#1F27241F'),
        iconColor: palette.ink
      },
      dividerStyle: {
        dividerColor: highContrast ? palette.borderStrong : palette.borderRule
      }
    }
  };

  const scrollEffectStyle: HdsNavigationTitleBarStyle = {
    backgroundStyle: {
      backgroundColor: highContrast ? palette.paper : (isDark ? '#CC24231F' : '#CCF4F0E6'),
      maskExtraHeight: 24,
      blurRadius: highContrast ? 0 : 48
    },
    contentStyle: {
      titleStyle: {
        mainTitleColor: palette.ink,
        subTitleColor: palette.inkSecond
      },
      menuStyle: {
        backgroundColor: highContrast ? palette.slot : (isDark ? '#3DE7E1D6' : '#2627241F'),
        iconColor: palette.ink,
        textColor: palette.ink
      },
      backIconStyle: {
        backgroundColor: highContrast ? palette.slot : (isDark ? '#3DE7E1D6' : '#2627241F'),
        iconColor: palette.ink
      },
      dividerStyle: {
        dividerColor: palette.borderRule
      }
    }
  };

  return {
    scrollEffectOpts: {
      enableScrollEffect: !highContrast,
      scrollEffectType: ScrollEffectType.IMMERSIVE_GRADIENT_BLUR,
      blurEffectiveStartOffset: LengthMetrics.vp(0),
      blurEffectiveEndOffset: LengthMetrics.vp(48)
    },
    originalStyle,
    scrollEffectStyle,
    blurStrategy: highContrast ? BlurStrategy.DISABLE : BlurStrategy.ADAPTIVE,
    systemMaterialEffect: highContrast
      ? { materialType: hdsMaterial.MaterialType.NONE }
      : {
          materialType: hdsMaterial.MaterialType.IMMERSIVE,
          materialLevel: hdsMaterial.MaterialLevel.EXQUISITE
        }
  };
}

/**
 * Official HarmonyOS 6 circular 40x40 vp translucent optical icon button
 * with `SymbolGlyph`, `BounceSymbolEffect`, `BlurStyle`, and `clickEffect`.
 */
@ComponentV2
export struct HdsCircularIconButton {
  @Param @Require symbol: Resource;
  @Param label: string = '';
  @Param isDark: boolean = false;
  @Param highContrast: boolean = false;
  @Param prominent: boolean = false;
  @Param active: boolean = false;
  @Param onDarkMedia: boolean = false;
  @Param buttonSizeVp: number = HDS_ICON_BUTTON_VP;
  @Param iconSizeFp: number = 20;
  @Param onTap: () => void = () => {};

  @Local private bounceTrigger: number = 0;

  @Computed
  get palette(): HarmonyPalette {
    return resolveHarmonyPalette(this.isDark);
  }

  private resolvedBgColor(): ResourceColor {
    if (this.prominent) {
      return this.palette.seal;
    }
    if (this.onDarkMedia) {
      return '#661B1A17';
    }
    if (this.highContrast) {
      return this.palette.slot;
    }
    return this.isDark ? '#38E7E1D6' : '#1A27241F';
  }

  private resolvedIconColor(): ResourceColor {
    if (this.prominent) {
      return this.palette.onSeal;
    }
    if (this.active) {
      return this.palette.seal;
    }
    if (this.onDarkMedia) {
      return '#F4F0E6';
    }
    return this.palette.ink;
  }

  build() {
    Button({ type: ButtonType.Circle, stateEffect: true }) {
      SymbolGlyph(this.symbol)
        .fontSize(this.iconSizeFp)
        .fontColor([this.resolvedIconColor()])
        .renderingStrategy(SymbolRenderingStrategy.SINGLE)
        .symbolEffect(new BounceSymbolEffect(EffectScope.WHOLE, EffectDirection.UP), this.bounceTrigger)
    }
    .width(this.buttonSizeVp)
    .height(this.buttonSizeVp)
    .backgroundColor(this.resolvedBgColor())
    .backgroundBlurStyle(
      this.prominent || this.highContrast
        ? BlurStyle.NONE
        : (this.onDarkMedia ? BlurStyle.BACKGROUND_THICK : BlurStyle.COMPONENT_THICK)
    )
    .clickEffect({ level: ClickEffectLevel.LIGHT, scale: 0.92 })
    .accessibilityText(this.label)
    .responseRegion({
      x: -Math.max(2, Math.ceil((MIN_TOUCH_TARGET_VP - this.buttonSizeVp) / 2)),
      y: -Math.max(2, Math.ceil((MIN_TOUCH_TARGET_VP - this.buttonSizeVp) / 2)),
      width: Math.max(this.buttonSizeVp + 4, MIN_TOUCH_TARGET_VP),
      height: Math.max(this.buttonSizeVp + 4, MIN_TOUCH_TARGET_VP)
    })
    .onClick(() => {
      this.bounceTrigger += 1;
      ArtVennHaptics.trigger('selection_tick');
      this.onTap();
    })
  }
}

/**
 * HarmonyOS 6 section header aligned with grouped `HdsListItemCard` containers.
 */
@ComponentV2
export struct HdsSectionHeader {
  @Param @Require title: string;
  @Param actionLabel: string = '';
  @Param isDark: boolean = false;
  @Param accent: boolean = false;
  @Param onAction: () => void = () => {};

  @Computed
  get palette(): HarmonyPalette {
    return resolveHarmonyPalette(this.isDark);
  }

  build() {
    Row() {
      Text(this.title)
        .fontFamily(ArtVennFontRegistry.resolveFamily('interface'))
        .fontSize(13)
        .fontWeight(FontWeight.Medium)
        .fontColor(this.accent ? this.palette.seal : this.palette.inkThird)
        .layoutWeight(1)
      if (this.actionLabel.length > 0) {
        Text(this.actionLabel)
          .fontSize(13)
          .fontWeight(FontWeight.Medium)
          .fontColor(this.palette.seal)
          .padding({ left: 8, right: 4, top: 6, bottom: 6 })
          .onClick(() => {
            ArtVennHaptics.trigger('selection_tick');
            this.onAction();
          })
      }
    }
    .width('100%')
    .padding({ left: 12, right: 8, top: 4, bottom: 6 })
  }
}

/**
 * HarmonyOS 6 capsule segmented control with spring-animated selection capsule and clickEffect.
 */
@ComponentV2
export struct HdsSegmentControl {
  @Param @Require options: ReadonlyArray<HdsSegmentOption>;
  @Param @Require selectedId: string;
  @Param isDark: boolean = false;
  @Param reduceMotion: boolean = false;
  @Param onSelect: (id: string) => void = () => {};

  @Computed
  get palette(): HarmonyPalette {
    return resolveHarmonyPalette(this.isDark);
  }

  build() {
    Row({ space: 4 }) {
      ForEach(this.options.slice(), (opt: HdsSegmentOption) => {
        Row({ space: 5 }) {
          if (opt.symbol !== undefined) {
            SymbolGlyph(opt.symbol)
              .fontSize(14)
              .fontColor([this.selectedId === opt.id ? this.palette.seal : this.palette.inkSecond])
          }
          Text(opt.label)
            .fontFamily(ArtVennFontRegistry.resolveFamily('interface'))
            .fontSize(13)
            .fontWeight(this.selectedId === opt.id ? FontWeight.Medium : FontWeight.Normal)
            .fontColor(this.selectedId === opt.id ? this.palette.seal : this.palette.inkSecond)
            .maxLines(1)
        }
        .layoutWeight(1)
        .height(32)
        .justifyContent(FlexAlign.Center)
        .alignItems(VerticalAlign.Center)
        .borderRadius(16)
        .backgroundColor(this.selectedId === opt.id ? this.palette.raised : Color.Transparent)
        .shadow(this.selectedId === opt.id && !this.isDark ? ShadowStyle.OUTER_DEFAULT_XS : undefined)
        .animation({
          duration: this.reduceMotion ? 0 : 220,
          curve: Curve.FastOutSlowIn
        })
        .clickEffect({ level: ClickEffectLevel.LIGHT, scale: 0.96 })
        .onClick(() => {
          if (this.selectedId !== opt.id) {
            ArtVennHaptics.trigger('selection_tick');
            this.onSelect(opt.id);
          }
        })
      }, (opt: HdsSegmentOption) => `seg_${opt.id}`)
    }
    .width('100%')
    .height(40)
    .padding(4)
    .borderRadius(20)
    .backgroundColor(this.palette.slot)
  }
}

/**
 * HarmonyOS 6 clean grouped empty/error state card with hierarchical `SymbolGlyph`.
 */
@ComponentV2
export struct HdsEmptyStateView {
  @Param @Require symbol: Resource;
  @Param @Require headline: string;
  @Param body: string = '';
  @Param primaryActionLabel: string = '';
  @Param secondaryActionLabel: string = '';
  @Param isDark: boolean = false;
  @Param onPrimaryAction: () => void = () => {};
  @Param onSecondaryAction: () => void = () => {};

  @Computed
  get palette(): HarmonyPalette {
    return resolveHarmonyPalette(this.isDark);
  }

  build() {
    Column({ space: 14 }) {
      Column() {
        SymbolGlyph(this.symbol)
          .fontSize(36)
          .fontColor([this.palette.inkThird, this.palette.seal])
          .renderingStrategy(SymbolRenderingStrategy.MULTIPLE_OPACITY)
      }
      .width(68)
      .height(68)
      .borderRadius(34)
      .justifyContent(FlexAlign.Center)
      .alignItems(HorizontalAlign.Center)
      .backgroundColor(this.palette.slot)

      Text(this.headline)
        .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
        .fontSize(19)
        .fontColor(this.palette.ink)
        .textAlign(TextAlign.Center)

      if (this.body.length > 0) {
        Text(this.body)
          .fontSize(13)
          .lineHeight(20)
          .fontColor(this.palette.inkSecond)
          .textAlign(TextAlign.Center)
      }

      if (this.primaryActionLabel.length > 0 || this.secondaryActionLabel.length > 0) {
        Row({ space: 12 }) {
          if (this.primaryActionLabel.length > 0) {
            Button(this.primaryActionLabel)
              .type(ButtonType.Capsule)
              .backgroundColor(this.palette.seal)
              .fontColor(this.palette.onSeal)
              .fontSize(14)
              .height(40)
              .padding({ left: 22, right: 22 })
              .clickEffect({ level: ClickEffectLevel.LIGHT, scale: 0.96 })
              .onClick(() => {
                ArtVennHaptics.trigger('selection_tick');
                this.onPrimaryAction();
              })
          }
          if (this.secondaryActionLabel.length > 0) {
            Button(this.secondaryActionLabel)
              .type(ButtonType.Capsule)
              .backgroundColor(this.palette.slot)
              .fontColor(this.palette.ink)
              .fontSize(14)
              .height(40)
              .padding({ left: 20, right: 20 })
              .clickEffect({ level: ClickEffectLevel.LIGHT, scale: 0.96 })
              .onClick(() => {
                ArtVennHaptics.trigger('selection_tick');
                this.onSecondaryAction();
              })
          }
        }
        .padding({ top: 4 })
      }
    }
    .width('100%')
    .padding({ left: 28, right: 28, top: 36, bottom: 36 })
    .borderRadius(HDS_CARD_RADIUS_VP)
    .backgroundColor(this.palette.raised)
    .shadow(this.isDark ? undefined : ShadowStyle.OUTER_DEFAULT_XS)
    .alignItems(HorizontalAlign.Center)
  }
}

export function hdsCardRadius(): number {
  return HDS_CARD_RADIUS_VP;
}

export function hdsCapsuleRadius(): number {
  return HARMONY_RADII.capsuleVp;
}
