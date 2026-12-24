# Nobody can sign in

## What people see

| Message | Cause |
|---|---|
| The sign-in service does not answer | Keycloak is down, starting, or cannot reach its database |
| ClaimBuoy cannot keep you signed in right now | Redis is down: sessions cannot be stored |
| Too many sign-ins from this network | more than 10 sign-ins in a minute from one address |
| The sign-in was not finished | the form stayed open for more than 15 minutes, or was opened in another window |
| "Account is temporarily disabled" on the sign-in form | 10 wrong passwords. It opens again by itself after 1 to 15 minutes |

People who are signed in go on working for up to 5 minutes when Keycloak is down. Then every page answers 503 with `sign-in-unavailable`. Their sessions are not lost: when Keycloak is back, the next click works.

## First look

```
docker ps --all --filter label=com.docker.compose.project=claimbuoy-rcm --format 'table {{.Names}}\t{{.Status}}'
docker logs --tail 50 claimbuoy-rcm-keycloak-1
docker logs --tail 50 claimbuoy-rcm-edge-1
```

Keycloak needs about a minute to start. It keeps its accounts in the database `keycloak` on `postgres`, so look at `postgres` first when both are unhealthy.

## Repair

```
docker start claimbuoy-rcm-keycloak-1
docker start claimbuoy-rcm-redis-1
```

`edge` finds both again by itself. Redis keeps nothing on disk, so after its restart everybody signs in once more.

## One person cannot sign in

1. Is the account active? As an administrator open **Users** and the person.
2. Is the one-time code refused? The clock of the phone must be right to about 30 seconds, and a code works once.
3. Did the roles change a moment ago? The person was signed out and has to sign in again.
4. `scripts/secrets.sh show` prints the admin login of Keycloak. The events of the realm `claimbuoy` name the reason of every refused sign-in for 7 days.

## Demo accounts

`scripts/seed.sh people` makes the demo people again and does not touch accounts that exist. Their passwords are in `.local/secrets/demo-users.txt`. If that file is lost, the script writes a new one and gives the accounts the new passwords. `scripts/secrets.sh code <user name>` prints a one-time code.

## Numbers

`cb.login` counts the sign-ins that came back from Keycloak by result. A wrong password never comes back: Keycloak counts it itself, in the admin console under Realm `claimbuoy`, Events, `LOGIN_ERROR`. Many of them in a few minutes are a guessing attack; the limit of 10 sign-ins a minute for an address and the pause after 10 wrong passwords hold it back.

## An account is behind

`sign-in-behind` means that a change of roles or a closed account is saved in ClaimBuoy, but Keycloak did not take it. A role that was taken away no longer works, because both sides must name it; a new role waits. A closed account is refused at once. Save the roles again, or deactivate again, when Keycloak is back. Both can be repeated without harm.

`accounts-busy` means that three changes of accounts are already under way, or that the one before took more than 2 seconds, usually because Keycloak is slow. A slow Keycloak then holds three database connections and never more.
