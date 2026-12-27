import tempfile
import unittest
from pathlib import Path

import numpy as np

from benchmark import order, sequence
from envelopes import blocks, describe
from methods import search, transition
from score import metrics


class TestBenchmark(unittest.TestCase):
    def test_rate(self):
        x = np.cos(2 * np.pi * 10 * np.arange(2500) / 250)
        p, c, b = describe(np.stack([x, -x, x, x]))
        self.assertEqual(p[0], 10)
        self.assertTrue(np.isfinite(np.r_[p, c, b]).all())

    def test_channels(self):
        x = np.random.default_rng(42).integers(-1000, 1000, (160000, 2), dtype="<i2")
        self.assertEqual(sequence(x.tobytes()).shape, (2, 32, 32))
        self.assertEqual(blocks(x.tobytes()).shape, (4, 2500))
        with self.assertRaises(ValueError):
            blocks(x[:, [0, 0]].tobytes())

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
