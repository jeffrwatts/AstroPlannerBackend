# Catalog format, version 2

The full catalog the app browses and searches (ADR 0005). It is published at:

```
https://storage.googleapis.com/astroplanner-sky-images/catalog/v2/catalog.json
```

The file is served with `Cache-Control: public, max-age=3600`. A future format that installed
apps couldn't read gets a new path (`v3`). Additions within v2 are new optional fields, which
apps ignore.

## File

```json
{
  "version": 2,
  "credits": [{ "source": "OpenNGC, by Mattia Verga", "url": "https://github.com/mattiaverga/OpenNGC", "licence": "CC BY-SA 4.0" }],
  "objects": [ … ]
}
```

`credits` lists every source the data comes from; the app shows them.

## Object

| Field | Type | Meaning |
|---|---|---|
| `id` | string | Stable lowercase id: the key of its best designation, by M, NGC, IC, Sh2, Abell, ACO, B, LDN, vdB, LBN, Arp, Mel, Cr, WR, C (`m42`, `ngc188`, `sh2-101`, `abell39`, `b72`). Never reused for another object. |
| `name` | string | The name to show: the curated name from `catalog/data/names.csv` if there is one, else the source's common name, else the usual designation (M before NGC; a Caldwell number last). |
| `designations` | string[] | Catalog designations in the usual written form, best first: `M 42`, `C 9`, `NGC 1976`, `IC 434`, `Sh2-281`, `Abell 39`, `ACO 1656`, `B 33`, `LDN 1235`, `vdB 141`, `LBN 974`, `Arp 244`, `Mel 25`, `Cr 399`, `WR 134`, `UGC 454`, `PGC 2557`. |
| `aliases` | string[] | Other common names, besides `name`, including the generated name when `names.csv` replaced it. Optional (absent = none). |
| `catalogs` | string[] | Any of `messier`, `caldwell`, `sharpless`, `abell`, `barnard`, `ldn`, `vdb`, `arp`, for filtering. |
| `raHours`, `decDegrees` | number | J2000 position. |
| `type` | string | `galaxy`, `nebula`, `cluster`, `star` or `other`. |
| `subType` | string | Finer classification for display, e.g. `Emission Nebula`, `Barred Spiral Galaxy`. |
| `sizeArcmin` | object | `{ "major": 50.0, "minor": 30.0 }`; `minor` is absent for round objects. Optional: absent where no source gives a size. |
| `frameArcmin` | integer | The square field, in whole arcminutes, of the object's thumbnail and hero image (`specs/sky-images.md`): 1.2 × the major axis plus a margin of 0.55 × the axis (at most 15′), rounded up, kept within 3–300; without a size, 60 for dark nebulae and clusters of galaxies, 15 for stars and asterisms, 30 otherwise. A row in `catalog/data/frames.csv` sets it instead, where the interesting field is much larger than the object (NGC 5367 and its globule CG 12). Added within v2, so older readers ignore it. |

There is no constellation field: the app computes it from the position.

The catalog holds single objects, plus a few **groups** from `catalog/data/groups.csv` (ADR 0005,
amended): well-known targets that frame several objects in one shot, such as the Leo Triplet. A
group has:
- an id that is not a designation (`leotriplet`, `ic59ic63`);
- no `designations`, no `catalogs` and no `sizeArcmin`;
- its members' designations among its `aliases`;
- its own centre and `frameArcmin`.

Any other shot framing several objects is a framing: the user's own centre, rotation and frame, a
separate feature.

## Matching names

Search matches the typed text against `name`, `aliases` and `designations` after reducing both to
a key:
- lower case, with spaces removed;
- spelled-out catalogs shortened: `messier`→`m`, `caldwell`→`c`, `sharpless`→`sh2-`,
  `barnard`→`b`, `lynds`→`ldn`, `vandenbergh`→`vdb`, `melotte`→`mel`, `collinder`→`cr`
  (only when followed by a number);
- any of `sh2`, `sh-2`, `sh2-` and `sh 2-` written `sh2-`;
- leading zeros after the prefix removed.

So `Messier 42`, `m42` and `M 042` meet, as do `Caldwell 9` and `C9`, and `SH 2-155` and
`Sharpless 155`. Each designation key belongs to one object only. The rules are
`Designations.key` in `:resolver`.
