# ADR-002: The browser holds a cookie, the database holds the walls

Date: 2026-12-24. State: accepted.

## Context

One installation serves many billing companies, and each of them works for many practices. A biller may see two practices of one company and nothing else. A mistake in one query must not show the patients of a stranger. The web pages run in browsers, where every script on the page can read what the page can read.

## Decision

**Sign-in.** People sign in at Keycloak. `edge` runs the authorization code flow with PKCE as a confidential client and keeps the tokens in Redis, in a database of their own that no other login can open: who reads the name of a session could take it over. The browser gets the cookie `__Host-cb` and nothing else: `HttpOnly`, `Secure`, `SameSite=Lax`, a new value at each sign-in. A session ends after 30 minutes without a click, after 8 hours in any case, and when the account is closed or its roles change. If Keycloak does not answer at that moment, the services still refuse the old roles from the next request on, and the page asks to save again.

**Writes** need two more things: an `Origin` that is ours, and the header `X-CB-CSRF` with the token of the session. The services behind `edge` keep the same protection switched on: they take a write only with an access token in the `Authorization` header, which a browser never adds by itself, and answer everything else with 401.

**Who may do what.** Each service checks the signature, the issuer, the audience and the age of the token by itself. The tenant comes from the token and from nowhere else. The permission of each address is written in its contract as `x-permission`, and the service reads it from there. An address without one is refused, and a test names it. The roles that count are those that stand in the token *and* in our database, so a role that was taken away is gone although the token still names it.

**Walls in the database.** Every table with data of a tenant has forced row-level security. A transaction starts by setting the tenant and the practices of the caller. Without that setting a query finds nothing. The login of a service owns no table and cannot switch the rule off. A test walks through all tables of the database and names one that has no wall.

## Alternatives

**Tokens in the browser.** One moving part less, but any script on the page could carry a token away.

**A database for each tenant.** The strongest wall. Hundreds of small companies would mean hundreds of migrations and connection pools.

**A `where tenant_id = ?` in every query.** The code does filter by practice where the page asks for it, but one forgotten condition would be a leak. Here it is an empty page.

## Consequences

- When Keycloak is down, people who are signed in work until their token ends, at most 5 minutes. When Redis is down, nobody gets in. [Runbook](../runbooks/sign-in-down.md).
- Every request carries a cost of one more statement: the setting of the tenant.
- A job without a user has to name its tenant. It cannot forget it, because it would find no rows.
- The operator of the platform has no tenant, and gets "not found" at every address of one.
- `localhost` counts as a safe origin in browsers, so `Secure` cookies work on <http://localhost:21400>. They do not work on `http://127.0.0.1:21400`.
