#!/usr/bin/env python3
import collections
import datetime
import functools
import html
import http.cookiejar
import json
import pathlib
import random
import re
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid

HOME = "http://localhost:21400"
API = HOME + "/api/billing/v1"
PARTNERS = HOME + "/api/edi/v1/partners"
SIMULATOR = "http://127.0.0.1:21414/sim/admin/demo/open"
CLEARINGHOUSE = "Harbour Clearing (DEMO)"
VISITS_A_DAY = 25
REQUESTS_A_PRACTICE = 30
HERE = pathlib.Path(__file__).resolve().parent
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
    ("Fern", "Endicott-Demo", "1979-05-17", "ZZM0000019", ["ZZPAY01"]),
    ("Moss", "Slowbottom", "1963-10-08", "ZZM0000020", ["ZZPAY01"]),
    ("Bram", "Placeholder", "1952-04-09", "ZZM0000012", ["ZZPAY02", "ZZPAY04"]),
]
PRACTICES = {"QFP": 200, "MGO": 120, "LFP": 80}
DESKS = {"fd.ada": ["QFP"], "fd.ulla": ["MGO", "LFP"]}
PRICES = {
    "ZZ101": 15000, "ZZ102": 21500, "ZZ103": 26000, "ZZ104": 24000, "ZZ201": 13500, "ZZ202": 2400, "ZZ203": 16500,
    "ZZ204": 9800, "ZZ301": 31000, "ZZ302": 38500, "ZZ303": 11500, "ZZ401": 7000,
}
VISIT_CODES = [["ZZ101"], ["ZZ102", "ZZ202"], ["ZZ103"], ["ZZ101", "ZZ201"], ["ZZ104", "ZZ202"], ["ZZ203"], ["ZZ401"], ["ZZ301"]]
DIAGNOSES = ["ZZD01", "ZZD02", "ZZD03", "ZZD04", "ZZD05", "ZZD06"]
VISIT_COLUMNS = "practice,patient_number,provider_npi,service_date,diagnoses,code,modifiers,units,charge"
VISITS_BACK = 120
OPEN_ONES = 12
WITH_TWO = 130
ALONE = 10
NEXT_CODE = 31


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
        page = self.browser.open(action, login, timeout=30).read().decode()
        if 'name="otp"' in page:
            action = html.unescape(re.search(r'<form[^>]+action="([^"]+)"', page)[1])
            code = subprocess.run([HERE / "secrets.sh", "code", username], capture_output=True, text=True, check=True).stdout.strip()
            self.browser.open(action, urllib.parse.urlencode({"otp": code}).encode(), timeout=30).read()
        self.token = self.ask("GET", HOME + "/auth/session")["csrf"]
        self.practices = {practice["code"]: practice["id"] for practice in self.ask("GET", API + "/me")["practices"]}

    def ask(self, method, address, body=None, **headers):
        headers = {"Origin": HOME, "Content-Type": "application/json", "Idempotency-Key": uuid.uuid4().hex} | headers
        if self.token:
            headers["X-CB-CSRF"] = self.token
        content = body.encode() if isinstance(body, str) else None if body is None else json.dumps(body).encode()
        time.sleep(GAP)
        request = urllib.request.Request(address, content, headers, method=method)
        with self.browser.open(request, timeout=30) as answer:
            return json.loads(answer.read())

    def look_up(self, details):
        return self.ask("POST", API + "/patients/lookup", {key: details[key] for key in ("lastName", "birthDate")})["items"]

    def plan(self, practice, numbers):
        today = datetime.date.today()
        rows = [f"{practice},{number},{today + datetime.timedelta(days=1 + at // VISITS_A_DAY)}" for at, number in enumerate(numbers)]
        content = "\n".join(["practice,patient_number,visit_date", *rows])
        return self.ask("POST", API + "/planned-visits/imports", content, **{"Content-Type": "text/csv"})["planned"]

    def authorize(self, practice, patients):
        provider = self.ask("GET", f"{API}/providers?practiceId={practice}")["items"][0]["id"]
        today = datetime.date.today()
        for at, patient in enumerate(patients):
            first = self.ask("GET", f"{API}/patients/{patient}/coverages")["items"][0]
            services = [{"code": code, "units": 1 + at % 3} for code in ("ZZ301", "ZZ302")[: 1 + at % 2]]
            days = {"firstDay": today.isoformat(), "lastDay": (today + datetime.timedelta(days=3 + at * 4)).isoformat()}
            wanted = {
                "coverageId": first["head"]["id"],
                "providerId": provider,
                "urgency": "URGENT" if at % 7 == 3 else "STANDARD",
                "lines": [service | days for service in services],
            }
            added = self.ask("POST", API + "/prior-auths", wanted)
            if at % 10 != 9:
                self.ask("POST", f"{API}/prior-auths/{added['id']}/send")

    def set_prices(self, practice):
        wanted = {"practiceId": practice, "version": "demo-1", "firstDay": "2024-01-01"}
        added = self.ask("POST", API + "/fee-schedules", wanted)
        rows = [f"{code},,,{cents / 100:.2f}" for code, cents in PRICES.items()]
        content = "\n".join(["code,modifier,place_of_service,amount", *rows])
        self.ask("POST", f"{API}/fee-schedules/{added['id']}/file", content, **{"Content-Type": "text/csv"})

    def visits(self, practice, page=""):
        return self.ask("GET", f"{API}/encounters?practiceId={practice}&limit=100{page}")

    def add_visits(self, code):
        practice = self.practices[code]
        providers = self.ask("GET", f"{API}/providers?practiceId={practice}")["items"]
        rows = visit_rows(code, [provider["npi"] for provider in providers])
        content = "\n".join([VISIT_COLUMNS, *rows])
        loaded = self.ask("POST", API + "/encounters/imports", content, **{"Content-Type": "text/csv"})
        if loaded["badRows"]:
            raise SystemExit(f"a demo visit was refused: {loaded['badRows'][0]}")
        page = self.visits(practice, "&tab=OPEN")
        visits = page["items"]
        while "next" in page:
            page = self.visits(practice, f"&tab=OPEN&cursor={page['next']}")
            visits += page["items"]
        for visit in visits[OPEN_ONES:]:
            self.ask("POST", f"{API}/encounters/{visit['id']}/finalize", **{"If-Match": '"0"'})
        return loaded["added"]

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


def visit_rows(code, npis):
    chance = random.Random(f"{SEED} {code}")
    today = datetime.date.today()
    for number in range(1, PRACTICES[code] + 1):
        day = today - datetime.timedelta(days=chance.randint(1, VISITS_BACK))
        diagnoses = " ".join(chance.sample(DIAGNOSES, chance.randint(1, 2)))
        npi = chance.choice(npis)
        for service in chance.choice(VISIT_CODES):
            yield f"{code},P{number:08},{npi},{day},{diagnoses},{service},,1,{PRICES[service] / 100:.2f}"


def charges(logins):
    coder = sign_in("coder.bo", logins)
    missing = [code for code in PRACTICES if not coder.visits(coder.practices[code])["items"]]
    if not missing:
        return
    manager = sign_in("mgr.eve", logins)
    known = {schedule.get("practiceId") for schedule in manager.ask("GET", API + "/fee-schedules?limit=100")["items"]}
    for code in missing:
        if manager.practices[code] not in known:
            manager.set_prices(manager.practices[code])
        print(f"{coder.add_visits(code)} demo visits of {code} are ready")


def password_of(username, logins):
    return next(line.split()[1] for line in logins.read_text().splitlines() if line.startswith(username + " "))


@functools.cache
def sign_in(username, logins):
    password = password_of(username, logins)
    try:
        return Desk(username, password)
    except (KeyError, TypeError, OSError):
        time.sleep(NEXT_CODE)
        return Desk(username, password)


def clearinghouse(logins):
    desk = sign_in("admin.gil", logins)
    if any(partner["name"] == CLEARINGHOUSE for partner in desk.ask("GET", PARTNERS + "?limit=100")["items"]):
        return
    opened = urllib.request.Request(SIMULATOR, b"{}", {"Content-Type": "application/json"}, method="POST")
    with urllib.request.urlopen(opened, timeout=30) as answer:
        mailbox = json.loads(answer.read())
    payers = desk.ask("GET", API + "/payers?limit=100")["items"]
    wanted = {
        "name": CLEARINGHOUSE,
        "payerIds": [payer["id"] for payer in payers if payer["electronicId"].startswith("ZZPAY")],
        "senderId": mailbox["senderId"],
        "receiverId": mailbox["receiverId"],
        "address": "http://payersim:21414/mailbox/demo",
        "pollSeconds": 60,
        "secret": mailbox["secret"],
    }
    desk.ask("POST", PARTNERS, wanted)
    print(f"demo partner {CLEARINGHOUSE} is ready")


def places(logins):
    desk = sign_in("admin.gil", logins)
    for number, code in enumerate(PRACTICES, 1):
        practice = f"{API}/practices/{desk.practices[code]}"
        if "address" not in desk.ask("GET", practice + "/address"):
            street = {"line1": f"{number} Invented Square", "city": "Demoville", "state": "ZZ", "postalCode": "000000000"}
            desk.ask("PUT", practice + "/address", street)
            desk.ask("PUT", practice + "/tax-id", {"taxId": f"{number:09}"})
            print(f"demo address of {code} is ready")


def main(logins):
    everybody = list(patients())
    added = 0
    connected = False
    for username, codes in DESKS.items():
        try:
            desk = sign_in(username, logins)
        except (KeyError, TypeError, OSError):
            print(f"{username} could not sign in, was the password changed? The demo patients of this desk are left out", file=sys.stderr)
            continue
        own = [patient for patient in everybody if patient[0] in codes]
        if desk.look_up(own[-1][1]):
            continue
        if not connected:
            clearinghouse(logins)
            connected = True
        payers = {payer["electronicId"]: payer["id"] for payer in desk.ask("GET", API + "/payers?limit=100")["items"]}
        numbers = collections.defaultdict(list)
        covered = collections.defaultdict(list)
        for code, details, coverages in own:
            wanted = [one | {"payerId": payers[one["payerId"]]} for one in coverages]
            head = desk.add({"practiceId": desk.practices[code], "details": details, "coverages": wanted})
            if head:
                added += 1
                numbers[code] += [head["number"]] if coverages else []
                covered[code] += [head["id"]] if coverages else []
            if not coverages:
                desk.estimate(details)
        for code, planned in numbers.items():
            desk.plan(code, planned[: 5 * VISITS_A_DAY])
            desk.authorize(desk.practices[code], covered[code][:REQUESTS_A_PRACTICE])
    print(f"demo patients are ready, {added} are new")
    places(logins)
    charges(logins)


if __name__ == "__main__":
    main(pathlib.Path(sys.argv[1]))
