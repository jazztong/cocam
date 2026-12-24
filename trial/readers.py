"""Compares ways to prepare the wishes without the photo, over several noises. Usage: readers.py WAY"""
import io
import pathlib
import sys
import urllib.request

import torch
from diffusers import DreamLiteMobilePipeline
from PIL import Image, ImageDraw, ImageOps

way = sys.argv[1]
WALL = ("https://raw.githubusercontent.com/calda/desktop-wallpapers/57879d4f4ada2993b1a7f61d15bc242a6a04374b/"
        "Desktop%20Wallpapers/")
MAN = ("a man in everyday clothes standing on the right third of the picture, full body, walking and looking back at "
       "the camera")
WOMAN = ("a woman in everyday clothes standing on the left third of the picture, full body, relaxed natural pose, "
         "looking at the view")
SHOTS = [("Kamole%20Park%20I.jpg", MAN), ("Maya%20Bay.jpeg", WOMAN), ("Kotor%20I.jpeg", MAN)]


def fetch(name):
    data = urllib.request.urlopen(WALL + name).read()
    return ImageOps.fit(ImageOps.exif_transpose(Image.open(io.BytesIO(data))).convert("RGB"), (1024, 1024), Image.LANCZOS)


pipe = DreamLiteMobilePipeline.from_pretrained(
    "carlofkl/DreamLite-mobile", revision="diffusers", torch_dtype=torch.float32)
pipe.set_progress_bar_config(disable=True)
read = pipe.encode_prompt
seen = {}
pipe.text_encoder.register_forward_pre_hook(lambda m, a, k: seen.update(ids=k["input_ids"]), with_kwargs=True)
blank = Image.new("RGB", (512, 512), (128, 128, 128))
# A photo of another place, so that the words describe a real scene.
other = fetch("Lanikai%20Pillbox.jpeg")


def prepared(mode, prompts, device, dtype, image=None, **more):
    picture = {"photo": image, "blank": blank, "blank_hidden": blank, "other_hidden": other}[way]
    words, mask = read(mode, prompts, device, dtype, image=picture, **more)
    if way.endswith("hidden"):
        ids = seen["ids"][:, -words.shape[1]:]
        hidden = ids == pipe.text_encoder.config.image_token_id
        print("hides", int(hidden.sum()), "of", words.shape[1], flush=True)
        words, mask = words[:, ~hidden[0]], mask[:, ~hidden[0]]
    return words, mask


pipe.encode_prompt = prepared
sheet = Image.new("RGB", (4 * 400, 3 * 400))
for row, (name, wish) in enumerate(SHOTS):
    photo = fetch(name)
    sheet.paste(photo.resize((400, 400)), (0, row * 400))
    for column, seed in enumerate((1, 2, 3)):
        picture = pipe(prompt=wish, image=photo, num_inference_steps=4,
                       generator=torch.Generator().manual_seed(seed)).images[0]
        sheet.paste(picture.resize((400, 400)), ((column + 1) * 400, row * 400))
        print(name, seed, flush=True)
out = pathlib.Path(__file__).parent / "out"
out.mkdir(exist_ok=True)
sheet.save(out / f"readers_{way}.jpg", quality=88)
