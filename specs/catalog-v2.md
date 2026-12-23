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
| `id` | string | Stable lowercase id. An AstroPlanner Pick keeps its own (`m42`, `vdb106`); otherwise the best designation's key (`ngc188`, `sh2-101`, `abell39`, `b33`). Never reused for another object. |
| `name` | string | The name to show. |
| `designations` | string[] | Catalog designations in the usual written form, best first: `M 42`, `C 9`, `NGC 1976`, `IC 434`, `Sh2-281`, `Abell 39`, `ACO 1656`, `B 33`, `LDN 1235`, `vdB 141`, `Arp 244`, `Mel 25`, `Cr 399`, `LBN 974`, `UGC 454`, `PGC 2557`. |
| `aliases` | string[] | Other common names, besides `name`. Optional (absent = none). Two objects can share one: Sh2-136 and vdB 141 are both called the Ghost Nebula. |
| `catalogs` | string[] | Any of `messier`, `caldwell`, `sharpless`, `abell`, `barnard`, `ldn`, `vdb`, `arp`, for filtering. |
| `featured` | boolean | True for AstroPlanner Picks. Optional (absent = false). |
| `raHours`, `decDegrees` | number | J2000 position. |
| `type` | string | `galaxy`, `nebula`, `cluster`, `star` or `other`. |
| `subType` | string | Finer classification for display, e.g. `Emission Nebula`, `Barred Spiral Galaxy`. |
| `sizeArcmin` | object | `{ "major": 50.0, "minor": 30.0 }`; `minor` is absent for round objects. Optional: absent where no source gives a size. |

There is no constellation field: the app computes it from the position.

The catalog holds single objects only. A shot framing several of them (the Leo Triplet, Markarian's
Chain) is a framing: the user's own centre, rotation and frame, a separate feature. Picks that framed
several objects are listed as their members (`catalog/data/picks-split.csv`), each one a Pick.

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
