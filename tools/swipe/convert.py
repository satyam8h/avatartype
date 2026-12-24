#!/usr/bin/env python3
# Copyright (C) 2026 The Avatartype authors. All rights reserved.
#
# Writes the FUTO Swipe encoder (model_fp32.pte, ExecuTorch) in the plain format that libnative/swipe reads.
# The numbers are the same, only rounded to 16 bits and put in another order. The weights stay under the
# FUTO Model Weights License 1.0, see app/src/main/assets/ime/swipe/LICENSE-FUTO-Swipe.md.
#
# Source: https://huggingface.co/futo-org/futo-swipe, honorable_sturgeon/model_fp32.pte
# Needs: pip install executorch==1.5.1 torch
# Usage: convert.py model_fp32.pte app/src/main/assets/ime/swipe/encoder.bin
import hashlib
import re
import struct
import sys

import numpy as np
from executorch.exir._serialize._program import deserialize_pte_binary

SOURCE_SHA256 = "725242bab5d14345e96ff214e8de2bfbc1f962c232d320df9c24cb82ffd1fbaf"
MAGIC = b"AVSWIPE1"

raw = open(sys.argv[1], "rb").read()
assert hashlib.sha256(raw).hexdigest() == SOURCE_SHA256, "not the model this converter was written for"
file = deserialize_pte_binary(raw)
plan = file.program.execution_plan[0]
named = {re.sub(r"^p_encoder_|_[0-9a-f]{64}$", "", key): file.named_data.buffers[entry.buffer_index]
         for key, entry in file.named_data.pte_data.items()}


def weight(name, *shape):
    return np.frombuffer(named[name], np.float32).reshape(shape)


def constant(index):
    """The scales inside the blocks have no name, only a place in the program."""
    tensor = plan.values[index].val
    return np.frombuffer(file.program.constant_buffer[tensor.data_buffer_idx].storage, np.float32).reshape(256)


# Matrices are written input first: one row for every input channel.
tensors = [weight(f"savgol_{name}_weight", 7) for name in ("d1_x", "d2_x", "d1_curv")]
assert (weight("savgol_d1_x_weight", 7) == weight("savgol_d1_y_weight", 7)).all()
assert (weight("savgol_d2_x_weight", 7) == weight("savgol_d2_y_weight", 7)).all()
tensors += [weight("backbone_input_conv_weight", 128, 7, 8).transpose(1, 2, 0), weight("backbone_input_conv_bias", 128)]
for i in range(5):
    block = f"backbone_blocks_{i}_"
    tensors += [
        weight(block + "dwconv_weight", 7, 128), weight(block + "dwconv_bias", 128),
        weight(block + "pwconv1_weight", 512, 128).T, weight(block + "pwconv1_bias", 512),
        constant(2 * i), constant(2 * i + 1),
        weight(block + "pwconv2_weight", 128, 256).T, weight(block + "pwconv2_bias", 128),
        weight(block + "se_fc1_weight", 32, 128).T, weight(block + "se_fc1_bias", 32),
        weight(block + "se_fc2_weight", 128, 32).T, weight(block + "se_fc2_bias", 128),
    ]
tensors += [
    weight("adapter_0_weight", 256, 2, 128).transpose(1, 2, 0), weight("adapter_0_bias", 256),
    weight("spatial_head_lambda_proj_weight", 1, 256).T, weight("spatial_head_lambda_proj_bias", 1),
    weight("spatial_head_coeff_proj_weight", 64, 256).T, weight("spatial_head_coeff_proj_bias", 64),
]
numbers = np.concatenate([t.reshape(-1) for t in tensors])
assert np.abs(numbers).max() < 65000
with open(sys.argv[2], "wb") as out:
    out.write(MAGIC + struct.pack("<I", numbers.size) + numbers.astype("<f2").tobytes())
print(f"{numbers.size} numbers, largest rounding error {np.abs(numbers - numbers.astype('<f2')).max():.2g}")
