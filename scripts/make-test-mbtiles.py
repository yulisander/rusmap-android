#!/usr/bin/env python3
"""Writes a small synthetic raster MBTiles package for the device smoke test (standard library only).

The tiles are generated, not downloaded: coloured squares with a dark border around Seoul City Hall for zoom levels
11-16 (tiles use the TMS row scheme required by the MBTiles specification). Usage:
    scripts/make-test-mbtiles.py OUTPUT.mbtiles
"""
import math
import sqlite3
import struct
import sys
import zlib

NAME = "Синтетический тестовый пакет RusMap"
ATTRIBUTION = "Синтетические тестовые тайлы RusMap (не карта)"
CENTER_LAT, CENTER_LON = 37.5663, 126.9779
ZOOMS = range(11, 17)
RADIUS = 4  # tiles around the centre in each direction
COLOURS = [(0xE5, 0x73, 0x73), (0x81, 0xC7, 0x84), (0x64, 0xB5, 0xF6), (0xFF, 0xD5, 0x4F), (0xBA, 0x68, 0xC8), (0x4D, 0xB6, 0xAC)]


def png(width, height, pixel):
    """A minimal RGB PNG: IHDR, one zlib-compressed IDAT (filter 0 rows), IEND."""
    rows = b"".join(b"\x00" + b"".join(bytes(pixel(x, y)) for x in range(width)) for y in range(height))

    def chunk(kind, data):
        return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data) & 0xFFFFFFFF)

    return b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0)) + \
        chunk(b"IDAT", zlib.compress(rows, 9)) + chunk(b"IEND", b"")


def tile_xy(lat, lon, z):
    n = 2 ** z
    x = int((lon + 180.0) / 360.0 * n)
    y = int((1.0 - math.asinh(math.tan(math.radians(lat))) / math.pi) / 2.0 * n)
    return x, y


def tile(colour, checker):
    dark = (0x33, 0x33, 0x33)

    def pixel(x, y):
        if x < 4 or y < 4 or x > 251 or y > 251:
            return dark
        light = tuple(min(255, c + 40) for c in colour)
        return light if ((x // 64 + y // 64 + checker) % 2) else colour

    return png(256, 256, pixel)


def main(path):
    db = sqlite3.connect(path)
    db.executescript(
        "DROP TABLE IF EXISTS metadata; DROP TABLE IF EXISTS tiles;"
        "CREATE TABLE metadata (name TEXT, value TEXT);"
        "CREATE TABLE tiles (zoom_level INTEGER, tile_column INTEGER, tile_row INTEGER, tile_data BLOB);"
        "CREATE UNIQUE INDEX tile_index ON tiles (zoom_level, tile_column, tile_row);"
    )
    west = south = 180.0
    east = north = -180.0
    for z in ZOOMS:
        cx, cy = tile_xy(CENTER_LAT, CENTER_LON, z)
        data = [tile(COLOURS[z % len(COLOURS)], k) for k in (0, 1)]
        for x in range(cx - RADIUS, cx + RADIUS + 1):
            for y in range(cy - RADIUS, cy + RADIUS + 1):
                db.execute("INSERT INTO tiles VALUES (?, ?, ?, ?)", (z, x, (2 ** z - 1) - y, data[(x + y) % 2]))
        if z == min(ZOOMS):
            n = 2 ** z
            west = (cx - RADIUS) / n * 360.0 - 180.0
            east = (cx + RADIUS + 1) / n * 360.0 - 180.0
            north = math.degrees(math.atan(math.sinh(math.pi * (1 - 2 * (cy - RADIUS) / n))))
            south = math.degrees(math.atan(math.sinh(math.pi * (1 - 2 * (cy + RADIUS + 1) / n))))
    metadata = {
        "name": NAME,
        "format": "png",
        "type": "overlay",
        "version": "1",
        "minzoom": str(min(ZOOMS)),
        "maxzoom": str(max(ZOOMS)),
        "bounds": f"{west:.6f},{south:.6f},{east:.6f},{north:.6f}",
        "center": f"{CENTER_LON},{CENTER_LAT},{min(ZOOMS) + 1}",
        "attribution": ATTRIBUTION,
        "description": "Проверка офлайн-пакетов на эмуляторе",
    }
    db.executemany("INSERT INTO metadata VALUES (?, ?)", metadata.items())
    db.commit()
    db.close()
    print(f"{path}: {sum(1 for _ in ZOOMS)} zoom levels, bounds {metadata['bounds']}")


if __name__ == "__main__":
    if len(sys.argv) != 2:
        sys.exit(__doc__)
    main(sys.argv[1])
