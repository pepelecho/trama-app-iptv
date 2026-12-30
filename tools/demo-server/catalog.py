"""Catálogo inventado. Cada cartel apunta a una celda de las láminas originales (hoja, fila, columna)."""

# hoja: (archivo, [(x, ancho)], [(y, alto)])
SHEETS = {
    "es1": ("movie_covers/cover_movies_1.png",
            [(0, 199), (210, 196), (416, 194), (621, 194), (827, 196)],
            [(0, 296), (307, 290), (608, 277), (896, 273), (1181, 290)]),
    "es2": ("movie_covers/cove_movies_3.png",
            [(0, 196), (207, 196), (416, 196), (621, 194), (830, 194)],
            [(0, 261), (270, 239), (519, 226), (756, 214), (981, 223), (1214, 296)]),
    "en1": ("movie_covers/cover_moviess_en_1.jpg",
            [(20, 433), (476, 433), (932, 433), (1387, 433), (1842, 433), (2298, 433)],
            [(74, 683), (779, 688)]),
    "en2": ("movie_covers/cover_movies_en_2.jpg",
            [(37, 422), (488, 422), (940, 422), (1391, 422), (1842, 422), (2294, 421)],
            [(104, 616), (815, 618)]),
}

# categoría: [(hoja, fila, columna, título)]
MOVIES = {
    "Estrenos": [("en1", 0, 0, "Blind Spot"), ("es1", 0, 0, "La zona oscura"), ("en1", 0, 1, "The Deep"),
                 ("es1", 0, 4, "Órbita siete"), ("en2", 0, 3, "Galaxy Edge"), ("es2", 0, 4, "Profundidades ocultas"),
                 ("en1", 0, 4, "Void"), ("es1", 3, 1, "Operación Fénix"), ("en1", 1, 1, "Streets of Neon"),
                 ("es2", 1, 4, "Tormenta final"), ("en1", 1, 4, "Lost World"), ("es1", 1, 2, "La guardiana del norte")],
    "Acción y aventura": [("es1", 2, 4, "Zona cero"), ("es2", 2, 0, "Frontera lejana"), ("en1", 1, 3, "The Escape"),
                          ("es2", 2, 2, "Vuelta a la gloria"), ("es2", 3, 2, "Héroes anónimos"),
                          ("es2", 5, 0, "Guardianes urbanos"), ("es2", 5, 3, "Sobre el hielo"),
                          ("es2", 5, 4, "Tesoros perdidos"), ("es1", 4, 4, "Tierra salvaje"), ("en1", 0, 2, "Frostbite")],
    "Ciencia ficción": [("es1", 0, 1, "Horizontes lejanos"), ("es2", 0, 0, "El viajero estelar"),
                        ("es2", 3, 0, "Punto de no retorno"), ("es1", 4, 3, "Nuevos mundos"),
                        ("es2", 2, 3, "Ciudades vacías"), ("es2", 4, 2, "El legado eterno")],
    "Intriga": [("es1", 0, 2, "El último testigo"), ("es1", 1, 3, "Crímenes cruzados"), ("es2", 0, 1, "Mentiras compartidas"),
                ("es2", 0, 2, "La última pista"), ("es2", 1, 1, "Punto de ruptura"), ("es2", 3, 3, "La habitación cerrada"),
                ("es2", 4, 4, "Desaparecida"), ("es2", 4, 1, "El precio de la verdad"), ("en2", 0, 2, "Shadowplay"),
                ("en2", 0, 5, "Nightfall"), ("en1", 1, 0, "Whisper"), ("en1", 1, 5, "Shattered")],
    "Familia": [("es1", 1, 4, "Aventuras en patitas"), ("es1", 3, 0, "El bosque mágico"), ("es2", 0, 3, "Un amigo extraordinario"),
                ("es2", 1, 2, "Mundo pixel"), ("es2", 2, 1, "Criaturas de luz"), ("es2", 4, 0, "Pequeños aventureros"),
                ("es2", 3, 1, "Caos en familia"), ("en2", 1, 5, "Wildwood")],
    "Romance y comedia": [("es1", 1, 0, "Siempre contigo"), ("es1", 2, 2, "Un lío maravilloso"), ("es2", 2, 4, "A través del tiempo"),
                          ("es1", 4, 2, "Amigos de ocasión"), ("es1", 3, 3, "Familia imperfecta"), ("en1", 0, 3, "Golden Hour"),
                          ("en2", 0, 4, "Forever Ago"), ("en1", 0, 5, "Punchline")],
}

SERIES = {
    "Series de estreno": [("es1", 1, 1, "Juego de poder"), ("es2", 1, 0, "Reinas de sombras"), ("es1", 2, 0, "Sangre y honor"),
                          ("es2", 5, 2, "Generación límite"), ("es1", 2, 3, "La casa del lago"), ("es2", 1, 3, "La defensa"),
                          ("es1", 0, 3, "Secretos del pasado"), ("es1", 3, 2, "La parte de mí"), ("en2", 0, 1, "The Last Light"),
                          ("en2", 1, 2, "Lost in Time")],
    "Documentales": [("es1", 2, 1, "Planeta salvaje"), ("es2", 3, 4, "Vida salvaje"), ("es2", 4, 3, "Sabores del mundo"),
                     ("es2", 5, 1, "Tierras insólitas"), ("es1", 3, 4, "Rutas inexploradas"), ("es1", 4, 0, "Ritmo propio"),
                     ("es1", 4, 1, "Fuera de juego"), ("en2", 0, 0, "Spin")],
}

# logos propios: (archivo, x, y, ancho, alto)
_L1, _L2 = "channels/logo_!.jpg", "channels/logo_2.jpg"
CHANNELS = {
    "Generalistas": [("Creator", _L2, 690, 390, 325, 138), ("Nexus", _L2, 8, 6, 325, 145),
                     ("Aura", _L2, 8, 200, 325, 140), ("History Hub", _L2, 8, 390, 325, 140)],
    "Cine y series": [("Cine Maestro", _L1, 375, 225, 275, 135), ("Flex Action", _L2, 349, 200, 325, 140),
                      ("Orbit", _L2, 690, 200, 325, 140), ("Shockwave", _L1, 555, 410, 430, 135)],
    "Deportes": [("Apex Sports", _L1, 50, 15, 250, 155), ("Peak Drive", _L2, 349, 6, 325, 145),
                 ("Vortex Game", _L1, 718, 230, 262, 135)],
    "Documentales": [("Terra Wild", _L1, 70, 395, 340, 145), ("Nova Sci", _L1, 398, 10, 232, 165),
                     ("Chrono", _L1, 65, 210, 285, 135)],
    "Infantil y música": [("Kidz Pop", _L1, 750, 15, 185, 165), ("Kiddo", _L2, 690, 6, 325, 145),
                          ("Beats", _L2, 349, 390, 325, 140)],
}

BACKDROPS = ["movie_details/16_9_1.jpg", "movie_details/16_9_2.jpg", "movie_details/16_9_3.jpg",
             "movie_details/16_9_4.jpg", "movie_details/16_9_5.jpg"]
