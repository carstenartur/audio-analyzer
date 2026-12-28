import unittest

import numpy as np

from methods import norm
from multi_search import relations
from multitone import FRAME, analyse, follow, roots, spatial


class MultiTest(unittest.TestCase):
    def test_disjoint_families(self):
        p = np.ones((20, 1025))
        for k in (19, 67, 113):
            p[:, k * np.arange(1, 5)] = [200, 90, 50, 40]
        np.testing.assert_array_equal(np.sort(roots(p)), [19, 67, 113])

    def test_ridge_moves(self):
        p = np.ones((40, 1025))
        p[np.arange(40), np.repeat(np.arange(19, 24), 8)] = 200
        traced = follow(p, np.array([21]))[:, 0]
        self.assertAlmostEqual(traced[0], 19)
        self.assertAlmostEqual(traced[-1], 23)
        self.assertTrue(np.all(np.diff(traced) >= -1e-8))

    def test_common_path(self):
        rng = np.random.default_rng(42)
        x = rng.normal(size=(30, FRAME))
        f = np.fft.rfft(np.stack([np.roll(x, 7, axis=1) * 0.5, x]))
        model = spatial(f, abs(f) ** 2)
        self.assertEqual(model[0], 7)
        np.testing.assert_allclose(model[2:34], 1, atol=1e-7)
        np.testing.assert_allclose(model[66:98], np.log1p(0.5), atol=1e-7)

    def test_signal_and_channel_validation(self):
        rng = np.random.default_rng(43)
        x = rng.integers(-10000, 10000, size=(20 * FRAME, 2), dtype="<i2")
        features, stats = analyse(x.tobytes())
        self.assertEqual(stats[0], 20)
        self.assertEqual(len(features), 6)
        self.assertTrue(all(np.isfinite(v).all() for v in features))
        with self.assertRaises(ValueError):
            analyse(x[:, [0, 0]].tobytes())

    def test_query_isolation(self):
        rng = np.random.default_rng(42)
        data = [rng.normal(size=(1200, d)) for d in [18, 15, 45, 54, 194, 130]]
        a = relations([norm(x, 550) for x in data])
        for x in data:
            x[-1] *= 100
        b = relations([norm(x, 550) for x in data])
        self.assertEqual(len(a), 18)
        for (x, y), (xx, yy) in zip(a, b, strict=True):
            np.testing.assert_array_equal(x[:-1], xx[:-1])
            np.testing.assert_array_equal(y[:-1], yy[:-1])


if __name__ == "__main__":
    unittest.main()
