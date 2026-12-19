#!/usr/bin/env python3
"""Builds Star OS's own hand: the grey hand drawn over your tracked hands.

A relaxed open right hand (metres; back of the hand toward +z, fingers along +y, thumb toward -x) is made of
smooth-joined rounded shapes (a signed distance field: tapering fingers, a soft palm with the ball of the thumb,
webbing, the wrist running into the forearm), turned into triangles, given a soft crease shading, and weighted to
20 bones that follow the 21 tracked points (MediaPipe order). The app bends it to your hand on the GPU each frame.

  app/src/main/assets/handmesh/hand.bin

Needs numpy, scipy and scikit-image (development only, never on the phone):

  python3 tools/gen_hand_mesh.py

File (little-endian): "SHM1", int32 vertex count, int32 index count, 21 x 3 float32 rest points,
then per vertex 14 float32 (position 3, normal 3, crease shade 1, fade 1, bones 3, weights 3), then uint16 indices.
The bones are listed in HandModel.kt (the same order as SEGS below).
"""
import os
import struct
import numpy as np
from scipy.ndimage import gaussian_filter, map_coordinates
from scipy.sparse import csr_matrix
from scipy.interpolate import CubicSpline
from skimage import measure

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
OUT = os.path.join(ROOT, "app", "src", "main", "assets", "handmesh", "hand.bin")

# Sculpt in millimetres. The fingertips sit inside the pads, not on the outer caps.
J = np.array([
    [0., 0., 0.],
    [-21, 21, -10], [-42, 45, -15], [-59, 68, -17], [-72, 88, -16],
    [-27, 90, -1], [-32, 130, -1], [-35, 154, -2], [-37, 173, -4],
    [-6, 94, 1], [-7, 138, 1], [-7, 165, -1], [-7, 185, -4],
    [14, 89, 0], [18, 130, 0], [21, 156, -2], [23, 174, -6],
    [32, 79, -4], [39, 111, -4], [43, 130, -6], [46, 145, -10],
])
FINGERS = np.arange(1, 21).reshape(5, 4)
# Base, proximal joint, distal joint, pad radii.
RAD = np.array([[14.0, 11.8, 10.3, 9.5], [10.6, 9.2, 8.1, 7.7],
                [11.0, 9.6, 8.5, 8.0], [10.4, 9.0, 8.0, 7.5], [9.1, 8.0, 7.0, 6.6]])
Z = np.array([0., 0., 1.])
# Position, half-width, half-depth, superellipse exponent and x offset.
PROFILE = np.array([[-112, 32, 21, 2., 2.], [-60, 29, 18.7, 2., 2.], [-6, 27, 16.5, 2.25, 1.],
                    [19, 31.4, 15, 2.65, .0], [44, 36.9, 13.8, 2.95, -.8],
                    [64, 39.7, 13.3, 3.05, .3], [79, 40.2, 12.1, 2.95, 1.], [100, 38, 11, 2.6, 1.]])
PROFILE_AT = CubicSpline(PROFILE[:, 0], PROFILE[:, 1:])


def norm(v):
    return v / np.maximum(1e-10, np.linalg.norm(v, axis=-1, keepdims=True))


def capsule(p, a, b, ra, rb):
    ab = b - a
    t = np.clip(np.sum((p-a)*ab, axis=1) / (ab @ ab), 0, 1)
    return np.linalg.norm(p - a - t[:, None]*ab, axis=1) - (ra + (rb-ra)*t)


def smin(a, b, k):
    h = np.maximum(k - np.abs(a - b), 0) / k
    return np.minimum(a, b) - h * h * k * 0.25


def ellipsoid(p, c, r):
    return (np.linalg.norm((p-c) / r, axis=1) - 1.) * min(r)


def digit(p, f, ids):
    # Smooth pads, slightly oval on section. The shallow waist between joints
    # and the curved centreline are in the SDF, so normals and geometry agree.
    shape = np.full(len(p), 1e3)
    for s in range(3):
        a, b = J[ids[s:s+2]]
        ab = b-a
        along = np.sum((p-a)*ab, axis=1)/(ab @ ab)
        t = np.clip(along, 0., 1.)
        delta = p - a - t[:, None]*ab
        dorsal = norm(Z-ab*(ab @ Z)/(ab @ ab))
        depth = np.sum(delta*dorsal, axis=1)
        r = RAD[f, s]*(1-t) + RAD[f, s+1]*t
        r -= (.40 if s != 2 else .28)*np.sin(np.pi*t)**2
        pad = (t*t*(3-2*t)) if s == 2 else 0.
        shifted = (depth + .75*pad) * (1.045 + .055*pad)
        radius = np.sqrt(np.maximum(0., np.sum(delta*delta, axis=1) + shifted**2 - depth**2))
        shape = smin(shape, radius - r, .85)
    return shape


def sdf(p):
    x, y, z = p.T
    a, b, power, centre = PROFILE_AT(y.clip(-112, 100)).T
    # Hollow in the palm, soft dorsal arch and a relaxed ulnar edge.
    arch = 3.8*np.exp(-((x+2)/30)**2 - ((y-54)/33)**2)
    centre_z = -2.1 + arch - 2.8*((x-centre)/a)**2 * np.clip(y/60, 0., 1.)
    rx, rz = abs(x-centre)/a, abs(z-centre_z)/b
    side = ((rx**power + rz**power)**(1./power) - 1.)*b
    top = 88 - .0068*(x+7)**2
    end = np.maximum(y-top, -105-y)
    body = -smin(-side, -end, 11.)
    # The thenar and hypothenar eminences merge into the base of the palm.
    body = smin(body, ellipsoid(p, [-18., 36., -10.], [19., 30., 12.]), 8.)
    body = smin(body, ellipsoid(p, [21., 37., -9.], [15., 29., 10.]), 7.)
    body = smin(body, capsule(p, J[1], J[2], 14., 11.), 6.)
    body = smin(body, capsule(p, J[2], J[5]*.77+J[1]*.23-Z*6., 8., 7.), 8.)
    for base in FINGERS[1:, 0]:
        r = RAD[(base-1)//4, 0]
        body = smin(body, capsule(p, .66*J[base]-Z*2, J[base], r, r), 5.)

    # Build low, sloping interdigital webs before unioning the separate digits.
    for a, b in ((5, 9), (9, 13), (13, 17)):
        pa = J[a] + .095*(J[a+1]-J[a]) - Z*1.9
        pb = J[b] + .095*(J[b+1]-J[b]) - Z*1.9
        body = smin(body, capsule(p, pa, pb, 4.6, 4.4), 5.)
    fingers = np.minimum.reduce([digit(p, f, ids) for f, ids in enumerate(FINGERS)])
    return smin(body, fingers, 5.5)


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


def adjacency(v, f):
    n = len(v)
    a, b = f.ravel(), np.roll(f, 1, axis=1).ravel()
    g = csr_matrix((np.ones(len(a)), (a, b)), shape=(n, n))
    assert (g != g.T).nnz == 0 and g.data.max() == 1  # closed, consistently wound
    from scipy.sparse.csgraph import connected_components
    assert connected_components(g)[0] == 1
    return g.multiply(1./g.sum(axis=1)).tocsr()


def weights(v, neighbours):
    # Only adjacent triangles diffuse weight. A nearby finger on the far side
    # of an air gap must not move this one. Bake once, never per app launch.
    d = np.zeros((len(v), len(SEGS)))
    for i, (a, b, _) in enumerate(SEGS):
        start, end = (np.array([0., 8., -2.]), np.array([0., -110., -2.])) if i == 0 else (J[a], J[b])
        axis = norm(end-start)
        along = (v-start) @ axis
        perp = v-start-along[:, None]*axis
        over = np.maximum(along-np.linalg.norm(end-start), 0.)
        behind = np.minimum(along, 0.)
        d[:, i] = np.sum(perp*perp, axis=1) + (1.45*over)**2 + (1.55*behind)**2
    w = np.exp(-d / (2*6.0**2))
    # Keep distal influence exclusive to the digit it belongs to.
    nearest = d[:, 5:].argmin(1)//3
    for f, ids in enumerate(FINGERS):
        start = J[ids[0]]
        depth = (v-start) @ norm(J[ids[1]]-start)
        support = np.clip(((28 if f == 0 else 9)-depth)/7, 0, 1)
        if f == 0:
            support = np.maximum(support, np.clip((v[:, 0]+48)/13, 0., 1.))
        own = nearest == f
        for i in range(20):
            if i >= 5 and (i-5)//3 == f:
                w[~own, i] *= support[~own]
            elif i < 5:
                w[own, i] *= support[own] if i != f else 1.
    # Thumb and index are separated by air above the first web. A nearest
    # segment there can otherwise lie across the gap on a curled thumb.
    w[:, 7] *= np.clip((-v[:, 0]-45)/12, 0., 1.)**2
    w[:, 6] *= np.clip((-v[:, 0]-31)/13, 0., 1.)**2
    w[:, 5] *= np.clip((70-v[:, 1])/19, 0., 1.)
    w /= w.sum(axis=1, keepdims=True)
    # Anchor the thumb-index web to the proximal metacarpal. The threshold
    # follows the oblique shaft, moving away from the index as y increases.
    thumb = np.clip((-v[:, 0]-28-.43*np.maximum(0, v[:, 1]-45))/18, 0, 1)
    carry = (1.-thumb)*w[:, 6]
    w[:, 5] += carry
    w[:, 6] -= carry
    for _ in range(6):
        w = .4*w + .6*(neighbours @ w)
    web = (.62*np.clip((105-v[:, 1])/26, 0, 1) * np.clip((v[:, 0]+65)/22, 0, 1))[:, None]
    for _ in range(6):
        w += web*(neighbours @ w-w)
    top = np.argsort(-w, axis=1)[:, :3]
    tw = np.take_along_axis(w, top, 1)
    tw /= tw.sum(1, keepdims=True)
    return top, tw


def build(voxel=2.65):
    lo = np.array([-91., -116., -40.])
    axes = [np.arange(a, b, voxel) for a, b in zip(lo, [66, 207, 35])]
    grid = np.stack(np.meshgrid(*axes, indexing="ij"), axis=-1)
    vol = gaussian_filter(sdf(grid.reshape(-1, 3)).reshape(grid.shape[:3]), 1.85/voxel)
    v, f, _, _ = measure.marching_cubes(vol, 0., spacing=(voxel,)*3, allow_degenerate=False)
    v = v + lo
    g = adjacency(v, f)
    # Even out slivers and reduce stair-stepping without shrinking the finger pads.
    for _ in range(4):
        for k in (.55, -.47):
            v += k*(g @ v-v)
    grad = np.gradient(vol, voxel)
    n = norm(np.stack([map_coordinates(a, ((v-lo)/voxel).T, order=3) for a in grad], axis=1))
    for _ in range(2):
        n = norm(.52*n+.48*(g @ n))
    ao = np.ones(len(v))
    for d in (4, 9, 17):
        outward = map_coordinates(vol, ((v+d*n-lo)/voxel).T, order=1, mode='nearest')
        ao -= np.clip(1.-outward/d, 0., 1.1)*.15
    ao = np.clip(.5*ao+.5*(g @ ao), .42, 1.)
    fade = np.clip((v[:, 1]+95)/86, 0, 1)
    a, b, c = v[f[:, 0]], v[f[:, 1]], v[f[:, 2]]
    outward = np.sum(np.cross(b-a, c-a)*n[f[:, 0]], axis=1)
    if np.mean(outward < 0) > .5:
        f = f[:, [0, 2, 1]]
    top, tw = weights(v, g)
    return v/1000, f, n, ao, fade, top, tw


def main():
    v, f, n, ao, fade, top, tw = build()
    assert 2000 <= len(v) <= 12000, len(v)
    assert np.all(np.isfinite(tw))
    os.makedirs(os.path.dirname(OUT), exist_ok=True)
    with open(OUT, "wb") as o:
        o.write(b"SHM1")
        o.write(struct.pack("<ii", len(v), f.size))
        o.write((J/1000).astype("<f4").tobytes())
        data = np.concatenate([v, n, ao[:, None], fade[:, None], top.astype(np.float64), tw], 1).astype("<f4")
        o.write(data.tobytes())
        o.write(f.astype("<u2").tobytes())
    print(f"{OUT}: {len(v)} vertices, {len(f)} triangles, {os.path.getsize(OUT)} bytes")


if __name__ == "__main__":
    main()
