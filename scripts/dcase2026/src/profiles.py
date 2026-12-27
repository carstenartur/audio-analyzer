import struct
import subprocess

import numpy as np
from scipy.fft import rfft


def encode(data):
    x, y = np.frombuffer(data, "<i2").reshape(-1, 2).T.astype("f", order="C")
    if len(x) < 16000 or np.array_equal(x, y) or min(x @ x, y @ y) == 0:
        raise ValueError("Two distinct active channels required")
    n = len(x) // 64

    def avg(v):
        return v[: 64 * n].reshape(n, 64).mean(1)

    moments = np.stack([avg(x * x), avg(y * y), avg(x * y)])
    z = np.log((moments[:2] / moments[:2].mean(1, keepdims=True)).clip(1e-7))
    z -= z.mean(1, keepdims=True)
    env = z[0] - z[1]
    f = rfft(z)
    s = rfft(env)
    k = np.arange(round(0.012 * n), round(0.24 * n))
    peak = k[np.argmax(abs(s[k]) + 0.4 * abs(s[2 * k]))]
    header = struct.pack(">iid", n, peak, np.angle(s[peak]) / (2 * np.pi))
    parts = [env, f[0].real, f[0].imag, f[1].real, f[1].imag, moments]
    return header + b"".join(a.astype(">f4").tobytes() for a in parts)


def profiles(records):
    proc = subprocess.run(
        [
            "java",
            "-XX:-UsePerfData",
            "-Xlog:all=warning:stderr",
            "-XX:ActiveProcessorCount=2",
            "-XX:+UseSerialGC",
            "-Xmx192m",
            "-cp",
            "../classes:../libs/*",
            "benchmark.Profiles",
        ],
        input=struct.pack(">i", len(records)) + b"".join(records),
        stdout=subprocess.PIPE,
        check=True,
    )
    values = (
        np.frombuffer(proc.stdout, dtype=">f8").astype(float).reshape(len(records), 85)
    )
    if not np.isfinite(values).all():
        raise ValueError("Invalid envelope statistics")
    return {
        "phase": values[:, :33],
        "cyclic": values[:, 33:65],
        "separated": values[:, 65:],
    }
