# specs/photometry-index-v1.md
include "common";
need("version is 1"; .version == 1),
need("vsxVersion: an ISO date"; .vsxVersion | isodate),
credits,
(.targets | list("targets")),
(.targets | unique_ids("targets")),
(.targets | each("target";
  need("kind: variable or standard_field"; .kind | IN("variable", "standard_field")),
  need("name"; .name | str),
  need("raHours: 0 to 24"; .raHours | ra),
  need("decDegrees: -90 to 90"; .decDegrees | dec),
  need("frameArcmin: a positive whole number"; .frameArcmin | whole and . > 0),
  (select(.kind == "variable") |
    need("id: vsx and the VSX object id"; .id == "vsx\(.vsxOid)"),
    need("vsxOid: a whole number"; .vsxOid | whole),
    need("variableType"; .variableType | str),
    need("magnitudeBright"; .magnitudeBright | num),
    need("magnitudeFaint: a number if given"; .magnitudeFaint | optional(num)),
    need("periodDays: positive"; .periodDays | num and . > 0),
    need("periodUncertaintyDays: zero or more"; .periodUncertaintyDays | num and . >= 0),
    need("epochHjd: a Julian date"; .epochHjd | num and . > 2400000),
    need("epochKind: max or min"; .epochKind | IN("max", "min")))
))
