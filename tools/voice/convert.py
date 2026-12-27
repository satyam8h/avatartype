#!/usr/bin/env python3
# Copyright (C) 2026 The Avatartype authors. All rights reserved.
"""Packs AI4Bharat's Hindi speech model for libnative/voice: python3 convert.py MODEL.onnx VOCAB.json OUT.gguf [q4_0|q8_0|mix]

The weights are shrunk to 4 or 8 bits each and the letters of other scripts are left out; nothing is trained. See docs/voice.md for the source and its licence.
Needs onnx, numpy and gguf from PyPI.
"""
import json
import sys

import gguf
import numpy as np
import onnx
from onnx import numpy_helper

LAYERS = 17
SMALL = {"q4_0": gguf.GGMLQuantizationType.Q4_0, "q8_0": gguf.GGMLQuantizationType.Q8_0}
F32 = gguf.GGMLQuantizationType.F32


def main():
    source, vocabulary, target = sys.argv[1:4]
    size = sys.argv[4] if len(sys.argv) > 4 else "q4_0"
    small = SMALL["q4_0" if size == "mix" else size]
    graph = onnx.load(source).graph
    weights = {t.name: numpy_helper.to_array(t).astype(np.float32) for t in graph.initializer
               if t.data_type in (onnx.TensorProto.FLOAT, onnx.TensorProto.FLOAT16)}
    # The export has lost the names of the matrices; the nodes that use them still have theirs.
    by_node = {}
    for node in graph.node:
        for name in node.input:
            if name in weights and node.op_type in ("MatMul", "Conv"):
                by_node.setdefault(node.name, []).append(weights[name])

    out = gguf.GGUFWriter(target, "avatartype-voice")
    out.add_uint32("voice.version", 1)
    out.add_uint32("voice.layers", LAYERS)
    out.add_string("voice.language", "hi")
    out.add_string("general.name", "IndicConformer Hindi (CTC), packed for Avatartype")
    out.add_string("general.author", "AI4Bharat (model, MIT licence); ONNX export by trysem (CC BY 4.0)")
    tokens = json.load(open(vocabulary, encoding="utf-8"))
    tokens = tokens if isinstance(tokens, list) else [t for t, _ in sorted(tokens.items(), key=lambda x: x[1])]
    # The network knows 22 languages. Only what Hindi is written with stays, so it can't slip into another script.
    kept = [i for i, t in enumerate(tokens) if t.strip("\u2581") == "" and t or
            t != "<unk>" and all("\u0900" <= c <= "\u0963" or c == "\u2581" for c in t)]
    out.add_array("voice.tokens", [tokens[i] for i in kept])
    kept.append(len(tokens))  # nothing new

    def add(name, value, kind=F32):
        value = np.ascontiguousarray(value.astype(np.float32))
        out.add_tensor(name, value if kind == F32 else gguf.quants.quantize(value, kind), raw_dtype=kind)

    def matrix(name, node):
        """MatMul keeps its matrix as (in, out), ggml multiplies with (out, in)."""
        # The two big matrices of each feed-forward part are most of the file and suffer least from 4 bits.
        is_big = name[-5:] in ("f1a.w", "f1b.w", "f2a.w", "f2b.w") or name == "pre.out.w"
        add(name, by_node[node][0].T, SMALL["q8_0"] if size == "mix" and not is_big else small)

    pre = "encoder.pre_encode."
    add("pre.conv0.w", weights[pre + "conv.0.weight"].reshape(512, 9))
    add("pre.conv0.b", weights[pre + "conv.0.bias"])
    # Most of the work before the layers. More than 4 bits, because everything after it depends on it.
    add("pre.conv1.w", weights[pre + "conv.2.weight"].reshape(512, 512 * 9), SMALL["q8_0"])
    add("pre.conv1.b", weights[pre + "conv.2.bias"])
    matrix("pre.out.w", "/pre_encode/out/MatMul")
    add("pre.out.b", weights[pre + "out.bias"])
    for i in range(LAYERS):
        old, node, new = f"encoder.layers.{i}.", f"/layers.{i}/", f"l{i}."
        for a, b in (("norm_feed_forward1", "n1"), ("norm_self_att", "n2"), ("norm_conv", "n3"),
                     ("norm_feed_forward2", "n4"), ("norm_out", "n5")):
            add(new + b + ".w", weights[old + a + ".weight"])
            add(new + b + ".b", weights[old + a + ".bias"])
        for a, b in (("feed_forward1/linear1", "f1a"), ("feed_forward1/linear2", "f1b"), ("self_attn/linear_q", "q"),
                     ("self_attn/linear_k", "k"), ("self_attn/linear_v", "v"), ("self_attn/linear_out", "o"),
                     ("feed_forward2/linear1", "f2a"), ("feed_forward2/linear2", "f2b")):
            matrix(new + b + ".w", node + a + "/MatMul")
            add(new + b + ".b", weights[old + a.replace("/", ".") + ".bias"])
        matrix(new + "pos.w", node + "self_attn/linear_pos/MatMul")
        add(new + "u", weights[old + "self_attn.pos_bias_u"])
        add(new + "v0", weights[old + "self_attn.pos_bias_v"])
        for a, b in (("pointwise_conv1", "c1"), ("pointwise_conv2", "c2")):
            add(new + b + ".w", weights[old + f"conv.{a}.weight"][:, :, 0],
                SMALL["q8_0"] if size == "mix" else small)
            add(new + b + ".b", weights[old + f"conv.{a}.bias"])
        width, bias = by_node[node + "conv/depthwise_conv/Conv"]
        add(new + "dw.w", width.reshape(512, 31))
        add(new + "dw.b", bias)
    add("ctc.w", weights["ctc_decoder.decoder_layers.0.weight"][kept, :, 0], SMALL["q8_0"])
    add("ctc.b", weights["ctc_decoder.decoder_layers.0.bias"][kept])
    out.write_header_to_file()
    out.write_kv_data_to_file()
    out.write_tensors_to_file()
    out.close()


if __name__ == "__main__":
    main()
