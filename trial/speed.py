"""Finds out why one step takes minutes in the app and seconds in Python."""
import subprocess
import sys
import time

import numpy as np
import onnxruntime as ort
from huggingface_hub import hf_hub_download

path = hf_hub_download("dror201031/DreamLite-mobile-ONNX-WebGPU", "unet_fp16.onnx",
                       revision="0f70bf088c34483139b7d2ec59e0cb8447658e05")
if len(sys.argv) == 1:
    print("onnxruntime", ort.__version__, flush=True)
    print(subprocess.run("lscpu | grep -E 'Model name|^CPU.s|Flags'", shell=True, capture_output=True, text=True).stdout)
    for way in ("free", "fixed", "fixed_nopattern", "fixed_basic"):
        try:
            subprocess.run([sys.executable, __file__, way], timeout=240, check=False)
        except subprocess.TimeoutExpired:
            print(way, "took more than 240 s", flush=True)
    sys.exit()

way = sys.argv[1]
options = ort.SessionOptions()
if way != "free":
    options.add_free_dimension_override_by_name("seq_len", 320)
if way == "fixed_nopattern":
    options.enable_mem_pattern = False
if way == "fixed_basic":
    options.graph_optimization_level = ort.GraphOptimizationLevel.ORT_ENABLE_BASIC
options.log_severity_level = 3
start = time.time()
session = ort.InferenceSession(path, options, providers=["CPUExecutionProvider"])
loaded = time.time() - start
rng = np.random.default_rng(1)
feed = {
    "sample": rng.standard_normal((1, 4, 128, 256)).astype(np.float16),
    "timestep": np.array([1000], np.float16),
    "encoder_hidden_states": rng.standard_normal((1, 320, 2048)).astype(np.float16),
    "encoder_attention_mask": np.ones((1, 320), np.float16),
    "time_ids": np.array([[1024, 1024]], np.float16),
}
start = time.time()
session.run(None, feed)
print(way, f"loaded in {loaded:.1f}s, one step {time.time() - start:.1f}s", flush=True)
