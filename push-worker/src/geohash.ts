// BP: exact TypeScript port of the Android GeoHash util
// (app/src/main/java/com/mashy/walkers/data/GeoHash.kt) — encode,
// decode, neighbours, cellsCoveringRadius, approxDistanceKm.
// The unit vectors in test/geohash.test.ts are the SAME literals
// asserted in GeoHashTest.kt, so the Worker can never fan a Walk
// Now push out to a different set of wn_<gh5> topics than the app
// would query. Privacy: a geohash5 cell is ~4-5 km; nothing finer
// than the request's own geohash6 (already stored on the public
// request doc) ever leaves this file.

const BASE32 = "0123456789bcdefghjkmnpqrstuvwxyz";
const EARTH_RADIUS_KM = 6371.0088;

export interface Cell {
  hash: string;
  centreLat: number;
  centreLng: number;
  minLat: number;
  maxLat: number;
  minLng: number;
  maxLng: number;
}

export function isValidGeohash(hash: string): boolean {
  return hash.length > 0 && [...hash].every((c) => BASE32.includes(c));
}

export function encode(latitude: number, longitude: number, precision = 6): string {
  if (precision < 1 || precision > 12) throw new Error("precision must be 1..12");
  const lat = Math.max(-90, Math.min(90, latitude));
  let lng = longitude;
  while (lng > 180) lng -= 360;
  while (lng < -180) lng += 360;
  const latRange: [number, number] = [-90, 90];
  const lngRange: [number, number] = [-180, 180];
  let out = "";
  let bits = 0;
  let bitsCount = 0;
  let evenBit = true; // longitude first, per the geohash spec
  while (out.length < precision) {
    if (evenBit) {
      const mid = (lngRange[0] + lngRange[1]) / 2;
      if (lng >= mid) {
        bits = (bits << 1) | 1;
        lngRange[0] = mid;
      } else {
        bits = bits << 1;
        lngRange[1] = mid;
      }
    } else {
      const mid = (latRange[0] + latRange[1]) / 2;
      if (lat >= mid) {
        bits = (bits << 1) | 1;
        latRange[0] = mid;
      } else {
        bits = bits << 1;
        latRange[1] = mid;
      }
    }
    evenBit = !evenBit;
    bitsCount++;
    if (bitsCount === 5) {
      out += BASE32[bits];
      bits = 0;
      bitsCount = 0;
    }
  }
  return out;
}

export function decode(hash: string): Cell {
  if (!isValidGeohash(hash)) throw new Error(`not a geohash: ${hash}`);
  const latRange: [number, number] = [-90, 90];
  const lngRange: [number, number] = [-180, 180];
  let evenBit = true;
  for (const ch of hash) {
    const value = BASE32.indexOf(ch);
    for (const mask of [16, 8, 4, 2, 1]) {
      if (evenBit) {
        const mid = (lngRange[0] + lngRange[1]) / 2;
        if (value & mask) lngRange[0] = mid;
        else lngRange[1] = mid;
      } else {
        const mid = (latRange[0] + latRange[1]) / 2;
        if (value & mask) latRange[0] = mid;
        else latRange[1] = mid;
      }
      evenBit = !evenBit;
    }
  }
  return {
    hash,
    centreLat: (latRange[0] + latRange[1]) / 2,
    centreLng: (lngRange[0] + lngRange[1]) / 2,
    minLat: latRange[0],
    maxLat: latRange[1],
    minLng: lngRange[0],
    maxLng: lngRange[1],
  };
}

function wrapLng(lng: number): number {
  let wrapped = lng;
  while (wrapped > 180) wrapped -= 360;
  while (wrapped < -180) wrapped += 360;
  return wrapped;
}

function haversineKm(lat1: number, lng1: number, lat2: number, lng2: number): number {
  const dLat = ((lat2 - lat1) * Math.PI) / 180;
  const dLng = (wrapLng(lng2 - lng1) * Math.PI) / 180;
  const a =
    Math.sin(dLat / 2) * Math.sin(dLat / 2) +
    Math.cos((lat1 * Math.PI) / 180) *
      Math.cos((lat2 * Math.PI) / 180) *
      Math.sin(dLng / 2) *
      Math.sin(dLng / 2);
  return 2 * EARTH_RADIUS_KM * Math.asin(Math.min(1, Math.sqrt(a)));
}

function nearestDistanceKm(lat: number, lng: number, cell: Cell): number {
  const nearestLng =
    lng >= cell.minLng && lng <= cell.maxLng
      ? lng
      : Math.abs(wrapLng(lng - cell.minLng)) < Math.abs(wrapLng(lng - cell.maxLng))
        ? cell.minLng
        : cell.maxLng;
  const nearestLat = Math.max(cell.minLat, Math.min(cell.maxLat, lat));
  return haversineKm(lat, lng, nearestLat, nearestLng);
}

/**
 * Geohash5 cells that could contain a walker whose cell centre is
 * within [radiusKm] of [centreHash]'s centre — identical rule to
 * Kotlin: a cell is included when the closest point of its
 * rectangle is within the radius; sorted nearest-first. For Walk
 * Now this is the wn_<gh5> topic fan-out; the receiving phone then
 * drops the push if its own cell centre is outside rangeKm, so an
 * over-inclusive cell here never becomes a wrong notification.
 */
export function cellsCoveringRadius(centreHash: string, radiusKm: number): string[] {
  const centre = decode(centreHash);
  const base = decode(centreHash.slice(0, 5));
  const cellHeightKm = haversineKm(base.minLat, base.centreLng, base.maxLat, base.centreLng);
  const cellWidthKm = haversineKm(base.centreLat, base.minLng, base.centreLat, base.maxLng);
  const latRings = Math.trunc(radiusKm / Math.max(cellHeightKm, 0.1)) + 1;
  const lngRings = Math.trunc(radiusKm / Math.max(cellWidthKm, 0.1)) + 1;
  const candidates = new Map<string, number>();
  for (let dLat = -latRings; dLat <= latRings; dLat++) {
    for (let dLng = -lngRings; dLng <= lngRings; dLng++) {
      const lat = Math.max(
        -89.999999,
        Math.min(89.999999, base.centreLat + dLat * (base.maxLat - base.minLat)),
      );
      const lng = wrapLng(base.centreLng + dLng * (base.maxLng - base.minLng));
      const hash5 = encode(lat, lng, 5);
      if (candidates.has(hash5)) continue;
      const nearest = nearestDistanceKm(centre.centreLat, centre.centreLng, decode(hash5));
      if (nearest <= radiusKm + 1e-9) candidates.set(hash5, nearest);
    }
  }
  return [...candidates.entries()].sort((a, b) => a[1] - b[1]).map(([hash]) => hash);
}

export function approxDistanceKm(hashA: string, hashB: string): number {
  const a = decode(hashA);
  const b = decode(hashB);
  return haversineKm(a.centreLat, a.centreLng, b.centreLat, b.centreLng);
}
