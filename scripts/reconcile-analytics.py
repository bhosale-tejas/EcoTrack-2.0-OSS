"""Read-only test harness for the disposable local stack. Use a complete synthetic UTC date."""

import datetime
import os
import subprocess
from decimal import Decimal

day = datetime.date.fromisoformat(
    os.environ.get(
        "REPORT_DAY", str(datetime.datetime.now(datetime.timezone.utc).date())
    )
)
end = day + datetime.timedelta(days=1)


def query(owner, sql):
    result = (
        subprocess.check_output(
            [
                "docker",
                "exec",
                "-i",
                "eco11-mysql-1",
                "sh",
                "-c",
                "MYSQL_PWD=$MYSQL_ROOT_PASSWORD mysql -N -uroot ecotrack_" + owner,
            ],
            input=("SET time_zone='+00:00';" + sql).encode(),
        )
        .decode()
        .splitlines()
    )
    return [line.split("\t") for line in result]


def interval(field):
    return f"{field}>='{day}' AND {field}<'{end}'"


def aggregate(owner, sql):
    return {k: Decimal(v) for k, v in query(owner, sql)}


def reconcile(metric, owner, source):
    expected = aggregate(owner, source)
    observed = aggregate(
        "analytics",
        f"SELECT dimension_key,SUM(amount) FROM projection WHERE metric='{metric}' AND (metric<>'performance' OR dimension_key<>'unknown') AND bucket='{day}' GROUP BY dimension_key",
    )
    if observed != expected:
        raise ValueError(metric + " differs from source or coverage is incomplete")
    results.append(
        (day, metric, sum(expected.values()), "across", len(expected), "buckets")
    )


def watermark():
    marks = []
    for owner in ("identity", "civic", "commerce", "rewards"):
        row = query(
            owner,
            "SELECT COUNT(*),COUNT(IF(sent_at IS NULL,1,NULL)),MAX(created_at) FROM outbox",
        )[0]
        if row[1] != "0":
            raise ValueError(owner + " has pending publication")
        marks.append(row)
    status = query(
        "analytics",
        "SELECT (SELECT COUNT(*) FROM rejection),TIMESTAMPDIFF(SECOND,checked,UTC_TIMESTAMP()),(SELECT COUNT(*) FROM checkpoint) FROM freshness WHERE id=1",
    )
    if (
        not status
        or status[0][0] != "0"
        or not status[0][1].isdigit()
        or int(status[0][1]) >= 30
    ):
        raise ValueError("stale or rejected analytics input")
    return marks, status[0][2]


results = []


def compare():
    reconcile(
        "trends",
        "civic",
        "SELECT CONCAT('cell_',FLOOR(latitude),'_',FLOOR(longitude)),COUNT(*) FROM complaint WHERE "
        + interval("created_at")
        + " GROUP BY 1",
    )
    reconcile(
        "performance",
        "civic",
        "SELECT CONCAT('worker_',LEFT(SHA2(a.worker_id,256),16)),COUNT(DISTINCT a.complaint_id) FROM assignment a JOIN resolution r ON a.id=r.assignment_id JOIN transition_log t ON a.complaint_id=t.complaint_id WHERE r.state='VERIFIED' AND t.next_state='CLOSED' AND "
        + interval("t.created_at")
        + " GROUP BY 1",
    )
    reconcile(
        "captures",
        "commerce",
        "SELECT 'all',SUM(amount) FROM payment WHERE "
        + interval("captured")
        + " GROUP BY 1",
    )
    for metric, owner, event in [
        ("assignments", "civic", "Complaint.Assigned.v1"),
        ("escalations", "civic", "Complaint.Escalated.v1"),
        ("redemptions", "rewards", "Reward.Redeemed.v1"),
    ]:
        reconcile(
            metric,
            owner,
            "SELECT 'all',COUNT(*) FROM outbox WHERE event_type='"
            + event
            + "' AND "
            + interval("created_at")
            + " GROUP BY 1",
        )
    reconcile(
        "grants",
        "identity",
        "SELECT JSON_UNQUOTE(JSON_EXTRACT(payload,'$.data.role')),COUNT(*) FROM outbox WHERE event_type='Identity.RoleGranted.v1' AND "
        + interval("created_at")
        + " GROUP BY 1",
    )


def stable():
    results.clear()
    before = watermark()
    compare()
    if watermark() != before:
        raise ValueError("publication changed during reconciliation")


if __name__ == "__main__":
    import time

    for attempt in range(3):
        try:
            stable()
            break
        except ValueError as error:
            print("Unverified snapshot", attempt + 1, str(error))
            if attempt == 2:
                raise
            time.sleep(4)
    for result in results:
        print(*result)
