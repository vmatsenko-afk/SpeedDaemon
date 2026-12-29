# Map data and format

Road data © [OpenStreetMap contributors](https://www.openstreetmap.org/copyright), available under the [Open Data Commons Open Database License 1.0](https://opendatacommons.org/licenses/odbl/1-0/). The included and generated road databases are derivative databases provided under ODbL 1.0. The full adapted database for the bundled map is provided as an unencrypted file in `app/src/main/assets/Utah.swr`.

The extracts come from [Geofabrik](https://download.geofabrik.de/north-america/us/). The included Utah source timestamp is 2026-12-28T21:21:02Z. The app uses the public files without contributor names and identifiers. [Geofabrik describes the extracts and published index here](https://download.geofabrik.de/technical.html).

## Creating the road index

- The in-app converter reads sorted OSM PBF data. Node coordinates go into a temporary, disk-backed lookup table. The reader resolves way references and groups line segments into small cells. The desktop tool performs the same transformation with pyosmium.
- The converter looks for a numeric speed limit or a direction-specific limit on a motor road. An explicit MPH suffix means miles per hour. Plain numbers are interpreted as km/h according to the [OSM tagging convention](https://wiki.openstreetmap.org/wiki/Speed_limits). Numeric limits are converted to whole MPH.
- Unsupported conditional, variable, lane-specific or school-zone tags are treated as unknown where identified. Untagged roads near tagged roads stay in the index as competing candidates. A missing value never becomes a default based on road classification.
- The matcher considers the distance from a fix to each nearby line segment, direction of travel, one-way restrictions and accuracy. It withholds the limit if two plausible roads with different limits are too close in score. A fresh GPS fix with better than or equal to 25 m reported accuracy is needed for a sign. After four seconds without a valid fix the app clears the driving readout.
- A signed-in service, routing engine or license key is unnecessary. The state download URLs and size estimates are in `UnitedStates.kt`. For conversion details see `OsmReader.kt`, `RoadWriter.kt` and `tools/roads.py`.

## SDR1 file layout

The .swr format uses little-endian integers. The first 240 bytes hold the SDR1 signature, YYYYMMDD date, number of cells, 32-byte ASCII name and 196-byte UTF-8 attribution field. The sorted directory contains three 32-bit values per cell. They are the key, absolute payload offset and compressed length. Each payload is a zlib stream.

Cell coordinates use hundredths of a degree at a segment’s midpoint. The key is `(latitudeCell + 9000) * 36000 + longitudeCell + 18000`. Each decompressed record occupies ten bytes. Four signed 16-bit integers give start and end latitude and longitude in microdegrees relative to the cell origin. Two unsigned bytes give the forward and backward speed in MPH, where 0 is unknown and 255 excludes a travel direction.
