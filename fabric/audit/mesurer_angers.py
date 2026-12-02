#!/usr/bin/env python3
"""Mesure le rendu de Saint-Maurice, du pont de Verdun et de la Maine dans une sauvegarde Java 26.1.2.

Dépendances : python3 -m pip install nbtlib numpy pillow
Usage : python3 mesurer_angers.py --world /chemin/Angers --osm osm.xml --mns MNS.bil --mnt MNT.bil
Ajouter --download pour télécharger les références locales manquantes. La sortie JSON décrit la carte
générée au centre 47.47152, -0.55665, rayon 256, un bloc par mètre, terrain central à Y=36.
"""

import argparse
from collections import Counter
from functools import lru_cache
from itertools import groupby
import io
import json
import math
from pathlib import Path
from tempfile import NamedTemporaryFile
from urllib.parse import urlencode
from urllib.request import Request, urlopen
import xml.etree.ElementTree as ET
import zlib

import nbtlib
import numpy as np
from PIL import Image, ImageDraw, ImageFilter

LAT, LON = 47.47152, -0.55665
RADIUS, SIZE = 256, 513
METRES_PER_DEGREE = math.pi * 6_371_008.8 / 180


def reference_url(product):
    if product == "osm":
        return "https://api.openstreetmap.org/api/0.6/map?bbox=-0.5595,47.4691,-0.5523,47.4741"
    dy = (RADIUS + 0.5) / METRES_PER_DEGREE
    dx = dy / math.cos(math.radians(LAT))
    query = dict(SERVICE="WMS", REQUEST="GetMap", VERSION="1.3.0", CRS="EPSG:4326",
                 LAYERS=f"IGNF_LIDAR-HD_{product}_ELEVATION.ELEVATIONGRIDCOVERAGE.WGS84G",
                 STYLES="normal", FORMAT="image/x-bil;bits=32", WIDTH=SIZE, HEIGHT=SIZE,
                 BBOX=f"{LAT-dy:.9f},{LON-dx:.9f},{LAT+dy:.9f},{LON+dx:.9f}")
    return "https://data.geopf.fr/wms-r?" + urlencode(query)


def download_missing(path, product):
    if path.exists():
        return
    request = Request(reference_url(product), headers={"User-Agent": "Minalac-Audit/1.0"})
    limit = 20 * 1024**2 if product == "osm" else SIZE * SIZE * 4
    with urlopen(request, timeout=30) as response:
        payload = response.read(limit + 1)
    if len(payload) > limit or (product != "osm" and len(payload) != limit):
        raise ValueError(f"Taille de réponse invalide pour {product}")
    if product == "osm" and ET.fromstring(payload).tag != "osm":
        raise ValueError("Réponse OSM invalide")
    path.parent.mkdir(parents=True, exist_ok=True)
    with NamedTemporaryFile(dir=path.parent, delete=False) as tmp:
        tmp.write(payload)
    Path(tmp.name).replace(path)


class World:
    def __init__(self, path, origin_x, origin_z):
        self.region = path / "dimensions/minecraft/overworld/region"
        self.origin_x, self.origin_z = origin_x, origin_z

    @lru_cache(maxsize=256)
    def chunk(self, cx, cz):
        path = self.region / f"r.{cx // 32}.{cz // 32}.mca"
        with path.open("rb") as src:
            src.seek(4 * (cx % 32 + 32 * (cz % 32)))
            sector = int.from_bytes(src.read(3), "big")
            if sector == 0:
                raise ValueError(f"Chunk absent : {cx}/{cz}")
            src.seek(sector * 4096)
            size = int.from_bytes(src.read(4), "big")
            if src.read(1) != b"\x02":
                raise ValueError(f"Compression Anvil non prise en charge : {path} chunk {cx}/{cz}")
            chunk = nbtlib.File.parse(io.BytesIO(zlib.decompress(src.read(size - 1))))

        water = np.zeros((16, 16), dtype=bool)
        top = np.full((16, 16), -65, dtype=np.int32)
        material = np.full((16, 16), "air", dtype=object)
        positions = np.arange(4096, dtype=np.uint64)
        for section in sorted(chunk["sections"], key=lambda s: int(s["Y"])):
            states = section.get("block_states")
            if states is None:
                continue
            base = int(section["Y"]) * 16
            palette = np.array([str(block["Name"]).removeprefix("minecraft:")
                                for block in states["palette"]], dtype=object)
            if len(palette) == 1:
                if palette[0] not in ("air", "cave_air", "void_air"):
                    top.fill(base + 15)
                    material.fill(palette[0])
                    if palette[0] == "water":
                        water.fill(True)
                continue
            bits = max(4, (len(palette) - 1).bit_length())
            per_word = 64 // bits
            words = np.asarray(states["data"], dtype=np.int64).view(np.uint64)
            indices = ((words[positions // per_word] >> ((positions % per_word) * bits))
                       & ((1 << bits) - 1)).reshape(16, 16, 16)
            water_ids = np.flatnonzero(palette == "water")
            if water_ids.size:
                water |= (indices == water_ids[0]).any(axis=0)
            solid = ~np.isin(indices, np.flatnonzero(np.isin(palette, ["air", "cave_air", "void_air"])))
            present = solid.any(axis=0)
            highest = 15 - np.argmax(solid[::-1], axis=0)
            top[present] = base + highest[present]
            ids = np.take_along_axis(indices, highest[None, :, :], axis=0)[0]
            material[present] = palette[ids[present]]
        return water, top, material

    def column(self, x, z):
        x, z = x + self.origin_x, z + self.origin_z
        return tuple(layer[z % 16, x % 16] for layer in self.chunk(x // 16, z // 16))


def geometry(osm, way_id, metres):
    way = osm.find(f"way[@id='{way_id}']")
    if way is None:
        raise ValueError(f"Objet OSM absent : way/{way_id}")
    nodes = {n.get("id"): (float(n.get("lat")), float(n.get("lon"))) for n in osm.findall("node")}
    return [((lon - LON) * metres * math.cos(math.radians(LAT)), (LAT - lat) * metres)
            for lat, lon in (nodes[n.get("ref")] for n in way.findall("nd"))]


def river(world):
    # Même coupe pour les deux versions, à 12 m en aval du tablier pour éviter les piles.
    a, b = (-172.4, -229.7), (-90.4, -150.2)
    length = math.dist(a, b)
    dx, dz = (b[0] - a[0]) / length, (b[1] - a[1]) / length
    midx, midz = (a[0] + b[0]) / 2 - 12 * dz, (a[1] + b[1]) / 2 + 12 * dx
    points = [(round(midx + d * dx), round(midz + d * dz)) for d in range(-130, 131)]
    wet = [bool(world.column(x, z)[0]) for x, z in points if abs(x) <= RADIUS and abs(z) <= RADIUS]
    runs = [sum(1 for _ in run) for value, run in groupby(wet) if value]
    return dict(longueur_profil_m=len(wet), eau_cumulee_m=sum(wet), plus_grande_traversee_en_eau_m=max(runs, default=0))


def bridge(world, points, reference):
    lengths = [math.dist(a, b) for a, b in zip(points, points[1:])]
    total, offset = sum(lengths), 0
    samples = {}
    for a, b, length in zip(points, points[1:], lengths):
        for step in range(math.ceil(length)):
            if total * 0.15 < offset + step < total * 0.85:
                x, z = [round(u + (step / length) * (v - u)) for u, v in zip(a, b)]
                samples[x, z] = world.column(x, z)[1] - reference[RADIUS + z, RADIUS + x]
        offset += length
    if not samples or not np.isfinite(list(samples.values())).all():
        raise ValueError("Axe du pont sans référence complète")
    absolute = np.abs(list(samples.values()))
    return dict(colonnes_axe=len(absolute), ecart_absolu_median_MNS_blocs=round(float(np.median(absolute)), 1),
                ecart_absolu_p90_MNS_blocs=round(float(np.quantile(absolute, .9)), 1))


def cathedral(world, points, reference, terrain_centre):
    mask = Image.new("L", (SIZE, SIZE))
    ImageDraw.Draw(mask).polygon([(round(x + RADIUS), round(z + RADIUS)) for x, z in points], fill=255)
    samples = [world.column(int(x) - RADIUS, int(z) - RADIUS) for z, x in zip(*np.where(np.asarray(mask)))]
    heights = np.array([sample[1] for sample in samples])
    # Érosion de deux colonnes sur chaque bord pour limiter les pixels mixtes au pied des façades.
    use = (np.asarray(mask.filter(ImageFilter.MinFilter(5))) > 0) & np.isfinite(reference)
    residuals = [world.column(int(x) - RADIUS, int(z) - RADIUS)[1] - reference[z, x]
                 for z, x in zip(*np.where(use))]
    if not residuals:
        raise ValueError("Aucun point intérieur couvert par le MNS à Saint-Maurice")
    absolute = np.abs(residuals)
    return dict(validation_MNS=dict(colonnes_interieures=len(absolute),
                                    ecart_absolu_median_blocs=round(float(np.median(absolute)), 1),
                                    ecart_absolu_p90_blocs=round(float(np.quantile(absolute, .9)), 1),
                                    altitude_sol_centre_m=round(float(terrain_centre), 2)),
                colonnes=len(heights), sommet_y=int(heights.max()), hauteur_surface_mediane_y=float(np.median(heights)),
                quartiles_y=np.quantile(heights, [.25, .75]).tolist(),
                colonnes_a_moins_de_10m_du_sommet_pct=round(float(np.mean(heights >= heights.max() - 10) * 100), 1),
                materiaux_surface_dominants=Counter(sample[2] for sample in samples).most_common(7))


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--world", type=Path, required=True, help="répertoire de sauvegarde contenant level.dat")
    parser.add_argument("--osm", type=Path, default=Path("osm.xml"))
    parser.add_argument("--mns", type=Path, default=Path("MNS.bil"))
    parser.add_argument("--mnt", type=Path, default=Path("MNT.bil"))
    parser.add_argument("--download", action="store_true", help="récupérer les fichiers de référence manquants")
    parser.add_argument("--anchor-y", type=int, default=36)
    parser.add_argument("--origin-x", type=int, default=0)
    parser.add_argument("--origin-z", type=int, default=0)
    args = parser.parse_args()
    if args.download:
        for path, product in [(args.osm, "osm"), (args.mns, "MNS"), (args.mnt, "MNT")]:
            download_missing(path, product)
    osm = ET.parse(args.osm).getroot()
    mns, mnt = [np.fromfile(path, dtype="<f4").reshape((SIZE, SIZE)) for path in (args.mns, args.mnt)]
    centre = mnt[RADIUS, RADIUS]
    if not np.isfinite(centre) or not -999 < centre < 1000:
        raise ValueError("MNT invalide au centre de la zone d’Angers")
    reference = np.where(np.isfinite(mns) & (mns > -999) & (mns < 1000), args.anchor_y + mns - centre, np.nan)
    world = World(args.world, args.origin_x, args.origin_z)
    result = dict(pont=river(world) | bridge(world, geometry(osm, "1182640967", METRES_PER_DEGREE), reference),
                  cathedrale=cathedral(world, geometry(osm, "126915366", 111_195), reference, centre))
    print(json.dumps(result, indent=2, ensure_ascii=False, allow_nan=False))


if __name__ == "__main__":
    main()
