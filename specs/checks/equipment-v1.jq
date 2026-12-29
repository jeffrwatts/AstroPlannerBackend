# specs/equipment-v1.md
include "common";
def entry: need("id: lowercase letters, digits and hyphens"; .id | str and test("^[a-z0-9][a-z0-9-]*$")),
  need("brand"; .brand | str), need("model"; .model | str), need("aliases: a list of names"; .aliases | optional(strings));
def optics: need("focalLengthMm: positive"; .focalLengthMm | num and . > 0), need("apertureMm: positive"; .apertureMm | optional(num and . > 0));
def sensor: need("sensor"; .sensor | str), need("pixelSizeUm: positive"; .pixelSizeUm | num and . > 0),
  need("widthPx and heightPx: positive whole numbers"; (.widthPx | whole and . > 0) and (.heightPx | whole and . > 0));
need("version is 1"; .version == 1),
need("released: an ISO date"; .released | isodate),
(.telescopes | list("telescopes")), (.cameras | list("cameras")), (.smartTelescopes | list("smartTelescopes")),
(.telescopes | unique_ids("telescopes")), (.cameras | unique_ids("cameras")), (.smartTelescopes | unique_ids("smartTelescopes")), (.reducers | unique_ids("reducers")),
(.telescopes | each("telescope"; entry, optics, need("design"; .design | str))),
(.cameras | each("camera"; entry, sensor, need("color: true or false"; .color | type == "boolean"))),
(.smartTelescopes | each("smart telescope"; entry, optics, sensor)),
([.telescopes[]?.id] as $telescopes | .reducers | each("reducer"; entry,
  need("factor: positive and not 1"; .factor | num and . > 0 and . != 1),
  need("type"; .type | str),
  need("fits: ids from telescopes"; .fits | optional(type == "array" and all(. as $id | $telescopes | index($id)))))
)
