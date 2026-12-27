import unittest

import numpy as np

from dynamics import FAULTS, describe, perturb
from tracks import DT, FRAME, RATE, fit, translate


class DynamicsTest(unittest.TestCase):
    def setUp(self):
        self.p = np.ones((2, 2, 2, 78, 3))
        self.p[..., 1] = 0
        self.hz = np.array([250.0, 500.0])

    def test_exact_carrier_and_microphone_phase(self):
        t = np.arange(12 * FRAME) / RATE
        samples = np.stack(
            [
                0.45 * np.cos(2 * np.pi * 500 * t + d)
                + 0.12 * np.cos(2 * np.pi * 1000 * t + 0.2)
                for d in (0.0, 0.4)
            ],
            axis=1,
        )
        batch = translate((samples * 32768).astype("<i2").tobytes())
        p = fit([batch])[0]
        self.assertAlmostEqual(batch[0], 500, delta=0.03)
        np.testing.assert_allclose(p[0, :, :, 0], 0.45, atol=0.0002)
        np.testing.assert_allclose(p[1, :, :, 0], 0.12, atol=0.0002)
        np.testing.assert_allclose(p[0, 1, :, 1] - p[0, 0, :, 1], 0.4, atol=0.0002)

    def test_interventions(self):
        for kind in FAULTS:
            q = perturb(self.p, self.hz, kind, np.random.default_rng(42))
            np.testing.assert_array_equal(q[..., 2], self.p[..., 2])
            self.assertTrue(np.all(q[..., 0] >= 0))
            self.assertTrue(np.isfinite(describe(q, self.hz)).all())
            self.assertGreater(np.max(abs(q - self.p)), 0.01)
            if kind in ("phase_slip", "delay_drift", "speed_ripple"):
                np.testing.assert_array_equal(q[..., 0], self.p[..., 0])
            if kind == "delay_drift":
                np.testing.assert_array_equal(q[:, :, 0], self.p[:, :, 0])
                np.testing.assert_allclose(q[:, 1, 1, :, 1], 2 * q[:, 0, 1, :, 1])
            if kind in ("speed_ripple", "load_cycle"):
                np.testing.assert_allclose(q[:, 1, :, :, 1], 2 * q[:, 0, :, :, 1])
        self.assertTrue(np.all(self.p[..., 1] == 0))

    def test_phase_wrap_and_batch_independence(self):
        q = perturb(self.p, self.hz, "speed_ripple", np.random.default_rng(11))
        reference = describe(q, self.hz)
        q[..., 1] += 2 * np.pi
        np.testing.assert_allclose(reference, describe(q, self.hz), atol=1e-10)
        q[1] *= 10
        np.testing.assert_allclose(reference[0], describe(q, self.hz)[0], atol=1e-10)

    def test_band_translation(self):
        # Off-grid carrier has the same inter-frame phase advance in both channels.
        t = np.arange(32 * FRAME) / RATE
        freq = 501.5
        samples = np.stack(
            [0.4 * np.cos(2 * np.pi * freq * t + d) for d in (0.1, 0.6)], axis=1
        )
        batch = translate((samples * 32768).astype("<i2").tobytes())
        p = fit([batch])[0]
        step = np.angle(
            np.exp(1j * (np.diff(p[0, :, :, 1], axis=1) - 2 * np.pi * freq * DT))
        )
        self.assertLess(abs(step).max(), 0.03)


if __name__ == "__main__":
    unittest.main()
