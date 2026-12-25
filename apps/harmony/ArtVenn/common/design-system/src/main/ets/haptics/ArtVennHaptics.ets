export type ArtVennHapticCue =
  | 'selection_tick'
  | 'toggle_on'
  | 'rigid_send_or_stamp'
  | 'success'
  | 'error';

export interface HapticVibrationSpec {
  readonly cue: ArtVennHapticCue;
  readonly effectId: string;
  readonly fallbackDurationMs: number;
  readonly intensity: number;
}

export interface HapticFeedbackSink {
  emit(spec: HapticVibrationSpec): void;
}

export function resolveHapticSpec(cue: ArtVennHapticCue): HapticVibrationSpec {
  switch (cue) {
    case 'selection_tick':
      return {
        cue,
        effectId: 'haptic.clock.timer',
        fallbackDurationMs: 8,
        intensity: 35
      };
    case 'toggle_on':
      return {
        cue,
        effectId: 'haptic.effect.soft',
        fallbackDurationMs: 14,
        intensity: 55
      };
    case 'rigid_send_or_stamp':
      return {
        cue,
        effectId: 'haptic.effect.hard',
        fallbackDurationMs: 22,
        intensity: 85
      };
    case 'success':
      return {
        cue,
        effectId: 'haptic.effect.sharp',
        fallbackDurationMs: 18,
        intensity: 70
      };
    case 'error':
      return {
        cue,
        effectId: 'haptic.effect.hard',
        fallbackDurationMs: 32,
        intensity: 95
      };
  }
}

class NoOpHapticSink implements HapticFeedbackSink {
  emit(_spec: HapticVibrationSpec): void {
    // Intentionally silent until a platform vibrator sink is attached on UIAbility startup.
  }
}

export class ArtVennHaptics {
  private static sink: HapticFeedbackSink = new NoOpHapticSink();
  private static enabled: boolean = true;

  static attachSink(sink: HapticFeedbackSink): void {
    ArtVennHaptics.sink = sink;
  }

  static resetSink(): void {
    ArtVennHaptics.sink = new NoOpHapticSink();
  }

  static setEnabled(enabled: boolean): void {
    ArtVennHaptics.enabled = enabled;
  }

  static trigger(cue: ArtVennHapticCue): boolean {
    if (!ArtVennHaptics.enabled) {
      return false;
    }
    ArtVennHaptics.sink.emit(resolveHapticSpec(cue));
    return true;
  }
}
