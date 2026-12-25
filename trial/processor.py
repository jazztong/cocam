"""Runs one step on an ARM processor like the phone's, with different simplifications left out."""
import collections
import subprocess
import sys
import time

import onnx
import onnxruntime as ort

from common import WORDS, describe, feed, model

GELU = "GeluFusion;GeluFusionL1;GeluFusionL2;BiasGeluFusion;FastGeluFusion;QuickGeluFusion"
WAYS = {
    "as_in_the_app": ("", None),
    "without_gelu": (GELU, None),
    "basic": ("", ort.GraphOptimizationLevel.ORT_ENABLE_BASIC),
    "basic_without_gelu": (GELU, ort.GraphOptimizationLevel.ORT_ENABLE_BASIC),
    "off": ("", ort.GraphOptimizationLevel.ORT_DISABLE_ALL),
}
path = model()
if len(sys.argv) == 1:
    print("onnxruntime", ort.__version__, flush=True)
    print(subprocess.run("lscpu | grep -E 'Model name|^CPU.s|Flags'; free -m", shell=True, capture_output=True, text=True).stdout)
    for way in WAYS:
        try:
            subprocess.run([sys.executable, __file__, way], timeout=300, check=False)
        except subprocess.TimeoutExpired:
            print(way, "took more than 300 s", flush=True)
    sys.exit()

way = sys.argv[1]
without, level = WAYS[way]
options = ort.SessionOptions()
options.add_free_dimension_override_by_name("seq_len", WORDS)
options.log_severity_level = 3
if without:
    options.add_session_config_entry("optimization.disable_specified_optimizers", without)
if level is not None:
    options.graph_optimization_level = level
options.optimized_model_filepath = f"/tmp/{way}.onnx"
options.add_session_config_entry("session.optimized_model_external_initializers_file_name", f"{way}.data")
try:
    start = time.time()
    session = ort.InferenceSession(path, options, providers=["CPUExecutionProvider"])
    loaded = time.time() - start
    for _ in range(2):
        start = time.time()
        out = session.run(None, feed())[0]
        print(way, f"loaded in {loaded:.1f}s, one step {time.time() - start:.1f}s", describe(out), flush=True)
    graph = onnx.load(f"/tmp/{way}.onnx", load_external_data=False).graph
    print(" ", collections.Counter(n.op_type for n in graph.node).most_common(30), flush=True)
except Exception as e:
    print(way, "FAILED", str(e)[:1500], flush=True)
