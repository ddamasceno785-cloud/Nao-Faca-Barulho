#!/usr/bin/env python3
"""Converte modelos 3D livres para assets/models.bin (formato do jogo).

Fontes (todas CC0, ver CREDITOS.md):
  1. assets-src/kenney-furniture/*.obj  - Kenney Furniture Kit 2.0 (OBJ+MTL)
  2. assets-src/kenney-extra/*.glb      - Kenney (Furniture/Prototype Kit,
                                          via espelho codepawl/kenney-glb)
  3. assets-src/mint-playground/*.zip   - Mint (OBJ+textura difusa);
                                          malhas densas (~19k tris) sao
                                          simplificadas por agrupamento de
                                          vertices para caber no Moto e22.

Formato binario (big-endian, lido com DataInputStream no Android):
  int magic 0x4E464231 ("NFB1"), int quantidade de modelos
  por modelo: UTF nome, int n. de vertices,
              vertices quantizados: pos 3x int16 (x1000), normal 3x int16
              (x32767), cor RGBA 4x uint8 - 16 bytes/vertice
Modelos centralizados em XZ e com a base em y=0. Escala/posicao/rotacao
de cada movel fica em House.PLACEMENTS (Java).
"""
import io
import json
import math
import os
import struct
import sys
import zipfile

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
OUT = os.path.join(ROOT, "assets", "models.bin")


def horror_tint(rgb, factor=0.72, mix=0.35):
    """Escurece e dessatura: movel novo demais quebra o clima."""
    r, g, b = rgb
    gray = 0.299 * r + 0.587 * g + 0.114 * b
    return tuple(max(0.0, min(1.0, (c * (1 - mix) + gray * mix) * factor))
                 for c in (r, g, b))


def finalize(tris):
    """tris: lista de (3 vertices (x,y,z,nx,ny,nz), cor). Centraliza XZ,
    base em y=0 e devolve lista plana de floats (10 por vertice)."""
    xs = [v[0] for tri, _ in tris for v in tri]
    ys = [v[1] for tri, _ in tris for v in tri]
    zs = [v[2] for tri, _ in tris for v in tri]
    cx, cz = (min(xs) + max(xs)) / 2.0, (min(zs) + max(zs)) / 2.0
    min_y = min(ys)
    out = []
    for tri, color in tris:
        for (x, y, z, nx, ny, nz) in tri:
            out.extend((x - cx, y - min_y, z - cz, nx, ny, nz,
                        color[0], color[1], color[2], 0.0))
    dims = (max(xs) - min(xs), max(ys) - min(ys), max(zs) - min(zs))
    return out, dims


def face_normal(a, b, c):
    ux, uy, uz = b[0] - a[0], b[1] - a[1], b[2] - a[2]
    vx, vy, vz = c[0] - a[0], c[1] - a[1], c[2] - a[2]
    nx, ny, nz = uy * vz - uz * vy, uz * vx - ux * vz, ux * vy - uy * vx
    ln = math.sqrt(nx * nx + ny * ny + nz * nz) or 1.0
    return (nx / ln, ny / ln, nz / ln)


# ---------------- OBJ + MTL (Kenney Furniture) ----------------

def parse_mtl(path):
    colors, current = {}, None
    if not os.path.exists(path):
        return colors
    for line in open(path, encoding="utf-8", errors="ignore"):
        parts = line.split()
        if not parts:
            continue
        if parts[0] == "newmtl":
            current = parts[1]
        elif parts[0] == "Kd" and current:
            colors[current] = tuple(float(x) for x in parts[1:4])
    return colors


def parse_obj(path):
    verts, normals, tris = [], [], []
    material = None
    colors = parse_mtl(path[:-4] + ".mtl")
    for line in open(path, encoding="utf-8", errors="ignore"):
        parts = line.split()
        if not parts:
            continue
        if parts[0] == "v":
            verts.append(tuple(float(x) for x in parts[1:4]))
        elif parts[0] == "vn":
            normals.append(tuple(float(x) for x in parts[1:4]))
        elif parts[0] == "usemtl":
            material = parts[1]
        elif parts[0] == "f":
            corners = []
            for tok in parts[1:]:
                idx = tok.split("/")
                vi = int(idx[0]) - 1
                ni = int(idx[2]) - 1 if len(idx) > 2 and idx[2] else -1
                corners.append((vi, ni))
            color = horror_tint(colors.get(material, (0.55, 0.5, 0.45)))
            for i in range(1, len(corners) - 1):
                tri_idx = (corners[0], corners[i], corners[i + 1])
                pts = [verts[vi] for vi, _ in tri_idx]
                fn = face_normal(*pts)
                tri = []
                for (vi, ni), p in zip(tri_idx, pts):
                    n = normals[ni] if 0 <= ni < len(normals) else fn
                    tri.append((p[0], p[1], p[2], n[0], n[1], n[2]))
                tris.append((tri, color))
    if not tris:
        raise ValueError("modelo vazio: " + path)
    return tris


# ---------------- GLB (Kenney extra) ----------------

COMP = {5120: ("b", 1), 5121: ("B", 1), 5122: ("h", 2), 5123: ("H", 2),
        5125: ("I", 4), 5126: ("f", 4)}
NCOMP = {"SCALAR": 1, "VEC2": 2, "VEC3": 3, "VEC4": 4}


def quat_matrix(q):
    x, y, z, w = q
    return [
        [1 - 2 * (y * y + z * z), 2 * (x * y - z * w), 2 * (x * z + y * w)],
        [2 * (x * y + z * w), 1 - 2 * (x * x + z * z), 2 * (y * z - x * w)],
        [2 * (x * z - y * w), 2 * (y * z + x * w), 1 - 2 * (x * x + y * y)],
    ]


def mat_mul(a, b):
    return [[sum(a[i][k] * b[k][j] for k in range(4)) for j in range(4)]
            for i in range(4)]


def node_matrix(node):
    if "matrix" in node:
        m = node["matrix"]  # column-major
        return [[m[j * 4 + i] for j in range(4)] for i in range(4)]
    t = node.get("translation", [0, 0, 0])
    s = node.get("scale", [1, 1, 1])
    r = quat_matrix(node.get("rotation", [0, 0, 0, 1]))
    m = [[r[i][j] * s[j] for j in range(3)] + [t[i]] for i in range(3)]
    m.append([0, 0, 0, 1])
    return m


def apply_mat(m, p, is_normal=False):
    if is_normal:
        v = [sum(m[i][j] * p[j] for j in range(3)) for i in range(3)]
        ln = math.sqrt(sum(c * c for c in v)) or 1.0
        return tuple(c / ln for c in v)
    return tuple(sum(m[i][j] * p[j] for j in range(3)) + m[i][3]
                 for i in range(3))


def parse_glb(path):
    data = open(path, "rb").read()
    magic, _ver, _ln = struct.unpack_from("<III", data, 0)
    if magic != 0x46546C67:
        raise ValueError("GLB invalido: " + path)
    clen, _ct = struct.unpack_from("<II", data, 12)
    gltf = json.loads(data[20:20 + clen])
    off = 20 + clen
    blen, _bt = struct.unpack_from("<II", data, off)
    bin_chunk = data[off + 8:off + 8 + blen]

    def accessor(idx):
        acc = gltf["accessors"][idx]
        view = gltf["bufferViews"][acc["bufferView"]]
        fmt, size = COMP[acc["componentType"]]
        n = NCOMP[acc["type"]]
        stride = view.get("byteStride", size * n)
        base = view.get("byteOffset", 0) + acc.get("byteOffset", 0)
        out = []
        for i in range(acc["count"]):
            vals = struct.unpack_from("<" + fmt * n, bin_chunk,
                                      base + i * stride)
            out.append(vals[0] if n == 1 else vals)
        return out

    # Textura (colormap) para amostrar cor por UV, quando houver.
    texture = None
    if gltf.get("images"):
        img = gltf["images"][0]
        view = gltf["bufferViews"][img["bufferView"]]
        raw = bin_chunk[view.get("byteOffset", 0):
                        view.get("byteOffset", 0) + view["byteLength"]]
        try:
            from PIL import Image
            texture = Image.open(io.BytesIO(raw)).convert("RGB")
        except Exception:
            texture = None

    def material_color(mat_idx, uv):
        if mat_idx is None or mat_idx >= len(gltf.get("materials", [])):
            return horror_tint((0.55, 0.5, 0.45))
        mat = gltf["materials"][mat_idx]
        pbr = mat.get("pbrMetallicRoughness", {})
        if texture is not None and uv is not None and \
                "baseColorTexture" in pbr:
            w, h = texture.size
            px = min(w - 1, max(0, int(uv[0] * w)))
            py = min(h - 1, max(0, int(uv[1] * h)))
            r, g, b = texture.getpixel((px, py))
            return horror_tint((r / 255.0, g / 255.0, b / 255.0))
        factor = pbr.get("baseColorFactor", [0.55, 0.5, 0.45, 1])
        return horror_tint(tuple(factor[:3]))

    tris = []

    def walk(node_idx, parent):
        node = gltf["nodes"][node_idx]
        m = mat_mul(parent, node_matrix(node))
        if "mesh" in node:
            for prim in gltf["meshes"][node["mesh"]]["primitives"]:
                pos = accessor(prim["attributes"]["POSITION"])
                nor = accessor(prim["attributes"]["NORMAL"]) \
                    if "NORMAL" in prim["attributes"] else None
                uv = accessor(prim["attributes"]["TEXCOORD_0"]) \
                    if "TEXCOORD_0" in prim["attributes"] else None
                idx = accessor(prim["indices"]) if "indices" in prim \
                    else list(range(len(pos)))
                for i in range(0, len(idx) - 2, 3):
                    tri = []
                    pts = []
                    for k in range(3):
                        vi = idx[i + k]
                        p = apply_mat(m, pos[vi])
                        pts.append(p)
                        n = apply_mat(m, nor[vi], True) if nor else None
                        tri.append([p, n, uv[vi] if uv else None])
                    fn = face_normal(*pts)
                    avg_uv = None
                    if uv:
                        avg_uv = tuple(sum(tri[k][2][c] for k in range(3)) / 3
                                       for c in range(2))
                    color = material_color(prim.get("material"), avg_uv)
                    tris.append(([(t[0][0], t[0][1], t[0][2],
                                   (t[1] or fn)[0], (t[1] or fn)[1],
                                   (t[1] or fn)[2]) for t in tri], color))
        for child in node.get("children", []):
            walk(child, m)

    identity = [[1, 0, 0, 0], [0, 1, 0, 0], [0, 0, 1, 0], [0, 0, 0, 1]]
    roots = gltf["scenes"][gltf.get("scene", 0)]["nodes"]
    for r in roots:
        walk(r, identity)
    if not tris:
        raise ValueError("GLB sem triangulos: " + path)
    return tris


# ---------------- Mint playground (OBJ denso -> simplificado) ----------------

def parse_mint_zip(path, target_tris=750):
    """Le OBJ+textura do zip e simplifica por agrupamento em grade."""
    with zipfile.ZipFile(path) as zf:
        names = zf.namelist()
        obj_name = [n for n in names if n.endswith(".obj")][0]
        tex_name = [n for n in names
                    if n.lower().endswith((".jpg", ".png"))]
        text = zf.read(obj_name).decode("utf-8", errors="ignore")
        texture = None
        if tex_name:
            from PIL import Image
            texture = Image.open(io.BytesIO(zf.read(tex_name[0]))).convert("RGB")
    verts, uvs, faces = [], [], []
    for line in text.splitlines():
        parts = line.split()
        if not parts:
            continue
        if parts[0] == "v":
            verts.append(tuple(float(x) for x in parts[1:4]))
        elif parts[0] == "vt":
            uvs.append((float(parts[1]), float(parts[2])))
        elif parts[0] == "f":
            corners = []
            for tok in parts[1:]:
                idx = tok.split("/")
                vi = int(idx[0]) - 1
                ti = int(idx[1]) - 1 if len(idx) > 1 and idx[1] else -1
                corners.append((vi, ti))
            for i in range(1, len(corners) - 1):
                faces.append((corners[0], corners[i], corners[i + 1]))
    # Grade de agrupamento dimensionada para ~target_tris.
    xs = [v[0] for v in verts]; ys = [v[1] for v in verts]
    zs = [v[2] for v in verts]
    min_x, min_y, min_z = min(xs), min(ys), min(zs)
    size = max(max(xs) - min_x, max(ys) - min_y, max(zs) - min_z) or 1
    cell = size / 26.0
    for _attempt in range(8):
        clusters = {}
        remap = []
        for v in verts:
            key = (int((v[0] - min_x) / cell), int((v[1] - min_y) / cell),
                   int((v[2] - min_z) / cell))
            if key not in clusters:
                clusters[key] = [0.0, 0.0, 0.0, 0]
            c = clusters[key]
            c[0] += v[0]; c[1] += v[1]; c[2] += v[2]; c[3] += 1
            remap.append(key)
        centers = {k: (c[0] / c[3], c[1] / c[3], c[2] / c[3])
                   for k, c in clusters.items()}
        seen = set()
        kept = []
        for face in faces:
            keys = tuple(remap[vi] for vi, _ in face)
            if len(set(keys)) < 3:
                continue
            sig = tuple(sorted(keys))
            if sig in seen:
                continue
            seen.add(sig)
            kept.append(face)
        if len(kept) <= target_tris * 1.25 or cell > size / 6:
            break
        cell *= 1.22
    tris = []
    for face in kept:
        pts = [centers[remap[vi]] for vi, _ in face]
        fn = face_normal(*pts)
        color = (0.5, 0.45, 0.4)
        if texture is not None:
            good = [uvs[ti] for _vi, ti in face if 0 <= ti < len(uvs)]
            if good:
                u = sum(g[0] for g in good) / len(good) % 1.0
                v = sum(g[1] for g in good) / len(good) % 1.0
                w, h = texture.size
                r, g, b = texture.getpixel((min(w - 1, int(u * w)),
                                            min(h - 1, int((1 - v) * h))))
                color = (r / 255.0, g / 255.0, b / 255.0)
        tris.append(([(p[0], p[1], p[2], fn[0], fn[1], fn[2]) for p in pts],
                     horror_tint(color, factor=0.78, mix=0.3)))
    return tris


def collect():
    models = {}
    src = os.path.join(ROOT, "assets-src", "kenney-furniture")
    if os.path.isdir(src):
        for f in sorted(os.listdir(src)):
            if f.endswith(".obj"):
                models[f[:-4]] = parse_obj(os.path.join(src, f))
    extra = os.path.join(ROOT, "assets-src", "kenney-extra")
    if os.path.isdir(extra):
        for f in sorted(os.listdir(extra)):
            if f.endswith(".glb"):
                models[f[:-4]] = parse_glb(os.path.join(extra, f))
    mint = os.path.join(ROOT, "assets-src", "mint-playground")
    rename = {"kids-plastic-slide": "playSlide",
              "wooden-swing-set": "playSwing",
              "spring-rider-horse": "playHorse",
              "playground-seesaw": "playSeesaw"}
    if os.path.isdir(mint):
        for f in sorted(os.listdir(mint)):
            if f.endswith(".zip"):
                name = rename.get(f[:-4], f[:-4])
                models[name] = parse_mint_zip(os.path.join(mint, f))
    return models


def main():
    models = collect()
    if not models:
        sys.exit("nenhum modelo encontrado")
    os.makedirs(os.path.dirname(OUT), exist_ok=True)
    total_tris = 0
    with open(OUT, "wb") as fh:
        fh.write(struct.pack(">ii", 0x4E464231, len(models)))
        for name in sorted(models):
            data, dims = finalize(models[name])
            encoded = name.encode("utf-8")
            fh.write(struct.pack(">H", len(encoded)))
            fh.write(encoded)
            fh.write(struct.pack(">i", len(data) // 10))
            for i in range(0, len(data), 10):
                px, py, pz, nx, ny, nz, r, g, b, e = data[i:i + 10]
                fh.write(struct.pack(
                    ">hhhhhhBBBB",
                    max(-32768, min(32767, round(px * 1000))),
                    max(-32768, min(32767, round(py * 1000))),
                    max(-32768, min(32767, round(pz * 1000))),
                    max(-32768, min(32767, round(nx * 32767))),
                    max(-32768, min(32767, round(ny * 32767))),
                    max(-32768, min(32767, round(nz * 32767))),
                    round(max(0, min(1, r)) * 255),
                    round(max(0, min(1, g)) * 255),
                    round(max(0, min(1, b)) * 255),
                    round(max(0, min(1, e)) * 255)))
            tris = len(data) // 30
            total_tris += tris
            print(f"{name:28s} {tris:5d} tris  "
                  f"dim {dims[0]:.2f}x{dims[1]:.2f}x{dims[2]:.2f}")
    print(f"{len(models)} modelos, {total_tris} tris armazenados, "
          f"{os.path.getsize(OUT)} bytes -> {OUT}")


if __name__ == "__main__":
    main()
