# ClaimBuoy RCM

ClaimBuoy takes a finished patient visit and turns it into money that reconciles to the cent. It is a revenue cycle system for provider groups in the United States and for billing companies that work for many practices: claims, remittances, denials, patient balances, and a double-entry ledger underneath.

It is under construction, in the open, one pull request at a time. The [changelog](../../CHANGELOG.md) says what is there today.

- [Run it on your machine](start.md) with Docker and one command.
- [See how it is built](architecture/containers.md): six services, each with its own database.
- [Read the decisions](../../docs/adr/001-services.md) and what was turned down.
- [Look at the pages](../../docs/design.md) and the rules they follow.

## What it is not

- Not certified or audited, for HIPAA or anything else. Do not put real patient data into it.
- Not connected to a real clearinghouse or payer. A simulator plays them, and it misbehaves on purpose.
- Not a source of code lists. Everything in it is invented, and a company [loads the lists it has a licence for](../../docs/licensing/README.md).
