import tempfile
import unittest
from pathlib import Path

import numpy as np

from benchmark import order, sequence
from methods import conditional_scores, search, transition
from profiles import encode, profiles
from score import metrics


class TestBenchmark(unittest.TestCase):
    def test_rate(self):
        t = np.arange(160000) / 16000
        x = np.column_stack(
            [
                (1 + 0.5 * np.cos(2 * np.pi * 10 * t))
                * 12000
                * np.cos(2 * np.pi * 1000 * t),
                8000 * np.cos(2 * np.pi * 2000 * t),
            ]
        )
        out = profiles([encode(x.astype("<i2").tobytes())])
        self.assertEqual(out["phase"][0, 0], 10)
        self.assertTrue(np.all(out["cyclic"] <= 1 + 1e-12))

    def test_isolation(self):
        rng = np.random.default_rng(42)
        seq = rng.normal(size=(1002, 2, 32, 32)).astype("f")
        aux = rng.normal(size=(1002, 4))
        a = conditional_scores(seq, [aux])
        seq[-1] *= 50
        aux[-1] *= 50
        b = conditional_scores(seq, [aux])
        np.testing.assert_array_equal(a[:-1], b[:-1])

    def test_channels(self):
        x = np.random.default_rng(42).integers(-1000, 1000, (160000, 2), dtype="<i2")
        self.assertEqual(sequence(x.tobytes()).shape, (2, 32, 32))
        self.assertEqual(profiles([encode(x.tobytes())])["separated"].shape, (1, 20))
        with self.assertRaises(ValueError):
            encode(x[:, [0, 0]].tobytes())

    def test_mask(self):
        z = np.zeros((2, 32, 4))
        z[0, 2, :] = 3
        x, y = transition(z, 0, True)
        np.testing.assert_array_equal(x[0], np.zeros(4))
        self.assertEqual(y[0], 3)

    def test_bad_inventory(self):
        with self.assertRaises(ValueError):
            order(["bad"] * 1200)

    def test_metric(self):
        y = np.array([False, False, True, True])
        source = np.array([False, True, False, True])
        self.assertEqual(metrics(y, source, y), [1, 1, 1])

    def test_regelsuche_partition(self):
        x = np.linspace(-1, 1, 100)[:, None]
        y = x[:, 0] ** 2
        with tempfile.TemporaryDirectory() as tmp:
            p = str(Path(tmp) / "rules")
            a = search([(x, y)], 55, 70, p)
            y[70:] += 10
            b = search([(x, y)], 55, 70, p)
            np.testing.assert_array_equal(a, b)
            np.testing.assert_allclose(a[:, 0], x[:, 0] ** 2, atol=1e-5)


if __name__ == "__main__":
    unittest.main()
