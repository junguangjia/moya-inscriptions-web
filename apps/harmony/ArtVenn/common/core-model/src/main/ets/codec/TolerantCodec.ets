/**
 * HD5 (D24) tolerant JSON decoding helpers.
 * - Unknown properties are silently ignored.
 * - Explicit null for optional fields is treated as absent (undefined).
 * - Unfamiliar enum values map to an explicit fallback/unknown value.
 * - Decode failures never echo raw response payloads or credentials.
 */
export type JsonRecord = Record<string, Object | null | undefined>;

export type DecodeFailureCategory =
  | 'INVALID_JSON'
  | 'NOT_AN_OBJECT'
  | 'MISSING_REQUIRED_FIELD'
  | 'WRONG_FIELD_TYPE';

export interface DecodeResult<T> {
  readonly ok: boolean;
  readonly value: T | undefined;
  readonly failureCategory: DecodeFailureCategory | undefined;
  readonly fieldName: string | undefined;
}

export interface ApiErrorEnvelope {
  readonly code: string;
  readonly message: string;
  readonly requestId: string | undefined;
}

export function decodeOk<T>(value: T): DecodeResult<T> {
  return {
    ok: true,
    value,
    failureCategory: undefined,
    fieldName: undefined
  };
}

export function decodeFail<T>(
  failureCategory: DecodeFailureCategory,
  fieldName?: string
): DecodeResult<T> {
  return {
    ok: false,
    value: undefined,
    failureCategory,
    fieldName
  };
}

export function parseJsonRecord(rawJson: string): DecodeResult<JsonRecord> {
  let parsed: Object | null = null;
  try {
    parsed = JSON.parse(rawJson) as Object | null;
  } catch {
    return decodeFail<JsonRecord>('INVALID_JSON');
  }
  if (parsed === null || typeof parsed !== 'object' || Array.isArray(parsed)) {
    return decodeFail<JsonRecord>('NOT_AN_OBJECT');
  }
  return decodeOk<JsonRecord>(parsed as JsonRecord);
}

export function readOptionalString(record: JsonRecord, key: string): string | undefined {
  const raw = record[key];
  if (raw === undefined || raw === null) {
    return undefined;
  }
  return typeof raw === 'string' ? raw : undefined;
}

export function readRequiredString(record: JsonRecord, key: string): DecodeResult<string> {
  const raw = record[key];
  if (raw === undefined || raw === null) {
    return decodeFail<string>('MISSING_REQUIRED_FIELD', key);
  }
  if (typeof raw !== 'string') {
    return decodeFail<string>('WRONG_FIELD_TYPE', key);
  }
  return decodeOk<string>(raw);
}

export function readOptionalNumber(record: JsonRecord, key: string): number | undefined {
  const raw = record[key];
  if (raw === undefined || raw === null) {
    return undefined;
  }
  if (typeof raw === 'number' && Number.isFinite(raw)) {
    return raw;
  }
  return undefined;
}

export function readOptionalBoolean(record: JsonRecord, key: string): boolean | undefined {
  const raw = record[key];
  if (raw === undefined || raw === null) {
    return undefined;
  }
  return typeof raw === 'boolean' ? raw : undefined;
}

export function readEnumWithUnknown<T extends string>(
  record: JsonRecord,
  key: string,
  allowed: ReadonlyArray<T>,
  unknownFallback: T
): T {
  const raw = readOptionalString(record, key);
  if (raw === undefined) {
    return unknownFallback;
  }
  for (let i = 0; i < allowed.length; i++) {
    if (allowed[i] === raw) {
      return allowed[i];
    }
  }
  return unknownFallback;
}

export function parseApiErrorEnvelope(rawJson: string): DecodeResult<ApiErrorEnvelope> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<ApiErrorEnvelope>(root.failureCategory ?? 'INVALID_JSON');
  }
  const nestedError = root.value['error'];
  let source: JsonRecord = root.value;
  if (nestedError !== undefined && nestedError !== null && typeof nestedError === 'object' && !Array.isArray(nestedError)) {
    source = nestedError as JsonRecord;
  }
  const code = readOptionalString(source, 'code') ?? readOptionalString(root.value, 'code') ?? 'UNKNOWN_ERROR';
  const message = readOptionalString(source, 'message') ?? readOptionalString(root.value, 'message') ?? '';
  const requestId = readOptionalString(source, 'requestId') ?? readOptionalString(root.value, 'requestId');
  return decodeOk<ApiErrorEnvelope>({ code, message, requestId });
}
