"""Times the part that reads the photo on an ARM processor like the phone's, in half and in full precision."""
import collections
import sys
import time

import numpy as np
import onnx
import onnxruntime as ort
from onnx import TensorProto, helper

from common import model, picture


def full_precision(path, to):
    """The same model computing in full precision. The weights stay as they are and are converted when it is loaded."""
    proto = onnx.load(path)
    graph = proto.graph
    half = {w.name for w in graph.initializer if w.data_type == TensorProto.FLOAT16}
    nodes = [helper.make_node("Cast", [name], [name + "/full"], to=TensorProto.FLOAT) for name in sorted(half)]
    for value in graph.input:
        nodes.append(helper.make_node("Cast", [value.name], [value.name + "/full"], to=TensorProto.FLOAT))
        half.add(value.name)
    result = graph.output[0].name
    for node in graph.node:
        node.input[:] = [i + "/full" if i in half else i for i in node.input]
        node.output[:] = [o + "/full" if o == result else o for o in node.output]
        node.input[:] = [i + "/full" if i == result else i for i in node.input]
        for attribute in node.attribute:
            if node.op_type == "Cast" and attribute.name == "to" and attribute.i == TensorProto.FLOAT16:
                attribute.i = TensorProto.FLOAT
            if node.op_type in ("Constant", "ConstantOfShape") and attribute.t.data_type == TensorProto.FLOAT16:
                value = onnx.numpy_helper.to_array(attribute.t).astype(np.float32)
                attribute.t.CopyFrom(onnx.numpy_helper.from_array(value))
        nodes.append(node)
    nodes.append(helper.make_node("Cast", [result + "/full"], [result], to=TensorProto.FLOAT16))
    del graph.node[:]
    graph.node.extend(nodes)
    del graph.value_info[:]
    onnx.save(proto, to)


def run(path, name, feed, **settings):
    options = ort.SessionOptions()
    options.log_severity_level = 3
    options.enable_cpu_mem_arena = settings.get("arena", False)
    options.enable_mem_pattern = settings.get("arena", False)
    options.intra_op_num_threads = settings.get("threads", 0)
    session = ort.InferenceSession(path, options, providers=["CPUExecutionProvider"])
    times = []
    for _ in range(3):
        start = time.time()
        out = session.run(None, feed)[0]
        times.append(round(time.time() - start, 2))
    print(name, settings, times, flush=True)
    return out.astype(np.float64)


print("machine", ort.__version__, sys.platform)
latent = None
for half in ("encoder", "decoder"):
    path = model(f"vae_{half}_fp16.onnx")
    proto = onnx.load(path)
    print(half, collections.Counter(n.op_type for n in proto.graph.node))
    if half == "encoder":
        shapes = {i.name: list(i.dims) for i in proto.graph.initializer}
        for node in proto.graph.node:
            print("  ", node.op_type, node.name, [shapes.get(i, i) for i in node.input], list(node.output),
                  [(a.name, helper.get_attribute_value(a)) for a in node.attribute if a.type != 4])
    feed = {"image": picture()} if half == "encoder" else {"latent": latent.astype(np.float16)}
    full_precision(path, "/tmp/full.onnx")
    a = run(path, half + " half", feed)
    run(path, half + " half", feed, arena=True)
    b = run("/tmp/full.onnx", half + " full", feed)
    run("/tmp/full.onnx", half + " full", feed, arena=True)
    print("differ by", np.sqrt(np.mean((a - b) ** 2)) / b.std())
    latent = b
