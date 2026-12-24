# Messages are not sent

Alert `outbox-stuck`: the oldest message of a service has waited for more than 60 seconds.

## What people see

Their work is saved and the page they are on is right. What another service shows from it is late: a renamed practice keeps its old name, a balance does not move, a search does not find a new entry. Nothing is lost.

## How to confirm it

The alert names the service and the broker. Count what waits, for example in `billing`:

```
scripts/sql.sh --tenant A billing "select channel, destination, count(*), min(created_at) from outbox where sent_at is null group by 1, 2"
```

This shows the rows of one tenant. The dashboard Brokers in Grafana (profile `full`) shows the age for all of them.

| What you find | Cause |
|---|---|
| only `KAFKA` or only `RABBIT` waits | that broker is away, or refuses the service |
| only one `destination` waits | the topic or queue does not exist yet, because the service that makes it has not started, or this service has no right to it; the other destinations go on |
| both wait, in every service | one long writing transaction holds everything back: messages leave in the order in which transactions end |
| both wait, in one service | the service is stopped, or its database login for sending does not work |

The logs of the service say `the relay starts again` or `{} of {} rows wait`:

```
docker logs --tail 100 claimbuoy-rcm-billing-1
```

## First action

1. A broker is away: `docker start claimbuoy-rcm-kafka-1` or `docker start claimbuoy-rcm-rabbitmq-1`. The service finds it again by itself, sends the oldest first and makes missing topics and queues again.
2. One destination: start the service that reads the queue or owns the topic, see [messages.yaml](../../contracts/messages.yaml). The messages leave within a few seconds after it exists.
3. A long transaction: find it, and end it when nobody needs it. The database ends one that does nothing after 60 seconds by itself.

```
docker exec claimbuoy-rcm-postgres-1 psql -U postgres -c "select pid, datname, usename, state, xact_start, left(query, 80) from pg_stat_activity where backend_xid is not null order by xact_start"
docker exec claimbuoy-rcm-postgres-1 psql -U postgres -c "select pg_terminate_backend(<pid>)"
```

4. The service itself: `docker restart claimbuoy-rcm-<service>-1`. If several copies run, another one takes over within a second.

Never delete rows of `outbox` by hand. A message that can never leave is put aside after 10 refusals and appears on the page Dead letters as "This message never left".

## How to know it is over

`cb_outbox_oldest_seconds` is back below 1, the alert ends, and the query above finds nothing. A message may arrive twice after a crash; the second one has no effect.

## Whom to tell

Tell the people who work with the late numbers that they are late and not wrong. If messages waited for more than an hour, tell the finance managers before they close a period.
