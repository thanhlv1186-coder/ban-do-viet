"""Lấy điểm cảnh báo (camera tốc độ, giao cắt đường sắt, điểm nguy hiểm) ở Việt Nam từ OpenStreetMap."""
import json, sys, urllib.parse, urllib.request

Q = """[out:json][timeout:300];
area["ISO3166-1"="VN"][admin_level=2]->.vn;
(
  node["highway"="speed_camera"](area.vn);
  node["railway"="level_crossing"](area.vn);
  node["hazard"](area.vn);
);
out body;"""
SERVERS = ["https://overpass-api.de/api/interpreter",
           "https://overpass.kumi.systems/api/interpreter",
           "https://maps.mail.ru/osm/tools/overpass/api/interpreter"]

def fetch():
    data = urllib.parse.urlencode({"data": Q}).encode()
    for s in SERVERS:
        try:
            req = urllib.request.Request(s, data=data, headers={"User-Agent": "BanDoViet-build/1.0"})
            with urllib.request.urlopen(req, timeout=360) as r:
                return json.load(r)
        except Exception as e:
            print("Lỗi", s, e, file=sys.stderr)
    return None

def speed(v):
    try: return int(str(v).split()[0])
    except Exception: return 0

res = fetch()
out = []
if res:
    for e in res.get("elements", []):
        t = e.get("tags", {})
        if t.get("highway") == "speed_camera": typ = "camera"
        elif t.get("railway") == "level_crossing": typ = "rail"
        elif "curve" in t.get("hazard", ""): typ = "curve"
        else: typ = "hazard"
        out.append({"id": e["id"], "t": typ, "la": round(e["lat"], 6), "lo": round(e["lon"], 6),
                    "n": t.get("name:vi") or t.get("name", ""), "v": speed(t.get("maxspeed", 0))})
path = sys.argv[1]
if not out:
    print("Không lấy được dữ liệu, giữ file cũ", file=sys.stderr); sys.exit(0)
json.dump(out, open(path, "w", encoding="utf-8"), ensure_ascii=False, separators=(",", ":"))
from collections import Counter
print(len(out), "điểm:", dict(Counter(p["t"] for p in out)))
