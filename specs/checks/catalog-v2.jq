# specs/catalog-v2.md
include "common";
need("version is 2"; .version == 2),
credits,
(.objects | list("objects")),
(.objects | unique_ids("objects")),
(.objects | each("object";
  need("id: lowercase letters, digits and hyphens"; .id | str and test("^[a-z0-9][a-z0-9-]*$")),
  need("name"; .name | str),
  need("designations: a list of names"; .designations | strings),
  need("aliases: a list of names"; .aliases | optional(strings)),
  need("catalogs: only known catalogs"; .catalogs | type == "array" and all(IN("messier", "caldwell", "sharpless", "abell", "barnard", "ldn", "vdb", "arp"))),
  need("raHours: 0 to 24"; .raHours | ra),
  need("decDegrees: -90 to 90"; .decDegrees | dec),
  need("type: galaxy, nebula, cluster, star or other"; .type | IN("galaxy", "nebula", "cluster", "star", "other")),
  need("subType"; .subType | str),
  need("sizeArcmin: a positive major axis, and minor if given"; .sizeArcmin | optional((.major | num and . > 0) and (.minor | optional(num and . > 0)))),
  need("frameArcmin: a whole number from 3 to 300"; .frameArcmin | optional(whole and . >= 3 and . <= 300))
))
