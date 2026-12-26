# Write a rule

ClaimBuoy checks every visit against rules when it is made final, and on request before that. A finding says what is wrong, how to repair it and where. An **error** stops the claim, a **warning** does not.

A billing manager changes the rules under **Setup, Claim rules**.

## Change the rules

1. Open the set that is in use and choose **Start next set from this one**. That makes a draft with the same rules. There is one draft at a time.
2. Add, change or remove rules in the draft.
3. Choose **Run test**. The draft and the set in use are compared on up to 5,000 of the newest final visits. For each rule you see how often it fires, what it finds new and what it finds no longer, with up to 5 visits of each.
4. Publish it, for today or for a later day. A published set never changes. The next change begins with step 1.

A rule that fires on more than a quarter of the visits is often a mistake, so publishing asks you to agree to it.

## Example

"A scan needs an authorization":

```json
{
  "forEach": "lines",
  "where": {
    "all": [
      { "matches": ["line.code", "ZZ3*"] },
      { "eq": ["line.auth", "MISSING"] }
    ]
  }
}
```

Finding: `Line {line.no}: {line.code} needs an authorization.` The form shows the same condition as choices and as JSON, and either side can be changed.

## The parts of a condition

| Part | True when |
|---|---|
| `{"eq": [field, value]}`, `ne`, `gt`, `gte`, `lt`, `lte` | the comparison is true |
| `{"in": [field, [values]]}`, `notIn` | the value is one of the list, or none of it |
| `{"matches": [field, mask]}` | the text has the form of the mask: `*` is any text, `?` is one sign |
| `{"exists": field}`, `{"missing": field}` | there is a value, or none |
| `{"count": ["lines", "gt", 6]}` | there are that many lines, `diagnoses`, or entries of a field that holds a list |
| `{"all": [...]}`, `{"any": [...]}`, `{"not": ...}` | every part, one part, or not the part is true |
| `{"forEach": "lines", "where": ...}` | there is one finding for each line that fits; also for `diagnoses` |
| `{"forAny": "lines", "where": ...}` | one line fits; the finding names the first |
| `{"pairConflict": "line"}` | the line is part of another line of the day and has no modifier that allows it |
| `{"unitsOver": "line"}` | the line has more units than are paid |
| `{"authNeeded": "line"}` | the payer wants an authorization for the line, whether there is one or not; `line.auth` says which |
| `{"duplicateOfEncounter": "line"}` | the same service is charged on another visit of the day |

**A comparison with a missing value is false.** `{"ne": ["line.modifiers", "Z1"]}` does not find a line without modifiers. `{"not": {"eq": ["line.modifiers", "Z1"]}}` does.

A condition has at most 8 levels and 100 parts. The form lists the known fields, and saving refuses any other one and says where it stands.

## Accept a finding

A billing manager may accept an error with a reason, for example because the payer agreed by phone. That holds until the visit changes or the rule reads other values. The next check of the same content keeps it.

## Look back

Every finding links to its rule in the set that was used on that day, together with the values that the rule read. These values never hold a name, a birth date or a member id.
