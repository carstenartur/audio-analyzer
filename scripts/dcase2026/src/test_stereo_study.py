import tempfile
import unittest
from pathlib import Path

import numpy as np

from stereo_data import partition
from stereo_features import describe, perturb, pool
from stereo_model import fit, PRIMARY, ORIG, SYN, TRAIN, VALID, AUDIT, criterion
from stereo_study import ground_truth


class StereoStudyTest(unittest.TestCase):
    def test_partition(self):
        names = [f"section_00_source_train_normal_{i}.wav" for i in range(990)]
        names += [f"section_00_target_train_normal_{i}.wav" for i in range(10)]
        names += [f"section_00_{i:04d}.wav" for i in range(200)]
        self.assertEqual(partition(names)[990:], names[990:])
        with self.assertRaises(ValueError):
            partition(names[:-1] + names[-2:-1])

    def test_join_by_basename(self):
        names = [f"{i:04d}.wav" for i in range(200)]
        with tempfile.TemporaryDirectory() as root:
            data = Path(root) / "ground_truth_data"
            data.mkdir()
            path = data / "ground_truth_M_section_00_test.csv"
            path.write_text("".join(f"{names[i]},{i%2}\n" for i in range(199, -1, -1)))
            actual = ground_truth(Path(root), "M", "data", names)
            np.testing.assert_array_equal(actual, np.arange(200) % 2)
            with self.assertRaises(ValueError):
                ground_truth(Path(root), "M", "data", names[:-1])

    def test_faults_and_stereo(self):
        rng = np.random.default_rng(42)
        x = rng.normal(size=(2, 32000)).astype("f") * .05
        for kind in range(6):
            y = perturb(x, kind, rng)
            self.assertTrue(np.all(np.linalg.norm(x - y, axis=1) > 0))
            self.assertTrue(all(np.isfinite(v).all() for v in describe(y).values()))
        self.assertFalse(np.allclose(describe(x)["ratio"], describe(x[::-1])["ratio"]))

    def test_local_weight(self):
        z = np.zeros((12, 16, 4))
        z[-1, 3] = 4
        self.assertGreater(pool(z, 4)[3, 0], pool(z, 0)[3, 0])
        self.assertFalse(pool(z, 4)[4].any())

    def test_separation(self):
        rng = np.random.default_rng(42)
        s = rng.normal(size=1488)
        objective = criterion(s, VALID)
        self.assertFalse(set(ORIG[TRAIN]) & set(ORIG[VALID]))
        s[ORIG[AUDIT]] *= 100
        s[SYN[AUDIT]] *= 100
        s[1000:1200] *= 100
        self.assertEqual(objective, criterion(s, VALID))

    def test_whole_fit_query_isolation(self):
        rng = np.random.default_rng(42)
        arrays = {k: rng.normal(size=(1488, 24)).astype("f")
                  for k in ("near", "ratio", "transfer", "detail", "envelope")}
        for k in ("mean", "rdp", "context"):
            arrays[k] = rng.normal(size=(1488, 16, 6)).astype("f")
        rows = [{k: a[i] for k, a in arrays.items()} for i in range(1488)]
        with tempfile.TemporaryDirectory() as root:
            name = str(Path(root) / "study")
            first, cuts, meta = fit(rows, name)
            for x in rows[1199].values():
                x[:] = 30
            second, cuts2, meta2 = fit(rows, name)
            self.assertEqual(cuts, cuts2)
            self.assertEqual(meta, meta2)
            self.assertEqual(len(first[PRIMARY]), 200)
            for k, v in first.items():
                np.testing.assert_allclose(v[:-1], second[k][:-1], rtol=1e-5, atol=1e-5)
