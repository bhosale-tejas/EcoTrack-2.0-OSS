"""Read-only MySQL boundary regression for the Community article visibility predicate."""
from pathlib import Path
import re
from readiness import mysql

source = next(Path("services/community-service/src/main").rglob("Review.java")).read_text()
predicate = re.search(r'"(WHERE publish_at[^"]+)"', source)[1]


def revision(at, condition):
    # Freeze only this test connection's clock. CTE shadows the real table.
    return mysql("community", f"""
        SET time_zone='+00:00';
        SET timestamp=1798629100.{at};
        WITH article_revision AS (
            SELECT 1 article_ref, 1 revision, FROM_UNIXTIME(1798629099.000000) publish_at
            UNION ALL SELECT 1, 2, FROM_UNIXTIME(1798629100.349009)
            UNION ALL SELECT 1, 3, NULL
        )
        SELECT revision FROM article_revision a {condition};
    """)


for instant, expected in [("349008", "1"), ("349009", "2"), ("560000", "2")]:
    assert revision(instant, predicate) == expected, instant
print("Publication before, at and after the microsecond boundary passed")
