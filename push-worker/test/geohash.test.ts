// BP: cell-coverage parity with the Kotlin GeoHash. Every literal
// below is asserted identically in
// app/src/test/java/com/mashy/walkers/data/GeoHashTest.kt
// (cellsCoveringRadiusParityVectors) — if either implementation
// drifts, one of the two suites goes red.
import { describe, expect, it } from "vitest";
import { approxDistanceKm, cellsCoveringRadius, decode, encode } from "../src/geohash";

describe("geohash parity with Kotlin", () => {
  it("known vector (57.64911, 10.40744) -> u4pruy", () => {
    expect(encode(57.64911, 10.40744, 6)).toBe("u4pruy");
    const cell = decode("u4pruy");
    expect(57.64911).toBeGreaterThanOrEqual(cell.minLat);
    expect(57.64911).toBeLessThanOrEqual(cell.maxLat);
  });

  it("Dokki (30.038, 31.211) -> stq4yh with exact covering cells", () => {
    expect(encode(30.038, 31.211, 6)).toBe("stq4yh");
    expect(cellsCoveringRadius("stq4yh", 1)).toEqual(["stq4y", "stq4v"]);
    expect(cellsCoveringRadius("stq4yh", 3)).toEqual([
      "stq4y",
      "stq4v",
      "stq5n",
      "stq5j",
      "stq4w",
      "stq4t",
    ]);
    expect(cellsCoveringRadius("stq4yh", 5)).toEqual([
      "stq4y",
      "stq4v",
      "stq5n",
      "stq5j",
      "stq4w",
      "stq4t",
      "stq4z",
      "stq5p",
      "stq4x",
      "stq4u",
    ]);
  });

  it("Haram (29.979, 31.134) -> stq4s3 with exact covering cells", () => {
    expect(encode(29.979, 31.134, 6)).toBe("stq4s3");
    expect(cellsCoveringRadius("stq4s3", 3)).toEqual([
      "stq4s",
      "stq4k",
      "stq4e",
      "stq47",
      "stq4t",
      "stq4m",
    ]);
    expect(cellsCoveringRadius("stq4s3", 5)).toEqual([
      "stq4s",
      "stq4k",
      "stq4e",
      "stq47",
      "stq4t",
      "stq4m",
      "stq4u",
      "stq4g",
      "stq4v",
    ]);
  });

  it("antimeridian cells wrap (0, 179.999) -> xbpbpb", () => {
    expect(encode(0, 179.999, 6)).toBe("xbpbpb");
    expect(cellsCoveringRadius("xbpbpb", 5)).toEqual([
      "xbpbp",
      "rzzzz",
      "80000",
      "2pbpb",
      "xbpbn",
      "rzzzy",
      "xbpbr",
      "80002",
    ]);
  });

  it("approx distance is centre-to-centre", () => {
    expect(approxDistanceKm("stq4yh", "stq4yh")).toBe(0);
    const distance = approxDistanceKm(
      encode(30.038, 31.211, 6),
      encode(30.062, 31.249, 6),
    );
    expect(distance).toBeGreaterThan(3.5);
    expect(distance).toBeLessThan(6.0);
  });
});
