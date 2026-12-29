# Shared rules for the format checks in this folder. Each check prints one line per problem.

# `need(label; rule)`: the label, when the rule is false or can't be evaluated.
def need($label; rule): if ([try rule catch false] | length > 0 and all) then empty else $label end;

def str: type == "string" and length > 0;
def num: type == "number";
def whole: type == "number" and . == floor;
def optional(rule): . == null or rule;
def strings: type == "array" and all(type == "string" and length > 0);
def ra: num and . >= 0 and . < 24;
def dec: num and . >= -90 and . <= 90;
def isodate: type == "string" and test("^[0-9]{4}-[0-9]{2}-[0-9]{2}$");

def credits: need("credits: a non-empty list of sources"; .credits | type == "array" and length > 0 and all(.source | str));

# A list that must hold entries.
def list($label): need("\($label): a non-empty list"; type == "array" and length > 0);

# Ids repeated in a list.
def unique_ids($label):
  ([.[]? | .id | tostring] | group_by(.) | map(select(length > 1) | .[0])) as $repeated
  | if ($repeated | length) > 0 then "\($label): repeated ids \($repeated | join(", "))" else empty end;

# Runs entry rules on each element, prefixing its id.
def each($label; rules): .[]? | ((.id // .name // "?") | tostring) as $id | rules | "\($label) \($id): \(.)";
