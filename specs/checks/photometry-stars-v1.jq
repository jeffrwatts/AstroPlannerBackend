# specs/photometry-stars-v1.md: a variable's or a standard field's own file.
include "common";
need("version is 1"; .version == 1),
need("fetchedAt: an ISO date"; .fetchedAt | type == "string" and test("^[0-9]{4}-[0-9]{2}-[0-9]{2}")),
credits,
(.star | ((.id // "?") | tostring) as $id | (
  need("id"; .id | str),
  need("name"; .name | str),
  need("kind: variable or standard_field"; .kind | IN("variable", "standard_field")),
  need("raHours: 0 to 24"; .raHours | ra),
  need("decDegrees: -90 to 90"; .decDegrees | dec),
  need("frameArcmin: a positive whole number"; .frameArcmin | whole and . > 0),
  need("chartId"; .chartId | str),
  need("chartFovArcmin: a positive whole number"; .chartFovArcmin | whole and . > 0),
  need("chartMagLimit"; .chartMagLimit | num),
  need("comparisonStars: a list"; .comparisonStars | type == "array"),
  (.comparisonStars | each("comparison star";
    need("auid"; .auid | str),
    need("raHours: 0 to 24"; .raHours | ra),
    need("decDegrees: -90 to 90"; .decDegrees | dec),
    need("label"; .label | str),
    need("bands: band and magnitude"; .bands | type == "array" and all((.band | str) and (.mag | num)))))
) | "star \($id): \(.)")
