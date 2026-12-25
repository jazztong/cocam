"""Cuts the drawing model into pieces that a phone can prepare one at a time.

The pieces hold no weights. They point into the file that the phone downloads, by position, so that nothing of the model
is passed on here. Shapes are fixed, because the AI chip wants that."""
import bisect
import collections
import os
import sys

import numpy as np
import onnx
import onnxruntime as ort
from onnx import TensorProto, helper, numpy_helper

from common import WORDS, feed, model

PROCESSOR = "_processor"  # In the name of a piece that must not go to the AI chip.
SMALL = 64  # Bytes. Settings such as exponents and shapes are this small, weights are not.


def fields(data, start, end):
    """The fields of a protobuf message: number, where the content starts, and where it ends."""
    def number(at):
        value = shift = 0
        while True:
            byte = data[at]
            value |= (byte & 0x7F) << shift
            at, shift = at + 1, shift + 7
            if byte < 0x80:
                return value, at
    while start < end:
        key, start = number(start)
        kind = key & 7
        if kind == 0:
            _, stop = number(start)
        elif kind == 2:
            size, start = number(start)
            stop = start + size
        else:
            stop = start + {1: 8, 5: 4}[kind]
        yield key >> 3, start, stop
        start = stop


def positions(path):
    """Where the bytes of every weight are in the file."""
    data = np.memmap(path, np.uint8, "r")
    view = memoryview(data)
    found = {}
    for part, start, end in fields(view, 0, len(view)):
        if part != 7:
            continue
        for part2, start2, end2 in fields(view, start, end):
            if part2 != 5:
                continue
            name = raw = None
            for part3, start3, end3 in fields(view, start2, end2):
                if part3 == 8:
                    name = bytes(view[start3:end3]).decode()
                elif part3 == 9:
                    raw = (start3, end3 - start3)
            if raw:
                found[name] = raw
    return found


def without_weights(proto):
    light = onnx.ModelProto()
    light.ir_version = proto.ir_version
    light.opset_import.extend(proto.opset_import)
    light.graph.name = "light"
    light.graph.node.extend(proto.graph.node)
    light.graph.input.extend(proto.graph.input)
    light.graph.output.extend(proto.graph.output)
    light.graph.value_info.extend(proto.graph.value_info)
    for weight in proto.graph.initializer:
        if weight.ByteSize() < 2000:
            light.graph.initializer.append(weight)
        else:
            light.graph.input.append(helper.make_tensor_value_info(weight.name, weight.data_type, weight.dims))
    return light


def resize(proto, size):
    """Makes the drawing model take pictures of another [size]. It was exported for 1024, with that written into it."""
    small = size // 8
    values = {w.name: w for w in proto.graph.initializer if w.data_type == TensorProto.INT64}
    for node in proto.graph.node:
        if node.op_type == "Constant" and node.attribute[0].t.data_type == TensorProto.INT64:
            values[node.output[0]] = node.attribute[0].t
    for value in [*proto.graph.input, *proto.graph.output]:
        dims = value.type.tensor_type.shape.dim
        if len(dims) == 4:
            dims[2].dim_value, dims[3].dim_value = small, 2 * small
    del proto.graph.value_info[:]
    for node in proto.graph.node:
        if node.op_type != "Reshape" or node.input[1] not in values:
            continue
        shape = numpy_helper.to_array(values[node.input[1]]).tolist()
        # High and wide, at one of the three sizes inside the model, or both in one number.
        pairs = {(side, 2 * side): (side * small // 128, side * small // 64) for side in (128, 64, 32)}
        if len(shape) == 4 and tuple(shape[2:]) in pairs:
            shape[2:] = pairs[tuple(shape[2:])]
        elif len(shape) == 4 and tuple(shape[1:3]) in pairs:
            shape[1:3] = pairs[tuple(shape[1:3])]
        elif len(shape) == 3 and shape[1] in (32768, 8192, 2048):
            shape[1] = shape[1] * small * small // 128 ** 2
        else:
            continue
        node.input[1] = node.name + "/resized"
        proto.graph.initializer.append(numpy_helper.from_array(np.array(shape, np.int64), node.name + "/resized"))


def square_groups(graph):
    """Group normalisation comes as one row of half a million numbers per group, which the AI chip's compiler needs very
    long to cut up. The same numbers as a picture give the same result and compile several times as fast."""
    shapes = {v.name: v.type.tensor_type.shape for v in [*graph.input, *graph.value_info, *graph.output]}
    made = {o: n for n in graph.node for o in n.output}
    for node in graph.node:
        if node.op_type != "InstanceNormalization":
            continue
        reshape = made[node.input[0]]
        assert reshape.op_type == "Reshape"
        one, channels, height, width = (d.dim_value for d in shapes[reshape.input[0]].dim)
        groups = shapes[node.input[0]].dim[1].dim_value
        shape = [one, groups, channels // groups * height, width]
        reshape.input[1] = node.name + "/shape"
        graph.initializer.append(numpy_helper.from_array(np.array(shape, np.int64), node.name + "/shape"))
        for name in (node.input[0], node.output[0]):
            del shapes[name].dim[:]
            shapes[name].dim.extend(onnx.TensorShapeProto.Dimension(dim_value=d) for d in shape)


def fix_shapes(path, size):
    """The model without its weights, with everything that only depends on the shapes worked out."""
    proto = onnx.load(path)
    if size != 1024:
        resize(proto, size)
    light = without_weights(proto)
    del light.graph.value_info[:]
    given = {n for n in feed()}
    for value in light.graph.input:
        for dim in value.type.tensor_type.shape.dim:
            if dim.dim_param:
                dim.ClearField("dim_param")
                dim.dim_value = WORDS
    depends = set(given)
    constant = []
    for node in light.graph.node:
        if node.op_type != "Shape" and any(i in depends for i in node.input):
            depends.update(node.output)
        else:
            constant.extend(o for o in node.output if o)
    types = {v.name: v.type.tensor_type.elem_type for v in onnx.shape_inference.infer_shapes(light).graph.value_info}
    probe = onnx.ModelProto()
    probe.CopyFrom(proto)
    del proto
    probe.graph.output.extend(helper.make_tensor_value_info(n, types.get(n, TensorProto.INT64), None) for n in constant)
    onnx.save(probe, "/tmp/probe.onnx")
    del probe
    options = ort.SessionOptions()
    options.graph_optimization_level = ort.GraphOptimizationLevel.ORT_DISABLE_ALL
    session = ort.InferenceSession("/tmp/probe.onnx", options, providers=["CPUExecutionProvider"])
    values = dict(zip(constant, session.run(constant, feed(size=size))))
    del session
    os.remove("/tmp/probe.onnx")
    print("worked out", len(values), "of", len(light.graph.node), "nodes; the largest",
          sorted(((v.nbytes, n) for n, v in values.items()), reverse=True)[:3], flush=True)
    nodes = [n for n in light.graph.node if not all(o in values for o in n.output)]
    del light.graph.node[:]
    light.graph.node.extend(nodes)
    light.graph.initializer.extend(numpy_helper.from_array(np.asarray(v), n) for n, v in values.items())
    light = onnx.shape_inference.infer_shapes(light, strict_mode=True, data_prop=True)
    square_groups(light.graph)
    return light


def split_off_start(graph):
    """Puts what gets the wish and the time ready first. The AI chip gets that part wrong, because it computes in half
    precision, so it stays on the processor, which does it in no time. Returns how many nodes that is."""
    depends = {"sample"}
    start, rest = [], []
    for node in graph.node:
        if any(i in depends for i in node.input) or "_block" in node.name:
            depends.update(node.output)
            rest.append(node)
        else:
            start.append(node)
    del graph.node[:]
    graph.node.extend(start + rest)
    return len(start)


def point_to(weight, file, offset, length):
    """Leaves only where the numbers of [weight] are in the downloaded [file]."""
    weight.data_location = TensorProto.EXTERNAL
    for key, value in (("location", os.path.basename(file)), ("offset", offset), ("length", length)):
        weight.external_data.add(key=key, value=str(value))


def for_size(path, size, folder, name):
    """One of the two small models that read and write pictures, for pictures of [size] and without its weights."""
    proto = onnx.load(path)
    where = positions(path)
    for value in [*proto.graph.input, *proto.graph.output]:
        dims = value.type.tensor_type.shape.dim
        side = size if dims[1].dim_value == 3 else size // 8
        dims[2].dim_value = dims[3].dim_value = side
    del proto.graph.value_info[:]
    proto = onnx.shape_inference.infer_shapes(proto, strict_mode=True, data_prop=True)
    for weight in proto.graph.initializer:
        if weight.name in where and where[weight.name][1] > SMALL:
            weight.ClearField("raw_data")
            point_to(weight, path, *where[weight.name])
    os.makedirs(folder, exist_ok=True)
    file = os.path.join(folder, f"{name}.onnx")
    onnx.save(proto, file)
    beside(path, folder)
    return file


def beside(path, folder):
    link = os.path.join(folder, os.path.basename(path))
    if not os.path.exists(link):
        os.link(os.path.realpath(path), link)


def cut(path, count, folder, size=1024):
    where = positions(path)
    light = fix_shapes(path, size)
    graph = light.graph
    start = split_off_start(graph)
    given = set(feed())
    known = {v.name: v for v in [*graph.input, *graph.value_info, *graph.output]}
    small = {w.name: w for w in graph.initializer}
    last = {}
    for index, node in enumerate(graph.node):
        for name in node.input:
            last[name] = index
    result = [o.name for o in graph.output]
    for name in result:
        last[name] = len(graph.node)
    def size_of(name):
        return int(np.prod([d.dim_value for d in known[name].type.tensor_type.shape.dim])) if name in known else 0

    # How much every node adds to a piece, in weights and in the large pictures at both ends of the model, and what would have to be handed over there.
    done, seen, before = 0, set(), []
    live, handed = set(), []
    for index, node in enumerate(graph.node):
        before.append(done)
        live = {n for n in live if last.get(n, -1) >= index}
        types = {known[n].type.tensor_type.elem_type for n in live}
        size = sum(size_of(n) for n in live)
        handed.append(size if types <= {TensorProto.FLOAT16} else np.inf)
        for name in node.input:
            if name in where and name not in seen:
                seen.add(name)
                done += where[name][1]
        done += sum(size_of(o) for o in node.output) // 8
        live.update(o for o in node.output if o)
    cuts = [0, start]
    first = before[start]
    for piece in range(1, count):
        around = [cut_at(before, first + (done - first) * (piece + side) / count)
                  for cut_at, side in ((bisect.bisect_left, -.3), (bisect.bisect_right, .3))]
        options = [i for i in range(max(around[0], cuts[-1] + 1), around[1]) if np.isfinite(handed[i])]
        if options:
            cuts.append(min(options, key=lambda i: handed[i]))
    cuts.append(len(graph.node))
    os.makedirs(folder, exist_ok=True)
    files = []
    for number, (start, end) in enumerate(zip(cuts, cuts[1:])):
        nodes = graph.node[start:end]
        made = {o for n in nodes for o in n.output}
        used = list(dict.fromkeys(i for n in nodes for i in n.input if i and i not in made))
        inputs, weights, bytes_ = [], [], 0
        for name in used:
            if name in small and len(numpy_helper.to_array(small[name]).tobytes()) <= SMALL or name in small and name not in where:
                weights.append(small[name])
            elif name in where:
                weight = TensorProto()
                weight.name = name
                source = small[name] if name in small else known[name].type.tensor_type
                weight.data_type = source.data_type if name in small else source.elem_type
                weight.dims.extend(source.dims if name in small else [d.dim_value for d in source.shape.dim])
                point_to(weight, path, *where[name])
                weights.append(weight)
                bytes_ += where[name][1]
            else:
                inputs.append(known[name])
        outputs = [known[o] for n in nodes for o in n.output if o and last.get(o, -1) >= end]
        piece = helper.make_model(
            helper.make_graph(nodes, f"piece{number}", inputs, outputs, weights,
                              value_info=[known[o] for o in made if o in known and o not in {v.name for v in outputs}]),
            opset_imports=light.opset_import, ir_version=light.ir_version)
        file = os.path.join(folder, f"unet_{number:02}{PROCESSOR if number == 0 else ''}.onnx")
        onnx.save(piece, file)
        files.append(file)
        print(f"{os.path.basename(file)}: {len(nodes)} nodes, {bytes_ / 1e6:.0f} MB of weights, takes {len(inputs)}, "
              f"gives {[(v.name, [d.dim_value for d in v.type.tensor_type.shape.dim]) for v in outputs]}, "
              f"file {os.path.getsize(file) // 1000} kB", flush=True)
    beside(path, folder)
    return files


def everything(size, folder):
    """All files that the app needs for pictures of [size], in the order in which they run."""
    first = for_size(model("vae_encoder_fp16.onnx"), size, folder, "encoder")
    last = for_size(model("vae_decoder_fp16.onnx"), size, folder, "decoder")
    return [first, *cut(model(), {1024: 12, 768: 8}[size], folder, size), last]


if __name__ == "__main__":
    everything(int(sys.argv[1]), sys.argv[2])
