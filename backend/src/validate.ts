import { ApiError } from './errors.ts';

export type Json = Record<string, unknown>;

export const DEVICE_ID = /^[0-9a-f]{64}$/;

const bad = (message: string) => new ApiError('BAD_REQUEST', message);

export function object(value: unknown, name = 'body'): Json {
  if (typeof value !== 'object' || value === null || Array.isArray(value)) throw bad(`${name} must be an object`);
  return value as Json;
}

export function string(source: Json, key: string, max: number, pattern?: RegExp): string {
  const value = source[key];
  if (typeof value !== 'string' || value.length === 0 || value.length > max) {
    throw bad(`${key} must be a string of 1-${max} characters`);
  }
  if (pattern && !pattern.test(value)) throw bad(`${key} has an invalid format`);
  return value;
}

/** User-visible label: control and bidi-override characters are removed so names cannot spoof the UI. */
export function label(source: Json, key: string, max: number, fallback: string): string {
  const value = source[key];
  if (value === undefined || value === null) return fallback;
  if (typeof value !== 'string') throw bad(`${key} must be a string`);
  const clean = value.replace(/[\p{Cc}\p{Cf}\p{Zl}\p{Zp}]/gu, '').trim().slice(0, max);
  return clean || fallback;
}

export function integer(source: Json, key: string, min: number, max: number, fallback?: number): number {
  const value = source[key];
  if (value === undefined && fallback !== undefined) return fallback;
  if (typeof value !== 'number' || !Number.isSafeInteger(value) || value < min || value > max) {
    throw bad(`${key} must be an integer between ${min} and ${max}`);
  }
  return value;
}

export function oneOf<T extends string>(source: Json, key: string, values: readonly T[], fallback?: T): T {
  const value = source[key];
  if (value === undefined && fallback !== undefined) return fallback;
  if (!values.includes(value as T)) throw bad(`${key} must be one of ${values.join(', ')}`);
  return value as T;
}

export function boolean(source: Json, key: string, fallback: boolean): boolean {
  const value = source[key];
  if (value === undefined) return fallback;
  if (typeof value !== 'boolean') throw bad(`${key} must be true or false`);
  return value;
}

export function stringList(source: Json, key: string, maxItems: number, pattern: RegExp): string[] {
  const value = source[key];
  if (value === undefined) return [];
  if (!Array.isArray(value) || value.length > maxItems || !value.every((v) => typeof v === 'string' && pattern.test(v))) {
    throw bad(`${key} must be a list of at most ${maxItems} identifiers`);
  }
  return [...new Set(value as string[])];
}
