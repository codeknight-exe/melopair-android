# Third-Party Software Notices and Licenses

MeloPair Android incorporates components and architectural patterns from the following open-source projects:

---

## 1. Echo Music (`EchoMusicApp/Echo-Music`)

* **Repository:** [https://github.com/EchoMusicApp/Echo-Music](https://github.com/EchoMusicApp/Echo-Music)
* **License:** GNU General Public License v3.0 (GPL-3.0)
* **Copyright:** © 2024–2026 Echo Music App Contributors

### Ported Components & Architectures:
1. **InnerTube & Stream Extraction Layer:**
   - Multi-client parsing hierarchy (`WEB_REMIX`, `VISIONOS`, `ANDROID_VR`, `ANDROID`, `IOS`).
   - Dynamic `visitorData` extraction and automated cookie preservation across session boundaries.
   - Song-only search query filter parameters (`EgWKAQIIAWoKEAkQBRAKEAMQBA%3D%3D`).
   - Autocomplete search suggestions (`/music/get_search_suggestions`).
   - Auto-radio infinite queue recommendation engine (`RDAMVM<videoId>` next endpoint).
   - Deep catalog browsing for albums, artists, playlists, and country charts.
   - Precise URL expiration eviction (`expire=` epoch timestamp).
2. **Audio Caching & Offline Download Framework:**
   - Media3 `SimpleCache` + `LeastRecentlyUsedCacheEvictor` + `CacheDataSource.Factory` architecture.
   - Offline audio file storage and ledger management for network-independent playback.
3. **SponsorBlock Integration:**
   - REST API queries to `https://sponsor.ajay.app/api/skipSegments` for identifying and automatically skipping non-music spoken intros, music video skits, and extended outros.

---

## 2. NewPipe Extractor (`TeamNewPipe/NewPipeExtractor`)

* **Repository:** [https://github.com/TeamNewPipe/NewPipeExtractor](https://github.com/TeamNewPipe/NewPipeExtractor)
* **License:** GNU General Public License v3.0 (GPL-3.0)
* **Copyright:** © 2018–2026 NewPipe Contributors

### Pattern Contributions:
- Streaming format classification (MIME type verification, adaptive audio stream selection for Opus itag 251/249 and AAC itag 140/139).
- Signature cipher query extraction and parameter handling.

---

### GNU GENERAL PUBLIC LICENSE Version 3, 29 June 2007

Copyright (C) 2007 Free Software Foundation, Inc. <https://fsf.org/>
Everyone is permitted to copy and distribute verbatim copies
of this license document, but changing it is not allowed.

This program is free software: you can redistribute it and/or modify
it under the terms of the GNU General Public License as published by
the Free Software Foundation, either version 3 of the License, or
(at your option) any later version.

This program is distributed in the hope that it will be useful,
but WITHOUT ANY WARRANTY; without even the implied warranty of
MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
GNU General Public License for more details.

You should have received a copy of the GNU General Public License
along with this program.  If not, see <https://www.gnu.org/licenses/>.
