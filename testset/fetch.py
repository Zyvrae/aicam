#!/usr/bin/env python3
"""Downloads the test pictures into a folder outside this repo. Usage: testset/fetch.py <folder>"""
import json, pathlib, sys, urllib.request
from concurrent.futures import ThreadPoolExecutor

here = pathlib.Path(__file__).resolve().parent
if len(sys.argv) != 2: sys.exit(__doc__)
to = pathlib.Path(sys.argv[1]).resolve()
if here.parent == to or here.parent in to.parents: sys.exit("Choose a folder outside this repo. It is public.")
to.mkdir(parents=True, exist_ok=True)

def get(p):
    file = to / f"{p['id']}.jpg"
    if file.exists(): return
    part = file.with_suffix(".part")
    with urllib.request.urlopen(f"https://open-images-dataset.s3.amazonaws.com/validation/{p['id']}.jpg", timeout=30) as r: part.write_bytes(r.read())
    part.rename(file)

with ThreadPoolExecutor(8) as pool: list(pool.map(get, json.loads((here / "pictures.json").read_text())))
print(len(list(to.glob("*.jpg"))), "pictures in", to)
