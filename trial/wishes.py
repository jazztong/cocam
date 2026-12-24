"""Prepares the wishes for the test app: read with a blank picture, and without the words that describe it."""
import pathlib

import torch
from diffusers import DreamLiteMobilePipeline
from PIL import Image

WISHES = {
    "woman_left": "a woman in everyday clothes standing on the left third of the picture, full body, relaxed natural "
                  "pose, looking at the view",
    "man_right": "a man in everyday clothes standing on the right third of the picture, full body, walking and looking "
                 "back at the camera",
    "woman_middle": "a woman in everyday clothes walking toward the camera in the middle of the picture, full body, "
                    "smiling, natural pose",
}
out = pathlib.Path(__file__).parent / "out"
out.mkdir(exist_ok=True)
pipe = DreamLiteMobilePipeline.from_pretrained(
    "carlofkl/DreamLite-mobile", revision="diffusers", torch_dtype=torch.float32)
seen = {}
pipe.text_encoder.register_forward_pre_hook(lambda m, a, k: seen.update(ids=k["input_ids"]), with_kwargs=True)
for name, wish in WISHES.items():
    text = ("[Edit]: A diptych with two side-by-side images of the same scene. "
            f"Compared to the right side, the left one has {wish}")
    with torch.no_grad():
        words, _ = pipe.encode_prompt("edit", [text], "cpu", torch.float32,
                                      image=Image.new("RGB", (512, 512), (128, 128, 128)))
    kept = seen["ids"][0, -words.shape[1]:] != pipe.text_encoder.config.image_token_id
    words = words[0, kept]
    print(name, tuple(words.shape), "kept", kept.nonzero()[:3].flatten().tolist(), flush=True)
    words.numpy().astype("<f2").tofile(out / f"{name}.f16")
