import unittest
import runpy
from unittest.mock import patch
import readiness as r


class Gates(unittest.TestCase):
    def test_topology(self):
        ex = {(x + ".events", "topic", "true") for x in r.ROUTES}
        qs = {(q, "true", "0", "0") for q in r.QUEUES}
        self.assertEqual(len(r.BINDINGS), 17)
        self.assertFalse(r.topology(ex, qs, r.BINDINGS))
        for edge in r.BINDINGS:
            self.assertTrue(r.topology(ex, qs, r.BINDINGS - {edge}))
        for x in ex:
            self.assertTrue(r.topology(ex - {x}, qs, r.BINDINGS))
        self.assertTrue(r.topology(ex, set(), r.BINDINGS))
        self.assertTrue(
            r.topology(
                ex, qs, r.BINDINGS | {("identity.events", "reward.verified", "#")}
            )
        )

    def test_retry_visibility(self):
        with patch.object(r, "mysql", side_effect=["1 1 100", "0 0 0"]):
            self.assertEqual(r.outbox("commerce"), (1, 1, 100))
            self.assertEqual(r.outbox("commerce"), (0, 0, 0))

    def test_snapshot(self):
        g = runpy.run_path("scripts/reconcile-analytics.py")["stable"].__globals__
        with patch.dict(g, compare=lambda: None):
            for records in [
                [["1", "0", "0"]],
                [["0", "35", "1"]],
                [["0", "NULL", "1"]],
            ]:
                g["query"] = lambda owner, q: (
                    records if owner == "analytics" else [["1", "0", "now"]]
                )
                with self.assertRaises(ValueError):
                    g["stable"]()
            g["query"] = lambda *a: [["1", "1", "now"]]
            with self.assertRaises(ValueError):
                g["stable"]()
            marks = iter([1, 2, 3, 3])
            g["watermark"] = lambda: next(marks)
            with self.assertRaises(ValueError):
                g["stable"]()
            g["stable"]()


if __name__ == "__main__":
    unittest.main()
