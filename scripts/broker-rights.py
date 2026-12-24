#!/usr/bin/env python3
import json
import pathlib
import re
import sys

CATALOGUE = pathlib.Path(__file__).resolve().parent.parent / "contracts/messages.yaml"
SERVICES = ["billing", "edi", "ledger", "insight"]


def entries(section):
    text = re.search(rf"^{section}:\n((?:  .*\n|\n)+)", CATALOGUE.read_text(), re.M)[1]
    for block in re.split(r"^  - ", text, flags=re.M)[1:]:
        fields = dict(re.findall(r"^(?:    )?(\w+): (.+)$", block, re.M))
        yield {
            name: re.findall(r"[\w.-]+", value) if value.startswith("[") else value
            for name, value in fields.items()
        }


def kafka():
    for topic in entries("topics"):
        name, owner = topic["name"], topic["owner"]
        for each in (name, name + ".dlt"):
            yield owner, "TOPIC", "LITERAL", each, "CREATE,DESCRIBE,DESCRIBE_CONFIGS"
        for writer in topic.get("writers", [owner]):
            yield writer, "TOPIC", "LITERAL", name, "WRITE"
        for reader in topic["readers"]:
            yield reader, "TOPIC", "LITERAL", name, "READ"
            yield reader, "TOPIC", "LITERAL", name + ".dlt", "READ,WRITE"
    for service in SERVICES:
        yield service, "GROUP", "PREFIXED", service + ".", "READ"


def only(names):
    return "^(" + "|".join(name.replace(".", r"\.") for name in sorted(names)) + ")$"


def rabbitmq():
    queues = list(entries("queues"))
    rights = [{"user": "admin", "vhost": "/", "configure": ".*", "write": ".*", "read": ".*"}]
    keys = []
    for service in SERVICES:
        writes = {queue["name"] for queue in queues if queue["writer"] == service}
        reads = {queue["name"] for queue in queues if queue["reader"] == service}
        dead = {queue["name"] + ".dead" for queue in queues if queue["reader"] == service and "retry" in queue}
        exchanges = {"cb.work", "cb.dead"} if reads else set()
        sends = {"cb.work"} if writes else set()
        rights.append(
            {
                "user": service,
                "vhost": "/",
                "configure": only(reads | dead),
                "write": only(reads | dead | exchanges | sends),
                "read": only(reads | dead | exchanges),
            }
        )
        for exchange, write, read in (("cb.work", writes | reads, reads), ("cb.dead", dead, dead)):
            keys.append(
                {"user": service, "vhost": "/", "exchange": exchange, "write": only(write), "read": only(read)}
            )
    return {
        "permissions": rights,
        "topic_permissions": keys,
        "exchanges": [
            {
                "name": name,
                "vhost": "/",
                "type": "topic",
                "durable": True,
                "auto_delete": False,
                "internal": False,
                "arguments": {},
            }
            for name in ("cb.work", "cb.dead")
        ],
    }


if sys.argv[1:] == ["kafka"]:
    for right in kafka():
        print(*right)
elif sys.argv[1:] == ["rabbitmq"]:
    print(json.dumps(rabbitmq())[1:-1])
else:
    sys.exit("usage: scripts/broker-rights.py kafka|rabbitmq")
