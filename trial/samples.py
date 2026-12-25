"""Public photos of places, without people."""
import io
import urllib.request

from PIL import Image, ImageOps

PLACES = ("https://raw.githubusercontent.com/calda/desktop-wallpapers/57879d4f4ada2993b1a7f61d15bc242a6a04374b/"
          "Desktop%20Wallpapers/")


def photo(file, size):
    data = urllib.request.urlopen(PLACES + file, timeout=60).read()
    image = ImageOps.exif_transpose(Image.open(io.BytesIO(data))).convert("RGB")
    return ImageOps.fit(image, (size, size), Image.LANCZOS)
