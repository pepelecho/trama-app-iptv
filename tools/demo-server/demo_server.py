"""Servidor de demostración con la API Xtream y un catálogo inventado, para pruebas y capturas.
   python demo_server.py      y en la app: http://127.0.0.1:8095  usuario demo  clave demo
   En un dispositivo conectado por cable o depuración: adb reverse tcp:8095 tcp:8095
   Solo escucha en el propio PC."""
import json
import re
import subprocess
import time
from datetime import datetime, timezone
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import parse_qs, urlsplit
from xml.sax.saxutils import escape

import sports
from catalog import BACKDROPS, CHANNELS, MOVIES, SERIES

MEDIA = Path(__file__).parent / "media"
USER = PASSWORD = "demo"
EPISODES = 8

PLOTS = [
    "Cuando todo parecía resuelto, una llamada a medianoche obliga a volver a empezar.",
    "Dos desconocidos comparten un secreto que puede cambiar la ciudad para siempre.",
    "Un viaje sin mapa lleva a su protagonista mucho más lejos de lo que imaginaba.",
    "Lo que empieza como una tarde cualquiera termina en una carrera contra el reloj.",
    "Una familia descubre que la casa guarda más recuerdos de los que nadie contó.",
]
PROGRAMS = ["Informativo", "El mapa secreto", "Sesión de tarde", "Cocina abierta", "Mundo animal",
            "La gran final", "Noche de cine", "Ciencia en directo", "Ruta 80", "Los clásicos"]


def _flat(groups):
    """[(número, id de categoría, elemento)] y la lista de categorías."""
    categories, items = [], []
    for position, (name, group) in enumerate(groups.items(), 1):
        categories.append({"category_id": str(position), "category_name": name, "parent_id": 0})
        items += [(len(items) + i, str(position), item) for i, item in enumerate(group)]
    return categories, items


def _details(number, title):
    return {
        "name": title, "plot": PLOTS[number % len(PLOTS)], "genre": ["Drama", "Intriga", "Aventura", "Comedia"][number % 4],
        "director": "Alex Ferrer", "cast": "Nora Vidal, Bruno Salas, Irene Campos",
        "rating": f"{6 + (number * 7 % 35) / 10:.1f}", "releaseDate": f"2026-{1 + number % 12:02d}-15",
        "releasedate": f"2026-{1 + number % 12:02d}-15", "duration": f"01:{38 + number * 7 % 20:02d}:00", "duration_secs": 3600 + (38 + number * 7 % 20) * 60,
    }


def response_for(action, query, base):
    image = lambda name: f"{base}/img/{name}.jpg"
    backdrop = lambda number: [image(f"backdrop{number % len(BACKDROPS)}")]
    wanted = query.get("category_id")
    pick = lambda items: [x for x in items if wanted in (None, x["category_id"])]
    groups = {"live": CHANNELS, "vod": MOVIES, "series": SERIES}
    match = re.fullmatch(r"get_(live|vod|series)_categories", action or "")
    if match:
        return _flat(groups[match.group(1)])[0]
    if action == "get_live_streams":
        return pick([{"num": n + 1, "name": c[0], "stream_id": 1000 + n, "stream_icon": image(f"logo{n}"),
                      "epg_channel_id": f"demo{n}", "category_id": cat, "tv_archive": 0, "added": "1760000000"}
                     for n, cat, c in _flat(CHANNELS)[1]])
    if action == "get_vod_streams":
        return pick([{"num": n + 1, "name": m[3], "stream_id": 2000 + n, "stream_icon": image(f"movie{n}"),
                      "rating": _details(n, m[3])["rating"], "category_id": cat, "container_extension": "mp4",
                      "added": str(1765000000 - n * 3600)} for n, cat, m in _flat(MOVIES)[1]])
    if action == "get_series":
        return pick([{"num": n + 1, "series_id": 3000 + n, "cover": image(f"series{n}"), "category_id": cat,
                      "backdrop_path": backdrop(n), "last_modified": str(1765000000 - n * 3600), **_details(n, s[3])}
                     for n, cat, s in _flat(SERIES)[1]])
    if action == "get_vod_info":
        number = int(query["vod_id"]) - 2000
        title = _flat(MOVIES)[1][number][2][3]
        cover = image(f"movie{number}")
        return {"info": {**_details(number, title), "movie_image": cover, "cover_big": cover, "backdrop_path": backdrop(number)},
                "movie_data": {"stream_id": 2000 + number, "name": title, "container_extension": "mp4"}}
    if action == "get_series_info":
        number = int(query["series_id"]) - 3000
        title = _flat(SERIES)[1][number][2][3]
        cover = image(f"series{number}")
        episodes = [{"id": str(40000 + number * 100 + e), "episode_num": e, "season": 1, "title": f"{title} - S01E{e:02d}",
                     "container_extension": "mp4",
                     "info": {"movie_image": image(f"backdrop{(number + e) % len(BACKDROPS)}"), "duration": "00:10:00",
                              "duration_secs": 600, "plot": PLOTS[(number + e) % len(PLOTS)]}} for e in range(1, EPISODES + 1)]
        return {"info": {**_details(number, title), "cover": cover, "cover_big": cover, "backdrop_path": backdrop(number)},
                "seasons": [{"season_number": 1, "name": "Temporada 1", "cover": cover, "episode_count": EPISODES}],
                "episodes": {"1": episodes}}
    return []


def featured():
    """Las listas de destacados (formato TMDB), sacadas del propio catálogo para que coincidan."""
    def entry(number, title, kind):
        released = _details(number, title)["releaseDate"]
        keys = ("title", "original_title", "release_date") if kind == "movie" else ("name", "original_name", "first_air_date")
        return {"id": number + 1, keys[0]: title, keys[1]: title, keys[2]: released, "overview": PLOTS[number % len(PLOTS)],
                "poster_path": f"/{kind}{number}.jpg", "popularity": 100 - number}
    movies, series = _flat(MOVIES)[1], _flat(SERIES)[1]
    return {"enabled": True, "updated": "2026-12-30", "movies": [entry(n, m[3], "movie") for n, _, m in movies[:10]],
            "tv": [entry(n, s[3], "series") for n, _, s in series[:10]]}


def guide(now):
    stamp = lambda t: datetime.fromtimestamp(t, timezone.utc).strftime("%Y%m%d%H%M%S +0000")
    channels = _flat(CHANNELS)[1]
    out = ['<?xml version="1.0" encoding="UTF-8"?><tv>']
    out += [f'<channel id="demo{n}"><display-name>{escape(c[0])}</display-name></channel>' for n, _, c in channels]
    first = int(now // 1800 * 1800) - 24 * 3600
    for n, _, _ in channels:
        start, turn = first - (n % 3) * 900, n
        while start < now + 48 * 3600:
            end = start + (1800, 3600, 2700, 5400)[turn % 4]
            out.append(f'<programme channel="demo{n}" start="{stamp(start)}" stop="{stamp(end)}">'
                       f'<title>{escape(PROGRAMS[turn % len(PROGRAMS)])}</title><desc>{escape(PLOTS[turn % len(PLOTS)])}</desc></programme>')
            start, turn = end, turn + 1
    return "".join(out + ["</tv>"]).encode()


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.0"

    def log_message(self, *args):
        pass

    def send(self, body, content_type, status=200, extra=()):
        self.send_response(status)
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(len(body)))
        for name, value in extra:
            self.send_header(name, value)
        self.end_headers()
        if self.command != "HEAD":
            self.wfile.write(body)

    def do_HEAD(self):
        self.do_GET()

    def do_GET(self):
        url = urlsplit(self.path)
        query = {k: v[0] for k, v in parse_qs(url.query).items()}
        path = url.path
        allowed = query.get("username") == USER and query.get("password") == PASSWORD
        if path == "/player_api.php":
            base = f"http://{self.headers.get('Host')}"
            port = self.server.server_address[1]
            if not allowed:
                data = {"user_info": {"auth": 0}}
            elif not query.get("action"):
                data = {"user_info": {"auth": 1, "username": USER, "password": PASSWORD, "status": "Active",
                                      "max_connections": "5", "active_cons": "0", "exp_date": "1893456000",
                                      "allowed_output_formats": ["ts", "m3u8"]},
                        "server_info": {"url": "127.0.0.1", "port": str(port), "server_protocol": "http",
                                        "timezone": "Europe/Madrid", "timestamp_now": int(time.time())}}
            else:
                data = response_for(query["action"], query, base)
            return self.send(json.dumps(data, ensure_ascii=False).encode(), "application/json")
        if path == "/xmltv.php" and allowed:
            return self.send(guide(time.time()), "application/xml")
        if re.fullmatch(r"/tmdb/\w+_tmdb\.json", path):
            return self.send(json.dumps(featured(), ensure_ascii=False).encode(), "application/json")
        if path == "/sports/index.json":
            data = sports.index(time.time(), f"http://{self.headers.get('Host')}/img/")
            return self.send(json.dumps(data).encode(), "application/json")
        published = sports.files(time.time()) if path.startswith("/sports/") else {}
        if path[8:] in published:
            return self.send(published[path[8:]], "application/json")
        image = re.fullmatch(r"/img/(\w+\.(?:jpg|png))", path)
        if image and (MEDIA / "img" / image.group(1)).is_file():
            return self.send((MEDIA / "img" / image.group(1)).read_bytes(),
                             "image/png" if path.endswith(".png") else "image/jpeg")
        stream = re.fullmatch(rf"(?:/(live|movie|series))?/{USER}/{PASSWORD}/(\d+)(?:\.\w+)?", path)
        if stream:
            number = int(stream.group(2)) % len(BACKDROPS)
            if stream.group(1) in (None, "live"):
                return self.live(MEDIA / f"live{number}.ts")
            return self.file(MEDIA / f"vod{number}.mp4")
        self.send(b"", "text/plain", 404)

    def file(self, path):
        if not path.is_file():
            return self.send(b"", "text/plain", 404)
        data = path.read_bytes()
        wanted = re.fullmatch(r"bytes=(\d+)-(\d*)", self.headers.get("Range", ""))
        if not wanted:
            return self.send(data, "video/mp4", extra=[("Accept-Ranges", "bytes")])
        start = int(wanted.group(1))
        end = min(int(wanted.group(2) or len(data) - 1), len(data) - 1)
        self.send(data[start:end + 1], "video/mp4", 206, [("Content-Range", f"bytes {start}-{end}/{len(data)}")])

    def live(self, path):
        if not path.is_file():
            return self.send(b"", "text/plain", 404)
        self.send_response(200)
        self.send_header("Content-Type", "video/mp2t")
        self.end_headers()
        if self.command == "HEAD":
            return
        player = subprocess.Popen(["ffmpeg", "-v", "error", "-re", "-stream_loop", "-1", "-i", str(path), "-c", "copy",
                                   "-f", "mpegts", "pipe:1"], stdout=subprocess.PIPE)
        try:
            while chunk := player.stdout.read1(65536):
                self.wfile.write(chunk)
        except OSError:
            pass  # el reproductor cerró la conexión
        finally:
            player.kill()
            player.wait()


def make_server(port=8095):
    ThreadingHTTPServer.daemon_threads = True
    return ThreadingHTTPServer(("127.0.0.1", port), Handler)


if __name__ == "__main__":
    print("Demo en http://127.0.0.1:8095 (usuario demo, clave demo). Ctrl+C para parar.")
    make_server().serve_forever()
