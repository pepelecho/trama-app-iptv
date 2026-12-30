"""Deportes inventados con el mismo formato que la API que lee la app."""
import hashlib
import json
from datetime import datetime, timedelta, timezone

SPORTS = [("futbol", "Fútbol"), ("baloncesto", "Baloncesto"), ("tenis", "Tenis"), ("balonmano", "Balonmano")]
COMPETITIONS = [("Liga Horizonte", "futbol"), ("Copa del Litoral", "futbol"), ("Superliga Aurora", "baloncesto"),
                ("Abierto de la Sierra", "tenis"), ("Liga Meridiana", "balonmano")]
TEAMS = [("Atlético Faro", 0), ("Deportivo Nébula", 0), ("Real Cumbres", 0), ("Unión Marina", 0),
         ("CD Vendaval", 1), ("Sporting Levante Azul", 1), ("Halcones de Aurora", 2), ("Titanes del Puerto", 2),
         ("Cometas Basket", 2), ("Osos del Valle", 2), ("Lucía Montalbán", 3), ("Marta Ribera", 3),
         ("Héctor Salas", 3), ("Iván Cortés", 3), ("Balonmano Encina", 4), ("Club Ola", 4)]
# (local, visitante, horas desde ahora, canal)
MATCHES = [(0, 1, -1, "Apex Sports"), (6, 7, 0, "Peak Drive"), (2, 3, 2, "Apex Sports"), (10, 11, 3, "Vortex Game"),
           (8, 9, 5, "Peak Drive"), (4, 5, 8, "Apex Sports"), (14, 15, 22, "Vortex Game"), (12, 13, 26, "Peak Drive"),
           (1, 2, 28, "Apex Sports"), (7, 8, 46, "Peak Drive"), (3, 0, 50, "Apex Sports")]


def files(now):
    """{ruta: bytes} de todo lo publicado, con su índice."""
    start_of = lambda hours: datetime.fromtimestamp(int(now // 3600 * 3600), timezone.utc) + timedelta(hours=hours)
    stamp = lambda t: t.strftime("%Y-%m-%dT%H:%M:%SZ")
    sport_name = dict(SPORTS)
    team = lambda i: {"id": f"tm_{i + 1}", "name": TEAMS[i][0]}
    events = []
    for n, (home, away, hours, channel) in enumerate(MATCHES):
        competition, sport = COMPETITIONS[TEAMS[home][1]]
        start = start_of(hours)
        events.append({
            "id": f"ev_{n + 1}", "title": f"{TEAMS[home][0]} - {TEAMS[away][0]}",
            "sport": {"id": sport, "name": sport_name[sport]},
            "competition": {"id": f"cp_{TEAMS[home][1] + 1}", "name": competition},
            "start": stamp(start), "end": stamp(start + timedelta(hours=2)),
            "participants": [{"role": "home", **team(home)}, {"role": "away", **team(away)}],
            "broadcasts": {"ESP": [{"name": channel}]},
        })
    channels = sorted({m[3] for m in MATCHES})
    content = {
        "countries/ESP.json": {"events": events},
        "catalog/sports.json": {"sports": [{"id": i, "name": n} for i, n in SPORTS]},
        "catalog/channels/ESP.json": {"channels": [{"name": c, "aliases": []} for c in channels]},
        "catalog/teams.json": {"teams": [{**team(i), "sport": COMPETITIONS[c][1], "logo": f"crest{i}.png"}
                                         for i, (_, c) in enumerate(TEAMS)]},
        "catalog/competitions.json": {"competitions": [{"id": f"cp_{i + 1}", "name": n, "sport": s, "logo": f"crest{i}.png"}
                                                       for i, (n, s) in enumerate(COMPETITIONS)]},
    }
    return {path: json.dumps(value, ensure_ascii=False).encode() for path, value in content.items()}


def index(now, image_base):
    listed = [{"path": p, "size": len(b), "sha256": hashlib.sha256(b).hexdigest()} for p, b in files(now).items()]
    return {"enabled": True, "paused": {"countries": [], "sports": []}, "imageBaseUrl": image_base, "files": listed}
