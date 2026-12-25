# Run it on your machine

You need Linux and Docker with 10 GiB of memory. Java and Node are not needed.

```
git clone https://github.com/ashrafulsh/claimbuoy-rcm.git && cd claimbuoy-rcm
scripts/start.sh core
```

The script checks memory and ports, makes random passwords, builds the images, and returns when every container is healthy. If something is missing it says so in one line and starts nothing.

Then open <http://localhost:21400>. The file `.local/secrets/demo-users.txt` lists the demo people, their roles and passwords.

| Try this | As |
|---|---|
| give a person a second role | `admin.gil` |
| see only two of three practices | `biller.cy` |
| send a message through every service, store and broker | `ops.kit` |

`scripts/secrets.sh code admin.gil` prints the one-time code of this moment. `scripts/stop.sh` stops everything and keeps the data; with `--delete-data` it removes the data too.

A red row on the system check page has a [runbook](../../docs/runbooks/system-check.md), and so has [a sign-in that fails](../../docs/runbooks/sign-in-down.md).
