# Equipment list, format version 1

Telescopes, cameras, smart telescopes, and reducers and Barlows the app's equipment picker offers, with the numbers that
set a field of view (ADR 0009). Choosing an entry fills in the setup form; the user can still edit
every field, and anything missing is typed in by hand.

```
https://storage.googleapis.com/astroplanner-sky-images/equipment/v1/equipment.json
```

Served with `Cache-Control: public, max-age=86400`. The app also bundles a copy, so the picker
works offline and before the first download. A format installed apps couldn't read gets a new path;
additions within v1 are new optional fields, which apps ignore.

## File

```json
{
  "version": 1,
  "released": "2026-12-26",
  "telescopes": [
    {"id":"celestron-c8","brand":"Celestron","model":"C8","aliases":["8\" SCT","NexStar 8SE"],"focalLengthMm":2032,"apertureMm":203.2,"design":"sct"}
  ],
  "cameras": [
    {"id":"zwo-asi2600mc","brand":"ZWO","model":"ASI2600MC","aliases":["ASI2600MC Pro"],"sensor":"IMX571","color":true,"pixelSizeUm":3.76,"widthPx":6248,"heightPx":4176}
  ],
  "smartTelescopes": [
    {"id":"zwo-seestar-s50","brand":"ZWO","model":"Seestar S50","focalLengthMm":250,"apertureMm":50,"sensor":"IMX462","pixelSizeUm":2.9,"widthPx":1920,"heightPx":1080}
  ],
  "reducers": [
    {"id":"celestron-reducer-corrector-f6-3","brand":"Celestron","model":"Reducer/Corrector f/6.3","aliases":["f/6.3 reducer"],"factor":0.63,"type":"reducer","fits":["celestron-c8"]}
  ]
}
```

- `released`: the date of this release. The app can keep the copy with the later date.
- Entries are sorted by brand, then model, one per line, so a change reviews as a line diff.
- Ids are unique within each list and stable across releases: a renamed model keeps its id.

## Entries

Every entry has:

| Field | Type | Meaning |
|---|---|---|
| `id` | string | Lowercase letters, digits and hyphens, from brand and model. |
| `brand` | string | The maker (`Sky-Watcher`, `William Optics`). |
| `model` | string | Short model name without the brand (`Esprit 100ED`, `RedCat 61`). The app shows `brand model`. |
| `aliases` | string[]? | Other names search should match: older or regional names, bundles sold with this tube or camera (`NexStar 8SE`), variants with the same optics or sensor (`ASI2600MC Air`). |

Telescopes:

| Field | Type | Meaning |
|---|---|---|
| `focalLengthMm` | number | Native focal length, with no reducer or flattener. |
| `apertureMm` | number? | Clear aperture. |
| `design` | string | `refractor`, `newtonian`, `sct`, `rasa`, `ritchey-chretien`, `cassegrain`, `maksutov`, `maksutov-newtonian`, `hac` or `astrograph`. An app shows a design it doesn't know as is. |

Cameras:

| Field | Type | Meaning |
|---|---|---|
| `sensor` | string | Sensor model (`IMX571`). Cameras with the same sensor share their numbers. |
| `color` | boolean | One-shot colour (true) or mono. |
| `pixelSizeUm` | number | Pixel pitch in micrometres. |
| `widthPx`, `heightPx` | integer | Active array, landscape. |

Smart telescopes (fixed optics and camera) have the telescope fields `focalLengthMm` and
`apertureMm` and the camera fields `sensor`, `pixelSizeUm`, `widthPx` and `heightPx`. The array is
the image the telescope delivers.

Reducers and Barlows (`reducers`, optional; added 2026-12-28, so apps from before then ignore it):

| Field | Type | Meaning |
|---|---|---|
| `factor` | number | What the focal length is multiplied by: below 1 for a reducer (0.63), above 1 for a Barlow or extender (2.5). The nominal factor the maker publishes, usually in the product name; the real one depends on spacing. |
| `type` | string | `reducer` or `barlow` (Barlows, Powermates, focal extenders). An app shows a type it doesn't know as is. |
| `fits` | string[]? | Ids from `telescopes` the part is made for: a dedicated reducer. Absent for a part that works with most telescopes. The app lists parts that fit the chosen telescope first. |

Flatteners that leave the focal length unchanged (factor 1) are not listed: they don't change the
field of view.
