# Trama – Free open source IPTV player for Android TV and Android

Trama is a free, open source **IPTV player** and media player for **Android TV, Google TV and Android phones**. It plays the playlists **you** provide (**Xtream Codes** or **M3U**), with TV guide (**XMLTV EPG**), catch-up and recordings. No ads, no purchases.

**[⬇ Download the latest APK](https://github.com/pepelecho/trama-app-iptv/releases/latest)** · [Website](https://pepelecho.github.io/trama-app-iptv/)

**Trama does not provide, sell or host any channels, movies, series or other content.** You are responsible for the sources you add and for having the right to use them.

## Features

- Live TV with programme guide (XMLTV), catch-up and reminders
- Movies and series with details, resume and "My list"
- Recordings to internal storage or an SMB network folder
- Sports event schedule
- Parental control, backups, two playback engines (Media3 and LibVLC)
- Interface in Spanish, English, German, French, Italian and Portuguese

## Install

Android 8.0 or later. Download the APK from [Releases](https://github.com/pepelecho/trama-app-iptv/releases/latest), open it on your phone or TV and allow installing from unknown sources.

## En español

Trama es un **reproductor IPTV gratis y de código abierto** para **Android TV, Google TV y móviles Android**. Reproduce tus propias listas Xtream Codes o M3U, con guía de TV, catch-up, grabaciones y control parental. No incluye canales ni contenidos. [Página en español](https://pepelecho.github.io/trama-app-iptv/es.html).

## Screenshots

All titles, channels, teams and artwork in these screenshots are fictitious test data.

### TV

| | |
|---|---|
| ![Home](screenshots/tv-01-inicio.png) | ![Home rows](screenshots/tv-02-inicio-filas.png) |
| ![Featured](screenshots/tv-03-inicio-destacados.png) | ![Sports](screenshots/tv-13-deportes-filas.png) |
| ![Player](screenshots/tv-15-reproductor-controles.png) | ![Movie grid](screenshots/tv-22-ver-mas.png) |

### Phone

<p>
<img src="screenshots/movil-01-inicio.png" width="200" alt="Home">
<img src="screenshots/movil-02-inicio-filas.png" width="200" alt="Home rows">
<img src="screenshots/movil-04-ficha.png" width="200" alt="Movie details">
<img src="screenshots/movil-06-tv.png" width="200" alt="TV guide">
<img src="screenshots/movil-10-reproductor-vertical.png" width="200" alt="Player, portrait">
</p>
<img src="screenshots/movil-13-reproductor-horizontal.png" width="600" alt="Player, landscape">

## Building

Requirements: Android Studio with a recent Android SDK and NDK. Minimum Android version: 8.0 (API 26).

```sh
./gradlew :mobile:assembleDebug
```

Release signing is optional: create your own `keystore.properties` (never commit it). The prebuilt FFmpeg libraries are included; see `ffmpegmin/BUILD.md` and `.github/workflows/` to rebuild them.

`tools/demo-server` is a small fake Xtream server used with the `demo` build type. Its artwork is not included, so you need to supply your own images.

## TMDB

This product uses the TMDB API but is not endorsed or certified by TMDB.

Este producto usa la API de TMDB, pero no cuenta con el respaldo ni la certificación de TMDB.

## Privacy

See [PRIVACY.md](PRIVACY.md).

## License

Copyright © Julio Notario.

Trama is released under the [GNU Affero General Public License v3.0](LICENSE). Third-party components keep their own licenses; see [NOTICE](NOTICE) and the licence screen inside the app.

## Contact

contact.trama.app@gmail.com
