#!/usr/bin/env python3
import datetime
import html
import http.cookiejar
import json
import pathlib
import random
import re
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid

HOME = "http://localhost:21400"
API = HOME + "/api/billing/v1"
SEED = 20261222
GAP = 0.055
NEWBORN = datetime.date(2026, 1, 1)
FIRST = """Alba Barnaby Clementine Dorian Eudora Fitz Greta Hollis Ines Jasper Kerensa Linus Marigold Nestor Odette
Percival Quilla Rufus Saskia Thaddeus Una Vesper Wendell Xanthe Yorick Zelda""".split()
LAST = """Applewhisk Bumbleford Crumpetine Dapplewood Eiderdown Flintlock-Demo Gingerquill Hazelmock Inkwell-Test Jellicot
Kettlesham Lampwick Muddleton Nettlefold O'Sample Puddlemere Quiverful Rumbelow-Fake Sprocketson Tanglewick
Umberdown Vellumsby Wickerby Yarrowdemo""".split()
NAMED = [
    ("Wobble", "Testerson", "1980-02-29", "ZZM0000001", ["ZZPAY01"]),
    ("Pim", "Samplewick", "1991-06-14", "ZZM0000004", ["ZZPAY01"]),
    ("Orla", "Mockingham", "1974-11-02", "ZZM0000005", ["ZZPAY03"]),
    ("Gus", "Fakenham", "1968-08-21", "ZZM0000009", ["ZZPAY01"]),
    ("Tilda", "Dummond", "1986-01-30", "ZZM0000010", ["ZZPAY01"]),
    ("Bram", "Placeholder", "1952-04-09", "ZZM0000012", ["ZZPAY02", "ZZPAY04"]),
]
PRACTICES = {"QFP": 200, "MGO": 120, "LFP": 80}
DESKS = {"fd.ada": ["QFP"], "fd.ulla": ["MGO", "LFP"]}
WITH_TWO = 130
ALONE = 10


def birth(chance, youngest, oldest):
    return (NEWBORN - datetime.timedelta(days=chance.randint(youngest * 365, oldest * 365))).isoformat()


def coverage(payer, order, member, first="2025-01-01", holder=None):
    held = {"relationship": "CHILD", "subscriber": holder} if holder else {"relationship": "SELF"}
    return {"payerId": payer, "order": order, "memberId": member, "firstDay": first} | held


def patients():
    chance = random.Random(SEED)
    names = [(first, last) for first in FIRST for last in LAST]
    chance.shuffle(names)
    places = [practice for practice, count in PRACTICES.items() for _ in range(count)][len(NAMED):]
    others = len(places)
    kinds = ["two"] * (WITH_TWO - 1) + ["alone"] * ALONE
    kinds += ["one"] * (others - len(kinds))
    chance.shuffle(kinds)
    for first, last, born, member, payers in NAMED:
        details = {"firstName": first, "lastName": last, "birthDate": born, "sex": "U"}
        yield "QFP", details | contact(chance), [coverage(payer, at + 1, member) for at, payer in enumerate(payers)]
    for number, (practice, kind, (first, last)) in enumerate(zip(places, kinds, names)):
        is_child = practice == "LFP"
        details = {
            "firstName": first,
            "lastName": last,
            "birthDate": birth(chance, 0, 16) if is_child else birth(chance, 19, 92),
            "sex": chance.choice("FMU"),
        } | contact(chance)
        parents = [
            {"firstName": chance.choice(FIRST), "lastName": last, "birthDate": birth(chance, 25, 50), "sex": sex}
            for sex in "FM"
        ]
        if is_child:
            details["guarantor"] = {name: parents[0][name] for name in ("firstName", "lastName")}
        payers = chance.sample(["ZZPAY01", "ZZPAY03"], 2) if is_child else [chance.choice(["ZZPAY01", "ZZPAY02", "ZZPAY03"]), "ZZPAY04"]
        wanted = {"alone": 0, "one": 1, "two": 2}[kind]
        yield practice, details, [
            coverage(payer, at + 1, f"ZZM{1000 + number * 2 + at:07}", holder=parents[at] if is_child else None)
            for at, payer in enumerate(payers[:wanted])
        ]


def contact(chance):
    address = {"line1": f"{chance.randint(1, 999)} Invented Road", "city": "Demoville", "state": "ZZ", "postalCode": "00000"}
    return {"phone": f"55555501{chance.randint(0, 99):02}", "address": address}


class Desk:
    def __init__(self, username, password):
        self.cookies = http.cookiejar.CookieJar(http.cookiejar.DefaultCookiePolicy(secure_protocols=("http", "https")))
        self.browser = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(self.cookies))
        self.token = None
        page = self.browser.open(HOME + "/auth/login", timeout=30).read().decode()
        action = html.unescape(re.search(r'<form[^>]+action="([^"]+)"', page)[1])
        login = urllib.parse.urlencode({"username": username, "password": password}).encode()
        self.browser.open(action, login, timeout=30).read()
        self.token = self.ask("GET", HOME + "/auth/session")["csrf"]
        self.practices = {practice["code"]: practice["id"] for practice in self.ask("GET", API + "/me")["practices"]}

    def ask(self, method, address, body=None, **headers):
        headers = {"Origin": HOME, "Content-Type": "application/json", "Idempotency-Key": uuid.uuid4().hex} | headers
        if self.token:
            headers["X-CB-CSRF"] = self.token
        content = None if body is None else json.dumps(body).encode()
        time.sleep(GAP)
        request = urllib.request.Request(address, content, headers, method=method)
        with self.browser.open(request, timeout=30) as answer:
            return json.loads(answer.read())

    def look_up(self, details):
        return self.ask("POST", API + "/patients/lookup", {key: details[key] for key in ("lastName", "birthDate")})["items"]

    def estimate(self, details):
        address = f"{API}/patients/{self.look_up(details)[0]['id']}"
        patient = self.ask("GET", address)
        if "estimateCents" not in patient:
            wanted = {"amountCents": 18500, "date": datetime.date.today().isoformat()}
            self.ask("PUT", address + "/estimate", wanted, **{"If-Match": f'"{patient["head"]["version"]}"'})

    def add(self, wanted):
        try:
            return self.ask("POST", API + "/patients", wanted)
        except urllib.error.HTTPError as refused:
            problem = json.loads(refused.read())
            if problem["type"] == "urn:claimbuoy:problem:possible-duplicate":
                return None
            raise SystemExit(f"a demo patient was refused: {problem}") from None


def password_of(username, logins):
    return next(line.split()[1] for line in logins.read_text().splitlines() if line.startswith(username + " "))


def main(logins):
    everybody = list(patients())
    added = 0
    for username, codes in DESKS.items():
        try:
            desk = Desk(username, password_of(username, logins))
        except (KeyError, TypeError, urllib.error.HTTPError):
            print(f"{username} could not sign in, was the password changed? The demo patients of this desk are left out", file=sys.stderr)
            continue
        own = [patient for patient in everybody if patient[0] in codes]
        if desk.look_up(own[-1][1]):
            continue
        payers = {payer["electronicId"]: payer["id"] for payer in desk.ask("GET", API + "/payers?limit=100")["items"]}
        for code, details, coverages in own:
            wanted = [one | {"payerId": payers[one["payerId"]]} for one in coverages]
            added += desk.add({"practiceId": desk.practices[code], "details": details, "coverages": wanted}) is not None
            if not coverages:
                desk.estimate(details)
    print(f"demo patients are ready, {added} are new")


if __name__ == "__main__":
    main(pathlib.Path(sys.argv[1]))
