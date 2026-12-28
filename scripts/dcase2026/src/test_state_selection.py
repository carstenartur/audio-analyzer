import json
import unittest
from unittest.mock import patch

import numpy as np

from state_selection import NAMES, TRACK, apply, learn, normal_loss


class StateSelectionTest(unittest.TestCase):
    def setUp(self):
        rng = np.random.default_rng(42)
        self.x = rng.normal(size=(1000, 4))
        self.s = rng.normal(size=(1000, 6))

    def test_refuses_queries_in_training(self):
        with self.assertRaises(ValueError):
            learn(np.ones((1200, 4)), np.ones((1200, 6)), "bad")

    def test_audit_set_cannot_change_policy(self):
        def fake(tasks, fit, end, name):
            self.assertEqual((fit, end), (180, 240))
            self.assertTrue(
                all(x.shape == (240, 4) and len(y) == 240 for x, y in tasks)
            )
            return np.zeros((240, 6))

        with patch("state_selection.search", fake):
            a = learn(self.x, self.s, "normal")
            self.x[940:990] *= 100
            self.s[940:990] *= -100
            b = learn(self.x, self.s, "normal")
        self.assertEqual(a, b)
        self.assertEqual(sum(r["count"] for r in a["choices"]), 240)

    def test_query_isolation_and_reference(self):
        with patch("state_selection.search", return_value=np.zeros((240, 6))):
            policy = json.loads(json.dumps(learn(self.x, self.s, "normal")))
        states, chosen, v = apply(policy, self.x, self.s)
        np.testing.assert_array_equal(v[:, 0], self.s[:, TRACK])
        np.testing.assert_array_equal(v[:, 1], self.s[np.arange(1000), chosen[:, 0]])
        np.testing.assert_array_equal(
            chosen[:, 0], [NAMES.index(policy["choices"][k]["method"]) for k in states]
        )
        self.x[-1] *= 100
        self.s[-1] *= 100
        _, _, new = apply(policy, self.x, self.s)
        np.testing.assert_array_equal(new[:-1], v[:-1])

    def test_formula_predictions_change_winner(self):
        self.s[:] = self.s[:, 0, None]
        with patch(
            "state_selection.search", return_value=np.zeros((240, 6))
        ) as predict:
            a = learn(self.x, self.s, "normal")
            predict.return_value[:, 3] = -4.0
            b = learn(self.x, self.s, "normal")
        self.assertTrue(all(row["method"] == NAMES[0] for row in a["choices"]))
        self.assertTrue(all(row["method"] == NAMES[3] for row in b["choices"]))

    def test_penalty(self):
        x = np.array([-5.0, 0.0, 1.0, 2.0, 4.0, 100.0])
        np.testing.assert_allclose(normal_loss(x, 0, 1), [0, 0, 1, 2.25, 10.25, 10.25])


if __name__ == "__main__":
    unittest.main()
