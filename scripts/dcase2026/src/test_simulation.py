import unittest
from unittest.mock import patch

import numpy as np

from fault_search import model
from simulate import FAULTS, bands, describe, simulate


class TestSimulation(unittest.TestCase):
    def test_microphones(self):
        x = np.random.default_rng(42).integers(-1000, 1000, (160000, 2), dtype="<i2")
        p = bands(x.tobytes())
        self.assertEqual(p.shape, (2, 156, 64))
        self.assertEqual(describe(p).shape, (8, 64))
        with self.assertRaises(ValueError):
            bands(x[:, [0, 0]].tobytes())

    def test_changes_are_paired_and_local(self):
        p = np.ones((2, 156, 64), dtype="f")
        for k in FAULTS:
            q = simulate(p, k, np.random.default_rng(11))
            np.testing.assert_array_equal(q, simulate(p, k, np.random.default_rng(11)))
            self.assertTrue(np.all(q > 0))
            self.assertTrue(np.any(q != p))
            a, b = np.log(q)
            self.assertTrue(np.all(a * b >= 0))
            self.assertGreater(np.linalg.norm(a), np.linalg.norm(b))
        self.assertTrue(np.all(p == 1))

    def test_test_and_audit_rows_do_not_enter_fit_or_selection(self):
        rng = np.random.default_rng(42)
        orig = rng.standard_normal((1200, 8, 64), dtype="f")
        fake = rng.standard_normal((1000, 6, 8, 64), dtype="f")
        histories = []

        def record(tasks, fit, end, name):
            self.assertEqual((fit, end), (1400, 1700))
            histories.append(np.stack([np.c_[x[:end], y[:end]] for x, y in tasks]))
            return np.column_stack([x[:, 0] for x, y in tasks])

        with patch("fault_search.search", record):
            a, _ = model(orig, fake, "test")
            orig[1199] *= 20
            orig[841:990] *= 30
            fake[841:990] *= 40
            b, _ = model(orig, fake, "test")
        np.testing.assert_array_equal(histories[0], histories[1])
        np.testing.assert_array_equal(a[:-1], b[:-1])


if __name__ == "__main__":
    unittest.main()
