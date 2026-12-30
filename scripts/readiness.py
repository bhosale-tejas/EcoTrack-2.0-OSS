"""Read-only release gate for the complete synthetic loopback stack."""

import json
import subprocess
import sys
import urllib.request

ROUTES = {
    "identity": ["Identity.RoleGranted", "Identity.Restricted"],
    "civic": [
        "Complaint.Submitted",
        "Complaint.Assigned",
        "Complaint.Escalated",
        "Complaint.VerifiedClosed",
    ],
    "community": ["Campaign.ParticipationVerified"],
    "carbon": ["Carbon.AssessmentEligible"],
    "commerce": ["Order.Confirmed", "Payment.Verified"],
    "reward": ["Reward.Redeemed"],
}
NOTICES = "Identity.RoleGranted Identity.Restricted Complaint.Submitted Complaint.Assigned Order.Confirmed Campaign.ParticipationVerified Reward.Redeemed".split()
ANALYTICS = "Identity.RoleGranted Complaint.Submitted Complaint.Assigned Complaint.Escalated Complaint.VerifiedClosed Payment.Verified Reward.Redeemed".split()
REWARDS = "Campaign.ParticipationVerified Carbon.AssessmentEligible Complaint.VerifiedClosed".split()
QUEUES = {
    "reward.verified": REWARDS,
    "analytics.inbound": ANALYTICS,
    "notification.inbound": NOTICES,
}
BINDINGS = {
    (name + ".events", q, event + ".v1")
    for name, events in ROUTES.items()
    for q, routes in QUEUES.items()
    for event in events
    if event in routes
}


def mysql(owner, statement):
    if owner not in (
        "identity",
        "civic",
        "community",
        "commerce",
        "carbon",
        "rewards",
        "analytics",
        "notifications",
    ):
        raise ValueError("unknown owner")
    return subprocess.check_output(
        [
            "docker",
            "exec",
            "-i",
            "eco11-mysql-1",
            "sh",
            "-c",
            "MYSQL_PWD=$MYSQL_ROOT_PASSWORD mysql -N -uroot ecotrack_" + owner,
        ],
        input=statement,
        text=True,
        timeout=15,
    ).strip()


def broker(kind, *columns):
    rows = subprocess.check_output(
        [
            "docker",
            "exec",
            "eco11-rabbitmq-1",
            "rabbitmqctl",
            "-q",
            "list_" + kind,
            "-p",
            "foundation",
            *columns,
        ],
        text=True,
        timeout=45,
    )
    return {tuple(line.split("\t")) for line in rows.splitlines()}


def topology(exchanges, queues, bindings):
    failures = []
    for name in ROUTES:
        if (name + ".events", "topic", "true") not in exchanges:
            failures.append("exchange " + name)
    for name in QUEUES:
        if (name, "true", "0", "0") not in queues:
            failures.append("missing, non-durable or busy queue " + name)
    actual = {b for b in bindings if len(b) == 3 and b[0] and b[1] in QUEUES}
    failures.extend(
        "unexpected or missing binding " + str(b) for b in sorted(actual ^ BINDINGS)
    )
    return failures


def outbox(owner):
    row = mysql(
        owner,
        """SELECT COUNT(*),COUNT(IF(attempts>=5,1,NULL)),
        COALESCE(TIMESTAMPDIFF(SECOND,MIN(created_at),UTC_TIMESTAMP()),0)
        FROM outbox WHERE sent_at IS NULL""",
    )
    pending, exhausted, oldest = map(int, row.split())
    print(owner, "pending", pending, "exhausted", exhausted, "oldest seconds", oldest)
    return pending, exhausted, oldest


def check():
    failures = []
    for port in range(9080, 9090):
        try:
            with urllib.request.urlopen(
                f"http://127.0.0.1:{port}/actuator/health/readiness", timeout=6
            ) as r:
                if json.load(r)["status"] != "UP":
                    failures.append(f"readiness {port}")
        except (OSError, ValueError, KeyError):
            failures.append(f"readiness {port}")
    for name in ROUTES:
        owner = "rewards" if name == "reward" else name
        pending, exhausted, _ = outbox(owner)
        if pending or exhausted:
            failures.append("inspect " + owner + " outbox")
    failures.extend(
        topology(
            broker("exchanges", "name", "type", "durable"),
            broker(
                "queues", "name", "durable", "messages_ready", "messages_unacknowledged"
            ),
            broker("bindings", "source_name", "destination_name", "routing_key"),
        )
    )
    if failures:
        sys.exit("\n".join(failures))
    print(
        "Ready: ten applications, six publishers, three drained queues, 17 exact bindings"
    )


if __name__ == "__main__":
    check()
