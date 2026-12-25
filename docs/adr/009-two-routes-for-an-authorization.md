# ADR-009: An authorization goes by 278 or by FHIR

Date: 2026-12-25. State: accepted.

## Context

Payers are moving from the 278 message to an online interface with FHIR. The regulator does not enforce the 278 against those who use the FHIR route instead. For years a billing office will have payers of both kinds, and payers that take neither.

## Decision

**The rule of a payer names the route, and everything else is the same.** `billing` knows a request, its states and its lines. `edi` writes the question in the form of the route and reads the answer into one set of findings. Moving a payer from one route to the other is one field in the set-up.

- FHIR is written and read with small records and Jackson. The product carries no FHIR library.
- The tests check each bundle that we write, and each answer of the simulator, with the HAPI validator against FHIR R4. HAPI is a test dependency only, and its own versions of shared libraries are kept out of the product.
- The bundle has the shape of the Da Vinci PAS guide: a `Claim` for a preauthorization with patient, coverage, payer and providers. We read the review action, the approved units and the approved days from the extensions of that guide.
- **We do not claim conformance to the guide.** No conformance test was run.
- A request without a route is `MANUAL`: a person asks by phone and records the answer.

## Alternatives

**HAPI in the product.** It reads everything and brings tens of megabytes, a second version of Jackson and its own HTTP clients. We need eight kinds of resource, all of a known shape.

**Turning FHIR into a 278 inside the program.** Then every limit of the older message would also bind the newer route.

## Consequences

- A field that a payer sends and we do not read stays in the stored file, but no page shows it.
- What is missing on both routes is listed in [limits](../limits.md).
