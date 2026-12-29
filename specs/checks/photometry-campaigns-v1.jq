# specs/photometry-campaigns-v1.md. AAVSO can have no open campaign, so the list may be empty.
include "common";
need("version is 1"; .version == 1),
need("fetchedAt: an ISO instant"; .fetchedAt | type == "string" and test("^[0-9]{4}-[0-9]{2}-[0-9]{2}T")),
credits,
need("campaigns: a list"; .campaigns | type == "array"),
(.campaigns | unique_ids("campaigns")),
(.campaigns | each("campaign";
  need("id: a whole number"; .id | whole),
  need("title"; .title | str),
  need("abstract: text"; .abstract | type == "string"),
  need("startDate: an ISO date"; .startDate | isodate),
  need("endDate: an ISO date if given"; .endDate | optional(isodate)),
  need("requestedDataTypes: text"; .requestedDataTypes | type == "string"),
  need("targets: a list"; .targets | type == "array"),
  (.targets | each("target";
    need("name"; .name | str),
    need("id: vsx and the VSX object id if given"; .id | optional(test("^vsx[0-9]+$"))),
    need("raHours: 0 to 24 if given"; .raHours | optional(ra)),
    need("decDegrees: -90 to 90 if given"; .decDegrees | optional(dec))))
))
