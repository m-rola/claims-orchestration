#!/usr/bin/env python3
"""Records a real run of the cutover for the Migration Cockpit.

Runs the whole system in its own Compose project (claims-cockpit: the usual demo volumes are not touched),
drives a scenario through the public APIs only (claims REST API, Camunda 8 REST API v2, Camunda 7 REST API,
scripts/migrate-payments.sh), then collects what happened, with timestamps, into cockpit/public/recording.json.

    cockpit/recorder/record.sh            (or: python3 cockpit/recorder/record.py)

Requirements: Docker with compose, curl, Python 3.11+. About 10 minutes, most of it the first image build.
Everything in the recording is fictional: sample policies, sample claims, fictional IBANs.
"""
from __future__ import annotations

import base64
import json
import os
import re
import subprocess
import sys
import time
import urllib.error
import urllib.request
from datetime import datetime, timezone
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
OUT = ROOT / "cockpit" / "public" / "recording.json"
PROJECT = "claims-cockpit"
CLAIMS_API = "http://localhost:8090"
C8 = "http://localhost:8088"
C7 = "http://localhost:8092/engine-rest"
PAYMENTS_C8 = "http://localhost:8093"
# the fault switch and the fake bank's request log of payment-service-c8: demo only, off by default
ENV = {**os.environ, "COMPOSE_PROJECT_NAME": PROJECT, "DEMO_FAULTS_ENABLED": "true"}

GOOD_ACCOUNT = "PL48109010140000000123456789"
CLOSED_ACCOUNT = "PL02124010000000000000000000"
NEW_ACCOUNTS = ["PL47114020040000340298765432", "PL61109010140000071219812874", "PL27114020040000300201355387",
                "PL83101010230000261395100000", "PL10105000997603123456789123"]


# ---- small helpers ----------------------------------------------------------------------------------------

def log(text: str) -> None:
    print(f"[{datetime.now():%H:%M:%S}] {text}", flush=True)


def now_ms() -> int:
    return int(time.time() * 1000)


def sh(*args: str, check: bool = True, quiet: bool = False, stdin: str | None = None) -> str:
    result = subprocess.run(args, cwd=ROOT, env=ENV, text=True, capture_output=True, input=stdin)
    if check and result.returncode != 0:
        sys.exit(f"command failed: {' '.join(args)}\n{result.stdout}\n{result.stderr}")
    if not quiet and result.stdout.strip():
        for line in result.stdout.strip().splitlines():
            print("    " + line)
    return result.stdout


def compose(*args: str, **kw) -> str:
    return sh("docker", "compose", *args, **kw)


def http(method: str, url: str, body: dict | None = None, user: str | None = None) -> dict | list | None:
    headers = {"Content-Type": "application/json", "Accept": "application/json"}
    if user:
        headers["Authorization"] = "Basic " + base64.b64encode(f"{user}:{user}".encode()).decode()
    data = json.dumps(body).encode() if body is not None else None
    request = urllib.request.Request(url, data=data, method=method, headers=headers)
    try:
        with urllib.request.urlopen(request, timeout=30) as response:
            raw = response.read().decode()
            return json.loads(raw) if raw.strip() else None
    except urllib.error.HTTPError as e:
        raise RuntimeError(f"{method} {url} -> {e.code}: {e.read().decode()[:400]}") from None


def wait_for(what: str, probe, timeout: float = 90, every: float = 1.0):
    deadline = time.time() + timeout
    while time.time() < deadline:
        try:
            value = probe()
        except RuntimeError:
            value = None
        if value:
            return value
        time.sleep(every)
    sys.exit(f"timed out waiting for {what}")


def psql(database: str, sql: str) -> list[dict]:
    """Rows as dicts, through the postgres container (JSON built by PostgreSQL itself)."""
    out = compose("exec", "-T", "postgres", "psql", "-U", "postgres", "-d", database, "-tAc",
                  f"SELECT coalesce(json_agg(t), '[]') FROM ({sql}) t", quiet=True)
    return json.loads(out.strip() or "[]")


# ---- the scenario -------------------------------------------------------------------------------------------

def report(policy: str, damage: str, amount: int, description: str, estimate: str | None = None,
           account: str | None = None) -> str:
    claim = {"policyNumber": policy, "incidentDate": "2026-11-20", "damageType": damage, "description": description,
             "estimatedAmount": amount}
    if account:
        claim["bankAccount"] = account
    args = ["curl", "-s", "-X", "POST", f"{CLAIMS_API}/api/claims", "-F", f"claim={json.dumps(claim)};type=application/json"]
    if estimate:
        args += ["-F", f"estimate=@samples/estimates/{estimate};type=application/pdf"]
    out = sh(*args, quiet=True)
    match = re.search(r'"claimNumber":"([^"]+)"', out)
    if not match:
        sys.exit(f"claim rejected by the API: {out}")
    return match.group(1)


def c8_instance(claim: str, process: str = "claim-handling") -> dict | None:
    """The Camunda 8 instance of a process for a claim (variable claimNumber)."""
    found = http("POST", f"{C8}/v2/process-instances/search", {
        "filter": {"processDefinitionId": process,
                   "variables": [{"name": "claimNumber", "value": json.dumps(claim)}]}}, user="demo")
    items = found.get("items", []) if found else []
    return items[0] if items else None


def c8_task(claim: str, element: str, process: str = "claim-handling") -> dict | None:
    instance = c8_instance(claim, process)
    if not instance:
        return None
    found = http("POST", f"{C8}/v2/user-tasks/search", {
        "filter": {"processInstanceKey": instance["processInstanceKey"], "elementId": element, "state": "CREATED"}},
        user="demo")
    items = found.get("items", []) if found else []
    return items[0] if items else None


def c8_complete(claim: str, element: str, user: str, variables: dict, process: str = "claim-handling") -> None:
    task = wait_for(f"{element} of {claim}", lambda: c8_task(claim, element, process), timeout=120)
    key = task["userTaskKey"]
    http("POST", f"{C8}/v2/user-tasks/{key}/assignment", {"assignee": user, "allowOverride": True}, user=user)
    http("POST", f"{C8}/v2/user-tasks/{key}/completion", {"variables": variables}, user=user)
    log(f"  {user}: {element} on {claim} → {variables}")


def c7_task(claim: str, element: str) -> dict | None:
    tasks = http("GET", f"{C7}/task?processInstanceBusinessKey={claim}&taskDefinitionKey={element}")
    return tasks[0] if tasks else None


def c7_complete(claim: str, element: str, variables: dict) -> None:
    task = wait_for(f"Camunda 7 {element} of {claim}", lambda: c7_task(claim, element), timeout=120)
    http("POST", f"{C7}/task/{task['id']}/claim", {"userId": "marta"})
    body = {"variables": {k: {"value": v} for k, v in variables.items()}}
    http("POST", f"{C7}/task/{task['id']}/complete", body)
    log(f"  marta (Camunda 7): {element} on {claim} → {variables}")


def c7_waiting(element: str) -> int:
    return len(http("GET", f"{C7}/task?taskDefinitionKey={element}") or [])


def appraisal(claim: str, cost: int) -> None:
    result = {"assessedCost": cost, "totalLoss": False, "comment": "Rear door and sill"}
    wait_for(f"appraisal wait of {claim}", lambda: c8_instance(claim, "expert-appraisal"), timeout=120)
    time.sleep(2)
    sh("curl", "-s", "-f", "-X", "POST", f"{CLAIMS_API}/api/claims/{claim}/appraisal",
       "-F", f"result={json.dumps(result)};type=application/json",
       "-F", "report=@samples/estimates/estimate-collision.pdf;type=application/pdf", quiet=True)
    log(f"  appraisal office: report for {claim}, {cost} PLN")


def payments_c8(claim: str) -> list[dict]:
    return c8_search("/v2/process-instances/search", {"filter": {
        "processDefinitionId": "payment", "variables": [{"name": "claimNumber", "value": json.dumps(claim)}]}})


def kafka_raw(topic: str) -> list[tuple[str, str, str]]:
    """(headers, key, value) of every record, as the console consumer prints them."""
    out = compose("exec", "-T", "kafka", "/opt/kafka/bin/kafka-console-consumer.sh", "--bootstrap-server",
                  "localhost:9092", "--topic", topic, "--from-beginning", "--timeout-ms", "6000",
                  "--property", "print.key=true", "--property", "print.headers=true", check=False, quiet=True)
    return [tuple(line.split("\t", 2)) for line in out.splitlines() if line.count("\t") >= 2]


def republish(topic: str, headers: str, key: str, value: str) -> None:
    """The same record once more: a redelivery, as after a consumer rebalance or a producer retry."""
    with_headers = headers != "NO_HEADERS"
    compose("exec", "-T", "kafka", "/opt/kafka/bin/kafka-console-producer.sh", "--bootstrap-server", "localhost:9092",
            "--topic", topic, "--property", "parse.key=true", "--property", f"parse.headers={str(with_headers).lower()}",
            stdin=(f"{headers}\t" if with_headers else "") + f"{key}\t{value}\n", quiet=True)


def faults_phase(claims: dict[str, str], faults: list[dict]) -> None:
    # the same ClaimSettled again, same event id: the inbox (processed_claim_event) ignores it
    post = claims["post"]
    def settled(headers: str, key: str, value: str) -> bool:
        return key == post and ("eventType:ClaimSettled" in headers or '"eventType":"ClaimSettled"' in value)
    headers, key, value = next(r for r in kafka_raw("claims.events") if settled(*r))
    before = len(payments_c8(post))
    faults.append({"id": "duplicate-event", "at": now_ms(), "claim": post,
                   "label": f"ClaimSettled of {post} delivered again, same event id"})
    republish("claims.events", headers, key, value)
    log(f"  duplicate ClaimSettled of {post} published again")
    time.sleep(6)
    after = len(payments_c8(post))
    if after != before:
        sys.exit(f"the duplicate event started a second payout: {before} -> {after}")
    log(f"  payouts of {post}: still {after}")

    # the transfer worker dies once after the bank said yes; Zeebe delivers the job again after its backoff
    http("POST", f"{PAYMENTS_C8}/demo/faults/crash-after-transfer")
    claims["crash"] = report("POL-100-200", "GLASS", 1450, "Windscreen cracked on the motorway", "estimate-glass.pdf",
                             GOOD_ACCOUNT)
    log(f"  worker crash armed; claim {claims['crash']} reported")
    wait_for("the payout after the worker crash", lambda: any(
        i.get("state") == "COMPLETED" for i in payments_c8(claims["crash"])), timeout=120)
    payment = "PAY-" + claims["crash"].removeprefix("CLM-")
    requests = [r for r in http("GET", f"{PAYMENTS_C8}/demo/bank/requests") if r["reference"].startswith(payment)]
    log(f"  bank requests for {payment}: {[r['outcome'] for r in requests]}")
    if requests:
        faults.append({"id": "worker-crash", "at": requests[0]["at"], "claim": claims["crash"],
                       "label": f"Transfer worker crashed after the bank accepted {requests[0]['transferId']}"})


def scenario() -> tuple[list[dict], dict[str, str], list[dict]]:
    phases: list[dict] = []
    claims: dict[str, str] = {}
    faults: list[dict] = []

    def phase(pid: str) -> dict:
        p = {"id": pid, "start": now_ms()}
        phases.append(p)
        return p

    # 1 — business as usual: Camunda 7 pays
    p = phase("before")
    log("Phase 1: business as usual, Camunda 7 pays")
    claims["fast"] = report("POL-100-200", "GLASS", 1450, "Windscreen cracked by a stone", "estimate-glass.pdf", GOOD_ACCOUNT)
    claims["rjct"] = report("POL-100-200", "GLASS", 1450, "Windscreen cracked by a stone", "estimate-glass.pdf", CLOSED_ACCOUNT)
    for name in ["glass1", "glass2", "glass3", "glass4"]:
        # the same amount as the sample estimate: fast track, no adjuster; no bank account, so the payout waits for one
        claims[name] = report("POL-100-200", "GLASS", 1450, "Windscreen cracked", "estimate-glass.pdf")
        time.sleep(1.5)
    claims["four"] = report("POL-300-400", "COLLISION", 18500, "Rear-ended at traffic lights", "estimate-collision.pdf")
    claims["appr"] = report("POL-300-400", "COLLISION", 42000, "Side impact at a junction")
    claims["theft"] = report("POL-100-200", "THEFT", 30000, "Car stolen from a car park")
    claims["frau"] = report("POL-300-400", "THEFT", 60000, "Car stolen from a car park")
    log(f"  claims: {claims}")

    c8_complete(claims["four"], "assess-claim", "anna", {"decision": "APPROVE", "approvedCostPln": 18500, "comment": "Rear bumper and boot"})
    c8_complete(claims["four"], "confirm-assessment", "piotr", {"confirmation": "CONFIRM", "confirmationComment": "Agreed"})
    c8_complete(claims["frau"], "investigate-claim", "tomasz",
                {"investigationResult": "CONFIRMED", "investigationNotes": "Same car reported stolen twice"}, process="fraud-check")
    appraisal(claims["appr"], 39000)
    c8_complete(claims["appr"], "assess-claim", "anna", {"decision": "APPROVE", "approvedCostPln": 39000, "comment": "As appraised"})
    wait_for("four-eyes of the appraisal claim", lambda: c8_task(claims["appr"], "confirm-assessment") or c7_task(claims["appr"], "collect-bank-details"), timeout=60)
    if c8_task(claims["appr"], "confirm-assessment"):
        c8_complete(claims["appr"], "confirm-assessment", "piotr", {"confirmation": "CONFIRM", "confirmationComment": "Agreed"})

    # Camunda 7 treasury: one payout paid, the appraisal one gets its account and waits for approval
    c7_complete(claims["glass1"], "collect-bank-details", {"bankAccount": NEW_ACCOUNTS[1]})
    c7_complete(claims["appr"], "collect-bank-details", {"bankAccount": NEW_ACCOUNTS[2]})
    wait_for("payout above 20,000 PLN at Approve payout", lambda: c7_waiting("approve-payout") >= 1, timeout=60)
    wait_for("the rejected transfer back at Collect bank details", lambda: c7_task(claims["rjct"], "collect-bank-details"), timeout=60)
    wait_for("all payouts waiting in Camunda 7", lambda: c7_waiting("collect-bank-details") >= 5, timeout=90)
    time.sleep(3)
    p["end"] = now_ms()

    # 2 — the cutover
    p = phase("cutover")
    log("Phase 2: cutover — scripts/migrate-payments.sh")
    sh("scripts/migrate-payments.sh")
    p["end"] = now_ms()

    # 3 — after: Camunda 8 pays, the migrated payouts included
    p = phase("after")
    log("Phase 3: Camunda 8 pays")
    c8_complete(claims["appr"], "approve-payout", "marta", {"approved": True}, process="payment")
    c8_complete(claims["rjct"], "collect-bank-details", "marta", {"bankAccount": NEW_ACCOUNTS[0]}, process="payment")
    c8_complete(claims["glass2"], "collect-bank-details", "marta", {"bankAccount": NEW_ACCOUNTS[3]}, process="payment")
    claims["post"] = report("POL-100-200", "GLASS", 1400, "Windscreen cracked after the cutover", "estimate-glass.pdf", GOOD_ACCOUNT)
    wait_for("the post-cutover claim paid", lambda: any(
        e["claimNumber"] == claims["post"] for e in psql("payments", "SELECT claim_number AS \"claimNumber\" FROM ledger_entry")), timeout=90)
    time.sleep(5)
    p["end"] = now_ms()

    # 4 — faults, on purpose
    p = phase("faults")
    log("Phase 4: faults, on purpose")
    faults_phase(claims, faults)
    time.sleep(3)
    p["end"] = now_ms()
    return phases, claims, faults


# ---- collecting -----------------------------------------------------------------------------------------------

def ms(value: str | None) -> int | None:
    if not value:
        return None
    text = value.replace("Z", "+00:00")
    moment = datetime.fromisoformat(text)
    if moment.tzinfo is None:
        moment = moment.replace(tzinfo=timezone.utc)
    return int(moment.timestamp() * 1000)


def c8_search(path: str, body: dict) -> list[dict]:
    items, after = [], None
    while True:
        page = {"limit": 500, **({"after": after} if after else {})}
        found = http("POST", f"{C8}{path}", {**body, "page": page}, user="demo")
        items += found.get("items", [])
        after = (found.get("page") or {}).get("endCursor")
        if not after or len(found.get("items", [])) < 500:
            return items


def collect_c8() -> tuple[list[dict], list[dict]]:
    instances, steps = [], []
    for process in ("claim-handling", "payment", "expert-appraisal", "fraud-check"):
        for pi in c8_search("/v2/process-instances/search", {"filter": {"processDefinitionId": process}}):
            key = pi["processInstanceKey"]
            variables = {v["name"]: v.get("value") for v in c8_search(
                "/v2/variables/search", {"filter": {"processInstanceKey": key, "scopeKey": key}})}
            claim = json.loads(variables["claimNumber"]) if variables.get("claimNumber") else None
            legacy = json.loads(variables["legacyId"]) if variables.get("legacyId") not in (None, "null") else None
            instances.append({"id": f"c8:{key}", "engine": "c8", "process": process, "claim": claim,
                              "start": ms(pi.get("startDate")), "end": ms(pi.get("endDate")), "state": pi.get("state"),
                              "legacyId": legacy})
            for el in c8_search("/v2/element-instances/search", {"filter": {"processInstanceKey": key}}):
                if el.get("type") in ("PROCESS", "SEQUENCE_FLOW"):
                    continue
                steps.append({"instance": f"c8:{key}", "element": el["elementId"], "type": el.get("type"),
                              "start": ms(el.get("startDate")), "end": ms(el.get("endDate"))})
    return instances, steps


def collect_c7() -> tuple[list[dict], list[dict]]:
    instances = [{"id": f"c7:{r['id']}", "engine": "c7", "process": "payment", "claim": r["claim"],
                  "start": ms(r["start"]), "end": ms(r["end"]), "state": r["state"]}
                 for r in psql("payments", "SELECT id_ AS id, business_key_ AS claim, start_time_ AS start, end_time_ AS \"end\", "
                                            "state_ AS state FROM act_hi_procinst WHERE proc_def_key_ = 'payment'")]
    steps = [{"instance": f"c7:{r['instance']}", "element": r["element"], "type": r["type"],
              "start": ms(r["start"]), "end": ms(r["end"])}
             for r in psql("payments", "SELECT proc_inst_id_ AS instance, act_id_ AS element, act_type_ AS type, "
                                        "start_time_ AS start, end_time_ AS \"end\" FROM act_hi_actinst")]
    return instances, steps


def collect_kafka() -> list[dict]:
    records = []
    for topic in ("claims.events", "payments.events"):
        out = compose("exec", "-T", "kafka", "/opt/kafka/bin/kafka-console-consumer.sh", "--bootstrap-server",
                      "localhost:9092", "--topic", topic, "--from-beginning", "--timeout-ms", "6000",
                      "--property", "print.timestamp=true", "--property", "print.key=true",
                      "--property", "print.headers=true", check=False, quiet=True)
        for line in out.splitlines():
            parts = line.split("\t", 3)
            if len(parts) < 4 or not parts[0].startswith("CreateTime:"):
                continue
            headers = dict(h.split(":", 1) for h in parts[1].split(",") if ":" in h)
            try:
                payload = json.loads(parts[3])
            except json.JSONDecodeError:
                payload = {}
            records.append({"topic": topic, "at": int(parts[0].split(":")[1]), "key": parts[2],
                            "type": headers.get("eventType") or payload.get("eventType"),
                            "eventId": headers.get("eventId"), "payload": payload})
    return sorted(records, key=lambda r: r["at"])


def collect() -> dict:
    c7_instances, c7_steps = collect_c7()
    c8_instances, c8_steps = collect_c8()
    ledger = [{**r, "at": ms(r["at"])} for r in psql("payments",
              "SELECT claim_number AS claim, payment_id AS \"paymentId\", payment_attempt AS attempt, kind, "
              "amount_minor AS \"amountMinor\", job_key AS \"jobKey\", created_at AS at FROM ledger_entry ORDER BY id")]
    mapping = psql("payments", "SELECT * FROM migration_mapping") if psql(
        "payments", "SELECT 1 AS x FROM information_schema.tables WHERE table_name = 'migration_mapping'") else []
    models = {
        "c7Payment": (ROOT / "payment-service/src/main/resources/bpmn/payment.bpmn").read_text(),
        "c8Payment": (ROOT / "payment-service-c8/src/main/resources/bpmn/payment.bpmn").read_text(),
        "claim": (ROOT / "claims-service/src/main/resources/bpmn/claim-handling.bpmn").read_text(),
    }
    return {"instances": c7_instances + c8_instances, "steps": c7_steps + c8_steps, "kafka": collect_kafka(),
            "ledger": ledger, "migrationMapping": mapping, "models": models}


def main() -> None:
    log(f"Fresh run in Compose project {PROJECT}")
    compose("--profile", "app", "--profile", "migrated", "down", "-v", "--remove-orphans", check=False, quiet=True)
    compose("--profile", "app", "up", "-d", "--build", "--wait", quiet=True)
    wait_for("claims API", lambda: http("GET", f"{CLAIMS_API}/actuator/health"), timeout=120)
    started = now_ms()
    phases, claims, faults = scenario()
    log("Collecting")
    recording = {"meta": {"recordedAt": datetime.now(timezone.utc).isoformat(timespec="seconds"), "start": started,
                          "end": now_ms(), "camunda7": "7.24", "camunda8": "8.10", "dataMigrator": "8.10.3"},
                 "phases": phases, "claims": claims, "faults": faults,
                 "bank": http("GET", f"{PAYMENTS_C8}/demo/bank/requests") or [], **collect()}
    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text(json.dumps(recording, ensure_ascii=False, indent=1))
    log(f"Wrote {OUT.relative_to(ROOT)}: {len(recording['instances'])} instances, {len(recording['steps'])} steps, "
        f"{len(recording['kafka'])} Kafka records, {len(recording['ledger'])} ledger rows")
    if "--keep" not in sys.argv:
        compose("--profile", "app", "--profile", "migrated", "down", "-v", check=False, quiet=True)


if __name__ == "__main__":
    main()
