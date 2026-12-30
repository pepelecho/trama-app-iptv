package com.trama.trama.data.sports

object SportsExclusionConstants {
    val excluirInferioresKeywords = listOf(
        " B ", " B -", " B-", " B (", " C ", " C -", " C-",
        "Juvenil", "Juveniles", "Youth", "Joven", "Cadete",
        "Sub17", "Sub-17", "Sub 17", "Sub - 17",
        "sub17", "sub-17", "sub 17", "sub - 17",
        "SUB17", "SUB-17", "SUB 17", "SUB - 17",
        "Sub18", "Sub-18", "Sub 18", "Sub - 18",
        "sub18", "sub-18", "sub 18", "sub - 18",
        "SUB18", "SUB-18", "SUB 18", "SUB - 18",
        "Sub21", "Sub-21", "Sub 21", "Sub - 21",
        "sub21", "sub-21", "sub 21", "sub - 21",
        "SUB21", "SUB-21", "SUB 21", "SUB - 21",
        "U16", "U17", "U18", "U19", "U20", "U21", "U23",
        "u16", "u17", "u18", "u19", "u20", "u21", "u23",
        "U-16", "U-17", "U-18", "U-19", "U-20", "U-21", "U-23",
        "u-16", "u-17", "u-18", "u-19", "u-20", "u-21", "u-23",
        "Futures", "Junior", "Rookies Cup", "F4", "F3", "F2",
        "ITF Junior", "Youth League", "Junior NBA",
        "MotoGP Rookies", "JuniorGP", "Moto2", "Moto3",
        "Nations’ Cup", "World Rugby U20",
        "Diamond League Sub", "Juegos Olímpicos Juventud",
        "Real Madrid Castilla", "Barcelona Atlètic", "Barcelona B",
        "Sevilla Atlético", "Atlético Madrid B", "Valencia Mestalla",
        "Athletic Club B", "Bilbao Athletic", "Real Sociedad B", "Sanse",
        "Celta B", "Celta Fortuna", "Villarreal B", "Espanyol B",
        "Betis Deportivo", "Levante B", "Elche Ilicitano", "Zaragoza B",
        "Málaga B", "Mallorca B", "Osasuna Promesas", "Granada B",
        "Alavés B", "Almería B", "Tenerife B", "Las Palmas Atlético",
        "Racing B", "Sporting B", "Oviedo Vetusta", "Lugo B",
        "Sub19", "Sub-19", "Sub 19", "Sub - 19", "sub19", "sub-19", "sub 19", "sub - 19",
        "SUB19", "SUB-19", "SUB 19", "SUB - 19", "Sub20", "Sub-20", "Sub 20", "Sub - 20",
        "sub20", "sub-20", "sub 20", "sub - 20", "SUB20", "SUB-20", "SUB 20", "SUB - 20",
        "Academy"
    )

    val excluirFemeninosKeywords = listOf(
        " F ", " F -", " F-", " F (", "(F)", "Féminas", "Femenino", "Copa de la Reina", "Women",
        "Liga F", "NWSL", "Super League Women", "UEFA Women",
        "Women's Champions League", "Women's World Cup",
        "WNBA", "LF Endesa Endesa", "Euroliga Femenina",
        "F1 Academy", "W Series", "Women's European Championship",
        "WTA", "LPGA", "Ladies European Tour",
        "Premier 15s", "Six Nations Femenino",
        "Tour de France Femmes", "UCI Women",
        "WHL", "Liga Iberdrola", "Premier Division Women"
    )

    const val PALABRA_FINAL_FEMENINO = " F"

    val palabrasFinalesInferiores = listOf(" B", " C")
}
