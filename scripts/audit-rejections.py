"""Read-only synthetic incident review. Never emit payloads or queue a redrive."""

import base64, hashlib, json, uuid
from readiness import mysql


def audit():
    records = mysql(
        "rewards", "SELECT digest,attempts,reason,payload FROM rejected ORDER BY digest"
    )
    print("Audit fingerprint", hashlib.sha256(records.encode()).hexdigest())
    for row in records.splitlines():
        digest, tries, reason, text = row.split("\t")
        raw = base64.b64decode(text, validate=True)
        assert hashlib.sha256(raw).hexdigest() == digest
        body = json.loads(raw)
        owner, kind = {
            "Complaint.VerifiedClosed.v1": ("civic", "CIVIC"),
            "Carbon.AssessmentEligible.v1": ("carbon", "CARBON"),
        }[body["type"]]
        eid = uuid.UUID(body["eventId"]).hex
        owner_id = uuid.UUID(body["data"]["citizenId"]).hex
        source = kind + "/" + str(uuid.UUID(body["aggregateId"]))
        producer = mysql(
            owner, f"SELECT SHA2(payload,256) FROM outbox WHERE id=0x{eid}"
        )
        result = mysql(
            "rewards",
            f"""SELECT outcome,xp,points,HEX(citizen)=UPPER('{owner_id}')
          FROM inbox i JOIN ledger l ON l.source_key=i.source_key JOIN wallet w ON w.id=l.wallet_id
          WHERE i.event_id=0x{eid} AND i.source_key='{source}'""",
        )
        print(
            digest[:12],
            kind,
            tries,
            reason,
            "source match",
            producer == digest,
            "award",
            result if result.count("\t") == 3 else "inspect",
        )
        assert (
            producer == digest
            and result.startswith("ACCEPTED\t")
            and result.endswith("\t1")
            and result.count("\t") == 3
        )
    print(len(records.splitlines()), "matched")


if __name__ == "__main__":
    if not __debug__:
        raise SystemExit("Assertions required")
    audit()
