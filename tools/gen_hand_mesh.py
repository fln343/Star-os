#!/usr/bin/env python3
"""Builds Star OS's own hand: the grey hand drawn over your tracked hands.

A relaxed open right hand (metres; back of the hand toward +z, fingers along +y, thumb toward -x) is made of
smooth-joined rounded shapes (a signed distance field: tapering fingers, a soft palm with the ball of the thumb,
webbing, the wrist running into the forearm), turned into triangles, given a soft crease shading, and weighted to
20 bones that follow the 21 tracked points (MediaPipe order). The app bends it to your hand on the GPU each frame.

  app/src/main/assets/handmesh/hand.bin

Needs numpy and scikit-image (development only, never on the phone):

  python3 tools/gen_hand_mesh.py

File (little-endian): "SHM1", int32 vertex count, int32 index count, 21 x 3 float32 rest points,
then per vertex 14 float32 (position 3, normal 3, crease shade 1, fade 1, bones 3, weights 3), then uint16 indices.
The bones are listed in HandModel.kt (the same order as SEGS below).
"""
import os
import struct
import numpy as np
from scipy.ndimage import gaussian_filter
from skimage import measure

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
OUT = os.path.join(ROOT, "app", "src", "main", "assets", "handmesh", "hand.bin")

J = np.array([
    [0.000, 0.000, 0.000],
    [-0.022, 0.022, -0.010], [-0.042, 0.044, -0.014], [-0.057, 0.068, -0.013], [-0.067, 0.090, -0.011],
    [-0.026, 0.091, -0.003], [-0.031, 0.131, -0.002], [-0.034, 0.155, -0.002], [-0.036, 0.177, -0.003],
    [-0.006, 0.095, 0.002], [-0.007, 0.139, 0.002], [-0.007, 0.167, 0.001], [-0.007, 0.191, 0.000],
    [0.013, 0.090, 0.000], [0.017, 0.131, 0.000], [0.020, 0.157, -0.001], [0.022, 0.180, -0.002],
    [0.030, 0.079, -0.005], [0.037, 0.111, -0.005], [0.041, 0.130, -0.005], [0.044, 0.149, -0.006],
])
FINGERS = [[1, 2, 3, 4], [5, 6, 7, 8], [9, 10, 11, 12], [13, 14, 15, 16], [17, 18, 19, 20]]
# Fingertips nearly as full as the last joint (a round pad, not a point).
RAD = [[0.0134, 0.0119, 0.0108, 0.0104],
       [0.0106, 0.0098, 0.0090, 0.0087],
       [0.0109, 0.0101, 0.0093, 0.0090],
       [0.0103, 0.0095, 0.0088, 0.0085],
       [0.0092, 0.0085, 0.0078, 0.0076]]
ARM = 0.10
# The body's cross-section along y (metres): half width, half thickness, squareness (2 = oval, higher = flatter
# sides) and middle across, at each height; smoothed between them.
_Y = np.linspace(-0.15, 0.12, 271)
_K = [(-0.15, 0.0310, 0.0195, 2.0, 0.003), (-0.06, 0.0295, 0.0180, 2.0, 0.003), (-0.005, 0.0278, 0.0165, 2.2, 0.002),
      (0.025, 0.0320, 0.0148, 3.2, 0.000), (0.055, 0.0365, 0.0142, 3.6, -0.002), (0.12, 0.0385, 0.0140, 3.6, -0.003)]
def _profile():
    from scipy.ndimage import gaussian_filter1d
    ys = [k[0] for k in _K]
    return [gaussian_filter1d(np.interp(_Y, ys, [k[i] for k in _K]), 12) for i in range(1, 5)]
PROFILE_Y = _Y
PROFILE = _profile()
# Where the palm's body ends, just under the knuckles (the knuckles and fingers carry on from there).
PALM_TOP = 0.084
# Blur of the shape's field (metres): where the shapes meet there is neither a seam nor a swelling.
SOFTEN_M = 0.004
# How strongly a bone lets go of what lies behind its start and beyond its end (see weights).
BEHIND = 2.5
BEYOND = 2.5
X, Y, Z = np.eye(3)


def norm(v):
    return v / (np.linalg.norm(v, axis=-1, keepdims=True) + 1e-12)


def capsule(P, a, b, ra, rb):
    ab = b - a
    t = np.clip(((P - a) @ ab) / (ab @ ab), 0, 1)
    q = a + t[:, None] * ab
    return np.linalg.norm(P - q, axis=1) - (ra + (rb - ra) * t)


def smin(a, b, k):
    h = np.maximum(k - np.abs(a - b), 0) / k
    return np.minimum(a, b) - h * h * k * 0.25


def ellipsoid(P, c, r):
    q = (P - c) / np.array(r)
    k0 = np.linalg.norm(q, axis=1)
    k1 = np.linalg.norm(q / np.array(r), axis=1)
    return k0 * (k0 - 1) / (k1 + 1e-9)


def sdf(P):
    fingers = None
    for f, ids in enumerate(FINGERS):
        df = None
        for s in range(3):
            c = capsule(P, J[ids[s]], J[ids[s + 1]], RAD[f][s], RAD[f][s + 1])
            df = c if df is None else np.minimum(df, c)
        fingers = df if fingers is None else np.minimum(fingers, df)
    # The palm, wrist and forearm as one smooth body: its cross-section changes gently along the arm, from the
    # forearm's oval to the wrist (a little narrower) to the palm's flatter, wider rounded slab, ending under the
    # knuckles. One shape, so there is no seam and no swelling where the wrist meets the hand.
    a_, b_, p_, cx_ = (np.interp(P[:, 1], PROFILE_Y, PROFILE[k]) for k in range(4))
    rx = np.abs(P[:, 0] - cx_) / a_
    rz = np.abs(P[:, 2] + 0.004) / b_
    r = (rx ** p_ + rz ** p_) ** (1 / p_)
    flat = (r - 1) * np.minimum(a_, b_)
    over = np.maximum(P[:, 1] - PALM_TOP, 0)
    under = np.maximum(-ARM * 1.2 - P[:, 1], 0)
    palm = np.where(over > 0, np.sqrt(np.maximum(flat, 0) ** 2 + over ** 2) + np.minimum(flat, 0) * 0, flat) + under
    # Fuller over each knuckle.
    for m, rr in ((5, 0.0100), (9, 0.0104), (13, 0.0100), (17, 0.0090)):
        palm = smin(palm, capsule(P, J[0] * 0.45 + J[m] * 0.55 - Z * 0.003, J[m], rr, rr), 0.007)
    # The heel of the hand and the ball of the thumb.
    palm = smin(palm, ellipsoid(P, np.array([0.010, 0.026, -0.006]), [0.019, 0.022, 0.0095]), 0.008)
    palm = smin(palm, capsule(P, np.array([-0.010, 0.026, -0.006]), J[2], 0.0090, 0.0100), 0.008)
    # Webbing between the fingers' roots (palm side), and between the thumb and the index finger.
    for a, b in ((5, 9), (9, 13), (13, 17)):
        pa = J[a] + 0.22 * (J[a + 1] - J[a]) - Z * 0.002
        pb = J[b] + 0.22 * (J[b + 1] - J[b]) - Z * 0.002
        fingers = smin(fingers, capsule(P, pa, pb, 0.0045, 0.0045), 0.006)
    palm = smin(palm, capsule(P, J[1] * 0.4 + J[2] * 0.6 - Z * 0.003, J[5] * 0.85 + J[1] * 0.15 - Z * 0.004,
                              0.0055, 0.006), 0.010)
    return smin(palm, fingers, 0.008)


# Bones: (from point, to point, parent bone). 0 = the palm and forearm (its frame only), 1..4 = the palm's long
# bones to the index, middle, ring and little knuckles, then three per finger from the thumb to the little finger.
def bones():
    out = [(0, 9, -1), (0, 5, 0), (0, 9, 0), (0, 13, 0), (0, 17, 0)]
    meta = {5: 1, 9: 2, 13: 3, 17: 4}
    for ids in FINGERS:
        for s in range(3):
            if s == 0:
                par = 0 if ids[0] == 1 else meta[ids[0]]
            else:
                par = len(out) - 1
            out.append((ids[s], ids[s + 1], par))
    return out


SEGS = bones()


def weights(v):
    d = np.zeros((len(v), len(SEGS)))
    has_child = {par for (_, _, par) in SEGS if par >= 0}
    for i, (a, b, _) in enumerate(SEGS):
        if i == 0:
            A = J[0] + np.array([0, 0.004, -0.004])
            B = A - Y * ARM * 1.3
        else:
            A, B = J[a], J[b]
        ab = B - A
        L = np.linalg.norm(ab)
        u = ab / L
        s = (v - A) @ u
        perp = np.linalg.norm((v - A) - s[:, None] * u[None, :], axis=1)
        # Past a bone's ends it counts as far: what lies behind a joint goes with the bone before it (the thumb's
        # root and the wrist stay with the palm as the thumb swings), what lies beyond goes with the next one.
        behind = np.minimum(s, 0) * (1.0 if i == 0 else BEHIND)
        beyond = np.maximum(s - L, 0) * (BEYOND if i in has_child else 1.0)
        d[:, i] = np.sqrt(perp ** 2 + behind ** 2 + beyond ** 2)
    # Nearest bones count most, sharply: joints blend over about a centimetre.
    w = 1.0 / np.maximum(d, 0.003) ** 8
    top = np.argsort(-w, axis=1)[:, :3]
    tw = np.take_along_axis(w, top, 1)
    tw /= tw.sum(1, keepdims=True)
    return top, tw


def build(voxel=0.0028):
    lo = np.array([-0.085, -ARM - 0.02, -0.03])
    hi = np.array([0.065, 0.205, 0.03])
    xs = np.arange(lo[0], hi[0], voxel)
    ys = np.arange(lo[1], hi[1], voxel)
    zs = np.arange(lo[2], hi[2], voxel)
    G = np.stack(np.meshgrid(xs, ys, zs, indexing="ij"), -1).reshape(-1, 3)
    # A fine grid (smooth shading up close) softened by about 4 mm.
    vol = gaussian_filter(sdf(G).reshape(len(xs), len(ys), len(zs)), SOFTEN_M / voxel)
    v, f, n, _ = measure.marching_cubes(vol, 0.0, spacing=(voxel, voxel, voxel))
    v = v + lo
    # Normals out of the hand (the field grows outward).
    e = 0.0008
    out = np.stack([sdf(v + e * X) - sdf(v - e * X), sdf(v + e * Y) - sdf(v - e * Y), sdf(v + e * Z) - sdf(v - e * Z)], 1)
    n = norm(n)
    if np.mean(np.sum(n * out, 1) > 0) < 0.5:
        n = -n
    # Soft crease shading: darker where the shape closes in (between fingers, the thumb's web).
    ao = np.ones(len(v))
    for dist in (0.004, 0.008, 0.014):
        ao -= np.clip(dist - sdf(v + n * dist), 0, None) / dist * 0.22
    ao = np.clip(ao, 0.35, 1)
    # The forearm fades out toward the elbow.
    fade = np.clip((v[:, 1] + ARM) / (ARM * 0.75), 0, 1) ** 1.5
    # Triangles counter-clockwise seen from outside (the app culls nothing, but its lighting expects outward normals).
    a, b, c = v[f[:, 0]], v[f[:, 1]], v[f[:, 2]]
    out = np.sum(np.cross(b - a, c - a) * (n[f[:, 0]] + n[f[:, 1]] + n[f[:, 2]]), 1)
    if np.mean(out < 0) > 0.5:
        f = f[:, [0, 2, 1]]
    return v, f, n, ao, fade


def main():
    v, f, n, ao, fade = build()
    top, tw = weights(v)
    assert len(v) < 32767, len(v)
    os.makedirs(os.path.dirname(OUT), exist_ok=True)
    with open(OUT, "wb") as o:
        o.write(b"SHM1")
        o.write(struct.pack("<ii", len(v), f.size))
        o.write(J.astype("<f4").tobytes())
        data = np.concatenate([v, n, ao[:, None], fade[:, None], top.astype(np.float64), tw], 1).astype("<f4")
        o.write(data.tobytes())
        o.write(f.astype("<u2").tobytes())
    print(f"{OUT}: {len(v)} vertices, {len(f)} triangles, {os.path.getsize(OUT)} bytes")


if __name__ == "__main__":
    main()
