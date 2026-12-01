# Offline Maps & Tile Policy (`docs/OFFLINE_MAPS.md`)

PulseMesh supports 100% offline tactical mapping via imported `.mbtiles` and `.pmtiles` archives (vector and raster) with zero dependence on public tile servers or proprietary imagery.

## 1. Why Bulk Downloading from Public Tile Servers Is Removed

- **OpenStreetMap Tile Usage Policy**: `tile.openstreetmap.org` is operated by volunteers for light interactive browsing. Bulk prefetching/scraping tiles for offline regions violates the [OSM Tile Usage Policy](https://operations.osmfoundation.org/policies/tiles/) and risks IP/app-wide blocks.
- **Esri ArcGIS World Imagery Terms**: `server.arcgisonline.com` requires an ArcGIS developer agreement and restricts offline caching and redistribution.

Accordingly, PulseMesh removes all hard-coded `tile.openstreetmap.org` bulk prefetch and ArcGIS imagery URLs. Online tile fetching and bulk region caching are disabled unless you supply your own `TileSource` URL template (e.g., a self-hosted tile server or licensed provider) and explicitly accept its terms.

## 2. Building Offline `.pmtiles` and `.mbtiles` Packs (Recommended)

All map data derived from OpenStreetMap is licensed under **ODbL** and MUST retain visible attribution (`© OpenStreetMap contributors (ODbL)`), which PulseMesh displays directly on the map overlay.

### Option A: Protomaps (`.pmtiles`, Single-File Vector Archive)
1. Download the `pmtiles` CLI from [protomaps/go-pmtiles](https://github.com/protomaps/go-pmtiles).
2. Extract your operational bounding box from a Protomaps daily build (or your own Planetiler build):
```bash
pmtiles extract https://build.protomaps.com/20260101.pmtiles region.pmtiles \
  --bbox=23.5,37.8,24.1,38.2 --maxzoom=15
```

### Option B: Planetiler (Fast JVM Generator from Geofabrik `.osm.pbf`)
```bash
java -Xmx4g -jar planetiler.jar --download --area=greece --output=greece.pmtiles
```

### Option C: Tilemaker (C++ Lightweight `.mbtiles` / `.pmtiles` Generator)
```bash
tilemaker --input region.osm.pbf --output region.mbtiles
```

## 3. Importing & Sharing Offline Packs Over the Mesh

1. Copy `region.pmtiles` or `region.mbtiles` to your Android device (USB, SD card, or static HTTPS mirror).
2. In PulseMesh **Map -> Offline Packs -> Import `.mbtiles` / `.pmtiles`**, select the file.
3. Share packs with nearby teammates over local Wi-Fi Direct / Auto-Hotspot portal or static HTTP hosting without touching the public internet.
