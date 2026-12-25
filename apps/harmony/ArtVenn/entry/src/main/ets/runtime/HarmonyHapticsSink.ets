import { vibrator } from '@kit.SensorServiceKit';
import { HapticFeedbackSink, HapticVibrationSpec } from '@artvenn/design-system';

/**
 * Platform linear-motor haptic sink backed by `@kit.SensorServiceKit`.
 * Gracefully swallows errors on emulators or devices without haptic motors.
 */
export class HarmonyVibratorSink implements HapticFeedbackSink {
  emit(spec: HapticVibrationSpec): void {
    try {
      vibrator.startVibration(
        {
          type: 'preset',
          effectId: spec.effectId,
          count: 1,
          intensity: spec.intensity
        },
        {
          id: 0,
          usage: 'touch'
        }
      ).catch(() => {
        // Fallback to brief timed pulse when preset effect is unavailable.
        try {
          vibrator.startVibration(
            {
              type: 'time',
              duration: spec.fallbackDurationMs
            },
            {
              id: 0,
              usage: 'touch'
            }
          ).catch(() => {});
        } catch {
          // Ignore on devices without vibration hardware.
        }
      });
    } catch {
      // Ignore on unsupported runtime environments.
    }
  }
}
