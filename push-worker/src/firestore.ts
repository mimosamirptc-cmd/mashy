// BP: Firestore REST reads — the ONLY source of truth for who
// created/accepted/sent what. The client supplies ids only; names,
// district, range and status all come from these documents, read
// with the service account (Cloud Datastore Viewer: read-only, so
// this Worker physically cannot write to Firestore).
import { CONFIG } from "./config";

export type FirestoreValue = string | number | boolean | string[] | null;

/** One document flattened to plain values; null = does not exist. */
export type FirestoreDoc = Record<string, FirestoreValue> | null;

function flattenValue(value: Record<string, unknown>): FirestoreValue {
  if (typeof value.stringValue === "string") return value.stringValue;
  if (typeof value.integerValue === "string") return Number(value.integerValue);
  if (typeof value.doubleValue === "number") return value.doubleValue;
  if (typeof value.booleanValue === "boolean") return value.booleanValue;
  if (typeof value.timestampValue === "string") {
    const ms = Date.parse(value.timestampValue);
    return Number.isNaN(ms) ? null : ms;
  }
  if ("nullValue" in value) return null;
  const array = value.arrayValue as
    | { values?: Array<Record<string, unknown>> }
    | undefined;
  if (array && Array.isArray(array.values)) {
    // String arrays only (directChats.participantUids). Any
    // non-string element poisons the whole array to null so a
    // forged/mixed value can never pass participant checks.
    const strings: string[] = [];
    for (const item of array.values) {
      if (typeof item.stringValue !== "string") return null;
      strings.push(item.stringValue);
    }
    return strings;
  }
  // Maps (e.g. profile stats) are never needed here.
  return null;
}

/**
 * GET one document by path ("walkRequests/abc",
 * "profiles/uid/private/token"). Returns null on 404; throws on
 * any other failure so the caller fails closed instead of
 * guessing. Every segment is URL-encoded: ids/uids read back out
 * of Firestore documents are data, and a value like "../.." must
 * never be able to walk the REST path to a different document.
 */
export async function getDocument(
  path: string,
  accessToken: string,
  fetchFn: typeof fetch = fetch,
): Promise<FirestoreDoc> {
  const encodedPath = path.split("/").map(encodeURIComponent).join("/");
  const url =
    `https://firestore.googleapis.com/v1/projects/${CONFIG.projectId}` +
    `/databases/(default)/documents/${encodedPath}`;
  const response = await fetchFn(url, {
    headers: { authorization: `Bearer ${accessToken}` },
  });
  if (response.status === 404) return null;
  if (!response.ok) {
    throw new Error(`Firestore read ${path} failed: HTTP ${response.status}`);
  }
  const body = (await response.json()) as {
    fields?: Record<string, Record<string, unknown>>;
  };
  const doc: Record<string, FirestoreValue> = {};
  for (const [name, value] of Object.entries(body.fields ?? {})) {
    doc[name] = flattenValue(value);
  }
  return doc;
}

export function stringField(doc: Record<string, FirestoreValue>, name: string): string {
  const value = doc[name];
  return typeof value === "string" ? value : "";
}

export function stringArrayField(
  doc: Record<string, FirestoreValue>,
  name: string,
): string[] {
  const value = doc[name];
  return Array.isArray(value) ? value : [];
}

/** Boolean field, or null when absent/not a boolean (caller picks the default). */
export function booleanField(
  doc: Record<string, FirestoreValue>,
  name: string,
): boolean | null {
  const value = doc[name];
  return typeof value === "boolean" ? value : null;
}

export function numberField(
  doc: Record<string, FirestoreValue>,
  name: string,
): number | null {
  const value = doc[name];
  return typeof value === "number" ? value : null;
}

/**
 * First name only, derived server-side from the profile document
 * (profiles/{uid}.name). Falls back to the name stored on the
 * request/message document itself — still server-read, never
 * client-supplied in the /notify call. Empty when both are blank;
 * the Android side then shows its generic "walking buddy" label
 * instead of an invented name.
 */
export async function firstNameOf(
  uid: string,
  fallbackFullName: string,
  accessToken: string,
  fetchFn: typeof fetch = fetch,
): Promise<string> {
  let fullName = "";
  try {
    const profile = await getDocument(`profiles/${uid}`, accessToken, fetchFn);
    if (profile) fullName = stringField(profile, "name");
  } catch {
    // A failed profile read must not kill the notification; the
    // document fallback below is still server-side truth.
    fullName = "";
  }
  if (!fullName.trim()) fullName = fallbackFullName;
  const first = fullName.trim().split(/\s+/)[0] ?? "";
  // Strip control characters: the name lands in a notification
  // body, where embedded newlines/control codes could fake
  // extra lines. Cap at 40 code points.
  return [...first.replace(/[\u0000-\u001f\u007f]/g, "")].slice(0, 40).join("");
}

/** District for the Walk Now payload: control-stripped, capped. */
export function districtOf(doc: Record<string, FirestoreValue>): string {
  const raw = stringField(doc, "district");
  return [...raw.replace(/[\u0000-\u001f\u007f]/g, "").trim()].slice(0, 60).join("");
}
