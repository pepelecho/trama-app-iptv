"""Recorta carteles, logos y fondos de las láminas y genera los vídeos. Necesita ffmpeg.
   python build_media.py <carpeta de imágenes originales>   (los originales no se modifican)"""
import subprocess
import sys
from pathlib import Path

from catalog import BACKDROPS, CHANNELS, MOVIES, SERIES, SHEETS

MEDIA = Path(__file__).parent / "media"


def ffmpeg(*args):
    subprocess.run(["ffmpeg", "-v", "error", "-y", *map(str, args)], check=True)


def main(source):
    img = MEDIA / "img"
    img.mkdir(parents=True, exist_ok=True)
    for groups, prefix in ((MOVIES, "movie"), (SERIES, "series")):
        items = [item for group in groups.values() for item in group]
        for number, (sheet, row, col, _) in enumerate(items):
            file, columns, rows = SHEETS[sheet]
            (x, w), (y, h) = columns[col], rows[row]
            # sin recortar letras: el cartel entero sobre un fondo desenfocado de sí mismo hasta llegar a 2:3
            ffmpeg("-i", source / file, "-filter_complex",
                   f"crop={w}:{h}:{x}:{y},split[a][b];[a]scale=400:600:force_original_aspect_ratio=increase,crop=400:600,boxblur=30,eq=brightness=-0.22[bg];"
                   "[b]scale=400:600:force_original_aspect_ratio=decrease:flags=lanczos[fg];[bg][fg]overlay=(W-w)/2:(H-h)/2,format=yuvj420p",
                   "-frames:v", "1", "-q:v", "2", img / f"{prefix}{number}.jpg")
    channels = [item for group in CHANNELS.values() for item in group]
    for number, (_, file, x, y, w, h) in enumerate(channels):
        ffmpeg("-i", source / file, "-vf", f"crop={w}:{h}:{x}:{y},scale=400:240:force_original_aspect_ratio=decrease:flags=lanczos,"
               "pad=400:240:(ow-iw)/2:(oh-ih)/2:color=0x16191d", "-q:v", "2", img / f"logo{number}.jpg")
    for number in range(16):  # escudos inventados: un anillo y un centro de dos colores
        hue = number * 47 % 360
        ring = f"between(hypot(X-128,Y-128),92,116)"
        core = f"lte(hypot(X-128,Y-128),92)*gt((X-128)*{1 if number % 2 else -1}+(Y-128)*{number % 3 - 1},0)"
        ffmpeg("-f", "lavfi", "-i", "color=c=black:s=256x256,format=rgba", "-vf",
               f"geq=r='if({ring},240,if({core},235,40))':g='if({ring},240,if({core},180,90))':b='if({ring},240,if({core},40,200))':"
               f"a='if(lte(hypot(X-128,Y-128),116),255,0)',hue=h={hue}", "-frames:v", "1", img / f"crest{number}.png")
    for number, file in enumerate(BACKDROPS):
        ffmpeg("-i", source / file, "-vf", "scale=1920:1080:force_original_aspect_ratio=increase,crop=1920:1080", "-q:v", "3",
               img / f"backdrop{number}.jpg")
        # directo: 30 s con un acercamiento lento; películas: 10 min de imagen fija
        ffmpeg("-loop", "1", "-i", img / f"backdrop{number}.jpg", "-f", "lavfi", "-i", "anullsrc=r=48000:cl=stereo",
               "-vf", "scale=2560:1440,zoompan=z='1+0.0002*on':x='(iw-iw/zoom)/2':y='(ih-ih/zoom)/2':d=750:s=1280x720:fps=25,format=yuv420p",
               "-t", "30", "-c:v", "libx264", "-preset", "veryfast", "-g", "50", "-c:a", "aac", "-b:a", "96k", "-f", "mpegts",
               MEDIA / f"live{number}.ts")
        ffmpeg("-loop", "1", "-framerate", "10", "-i", img / f"backdrop{number}.jpg", "-f", "lavfi", "-i", "anullsrc=r=48000:cl=stereo",
               "-vf", "scale=1280:720,format=yuv420p", "-t", "600", "-c:v", "libx264", "-preset", "veryfast", "-tune", "stillimage",
               "-g", "20", "-c:a", "aac", "-b:a", "64k", "-movflags", "+faststart", MEDIA / f"vod{number}.mp4")
    print(f"listo: {MEDIA}")


if __name__ == "__main__":
    main(Path(sys.argv[1]))
