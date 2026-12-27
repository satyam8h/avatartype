/*
 * Copyright (C) 2026 The Avatartype authors. All rights reserved.
 */

#include "recognizer.h"

#include <algorithm>
#include <cmath>
#include <cstdio>
#include <cstring>
#include <map>

#include "ggml-alloc.h"
#include "ggml-backend.h"
#include "ggml-cpu.h"
#include "ggml.h"
#include "gguf.h"

namespace avatartype {

namespace {

constexpr int kWidth = 512, kHeads = 8, kHead = kWidth / kHeads, kKernel = 31, kBands = 80, kGraphSize = 4096;
/** The network gives one answer for every 4 frames of 10 ms. */
constexpr float kStepSeconds = 0.04f;

struct Layer {
    ggml_tensor *n1w, *n1b, *n2w, *n2b, *n3w, *n3b, *n4w, *n4b, *n5w, *n5b;
    ggml_tensor *f1aw, *f1ab, *f1bw, *f1bb, *f2aw, *f2ab, *f2bw, *f2bb;
    ggml_tensor *qw, *qb, *kw, *kb, *vw, *vb, *ow, *ob, *pos, *u, *v;
    ggml_tensor *c1w, *c1b, *c2w, *c2b, *dw, *db;
};

}  // namespace

struct Recognizer::Model {
    ggml_context *weights = nullptr;
    std::vector<ggml_backend_buffer_t> buffers;
    ggml_backend_t cpu = nullptr;
    ggml_gallocr_t allocator = nullptr;
    std::vector<std::string> tokens;
    std::vector<Layer> layers;
    ggml_tensor *conv0w, *conv0b, *conv1w, *conv1b, *outw, *outb, *ctcw, *ctcb;

    ~Model() {
        if (allocator) ggml_gallocr_free(allocator);
        for (ggml_backend_buffer_t b : buffers) ggml_backend_buffer_free(b);
        if (weights) ggml_free(weights);
        if (cpu) ggml_backend_free(cpu);
    }
};

Recognizer::Recognizer(std::unique_ptr<Model> model) : mModel(std::move(model)) {}
Recognizer::~Recognizer() = default;

namespace {

/** Memory in which the processor can multiply this matrix faster, or null if there is none. */
ggml_backend_buffer_type_t fasterMemory(ggml_backend_t cpu, ggml_tensor *w) {
    if (!ggml_is_quantized(w->type)) return nullptr;
    ggml_backend_dev_t device = ggml_backend_get_device(cpu);
    ggml_backend_reg_t reg = ggml_backend_dev_backend_reg(device);
    auto extra = reinterpret_cast<ggml_backend_dev_get_extra_bufts_t>(
            ggml_backend_reg_get_proc_address(reg, "ggml_backend_dev_get_extra_bufts"));
    if (!extra) return nullptr;
    for (ggml_backend_buffer_type_t *type = extra(device); type && *type; type++) {
        ggml_init_params params = {ggml_tensor_overhead() * 8, nullptr, true};
        ggml_context *ctx = ggml_init(params);
        ggml_tensor *a = ggml_new_tensor_2d(ctx, w->type, w->ne[0], w->ne[1]);
        ggml_tensor *product = ggml_mul_mat(ctx, a, ggml_new_tensor_2d(ctx, GGML_TYPE_F32, w->ne[0], 64));
        ggml_backend_buffer_t probe = ggml_backend_buft_alloc_buffer(*type, 0);
        a->buffer = probe;
        const bool isUsable = ggml_backend_dev_supports_op(device, product);
        a->buffer = nullptr;
        ggml_backend_buffer_free(probe);
        ggml_free(ctx);
        if (isUsable) return *type;
    }
    return nullptr;
}

}  // namespace

std::unique_ptr<Recognizer> Recognizer::open(const std::string &path, const int threads, std::string *error) {
    const auto fail = [&](const char *why) {
        if (error) *error = why;
        return nullptr;
    };
    ggml_log_set([](ggml_log_level, const char *, void *) {}, nullptr);
    auto model = std::make_unique<Model>();
    gguf_init_params params = {true, &model->weights};
    gguf_context *file = gguf_init_from_file(path.c_str(), params);
    if (!file) return fail("not a voice pack");
    const std::unique_ptr<gguf_context, void (*)(gguf_context *)> closer(file, gguf_free);
    const int64_t kind = gguf_find_key(file, "general.architecture"), version = gguf_find_key(file, "voice.version"),
                  count = gguf_find_key(file, "voice.layers"), list = gguf_find_key(file, "voice.tokens");
    if (kind < 0 || gguf_get_kv_type(file, kind) != GGUF_TYPE_STRING ||
        strcmp(gguf_get_val_str(file, kind), "avatartype-voice") != 0) return fail("not a voice pack");
    if (version < 0 || gguf_get_kv_type(file, version) != GGUF_TYPE_UINT32 || gguf_get_val_u32(file, version) != 1 ||
        count < 0 || gguf_get_kv_type(file, count) != GGUF_TYPE_UINT32 || gguf_get_val_u32(file, count) > 64 ||
        list < 0 || gguf_get_kv_type(file, list) != GGUF_TYPE_ARRAY || gguf_get_arr_type(file, list) != GGUF_TYPE_STRING) {
        return fail("made for another version");
    }
    for (size_t i = 0; i < gguf_get_arr_n(file, list); i++) model->tokens.emplace_back(gguf_get_arr_str(file, list, i));

    bool isComplete = true;
    const auto find = [&](const std::string &name, const int64_t a, const int64_t b = 1) {
        ggml_tensor *t = ggml_get_tensor(model->weights, name.c_str());
        // The sizes are checked, so that a damaged file can't make the network read past its memory.
        if (!t || t->ne[0] != a || t->ne[1] != b || t->ne[2] != 1 || t->ne[3] != 1 ||
            (!ggml_is_quantized(t->type) && t->type != GGML_TYPE_F32)) isComplete = false;
        return t;
    };
    const auto vector = [&](const std::string &name, const int64_t a, const int64_t b = 1) {
        ggml_tensor *t = find(name, a, b);
        if (t && t->type != GGML_TYPE_F32) isComplete = false;
        return t;
    };
    Model &m = *model;
    const int64_t answers = static_cast<int64_t>(m.tokens.size()) + 1;
    m.conv0w = vector("pre.conv0.w", 9, kWidth);
    m.conv0b = vector("pre.conv0.b", kWidth);
    m.conv1w = find("pre.conv1.w", 9 * kWidth, kWidth);
    m.conv1b = vector("pre.conv1.b", kWidth);
    m.outw = find("pre.out.w", kWidth * kBands / 4, kWidth);
    m.outb = vector("pre.out.b", kWidth);
    m.ctcw = find("ctc.w", kWidth, answers);
    m.ctcb = vector("ctc.b", answers);
    for (uint32_t i = 0; i < gguf_get_val_u32(file, count); i++) {
        const std::string p = "l" + std::to_string(i) + ".";
        Layer l{};
        l.n1w = vector(p + "n1.w", kWidth); l.n1b = vector(p + "n1.b", kWidth);
        l.n2w = vector(p + "n2.w", kWidth); l.n2b = vector(p + "n2.b", kWidth);
        l.n3w = vector(p + "n3.w", kWidth); l.n3b = vector(p + "n3.b", kWidth);
        l.n4w = vector(p + "n4.w", kWidth); l.n4b = vector(p + "n4.b", kWidth);
        l.n5w = vector(p + "n5.w", kWidth); l.n5b = vector(p + "n5.b", kWidth);
        l.f1aw = find(p + "f1a.w", kWidth, 4 * kWidth); l.f1ab = vector(p + "f1a.b", 4 * kWidth);
        l.f1bw = find(p + "f1b.w", 4 * kWidth, kWidth); l.f1bb = vector(p + "f1b.b", kWidth);
        l.f2aw = find(p + "f2a.w", kWidth, 4 * kWidth); l.f2ab = vector(p + "f2a.b", 4 * kWidth);
        l.f2bw = find(p + "f2b.w", 4 * kWidth, kWidth); l.f2bb = vector(p + "f2b.b", kWidth);
        l.qw = find(p + "q.w", kWidth, kWidth); l.qb = vector(p + "q.b", kWidth);
        l.kw = find(p + "k.w", kWidth, kWidth); l.kb = vector(p + "k.b", kWidth);
        l.vw = find(p + "v.w", kWidth, kWidth); l.vb = vector(p + "v.b", kWidth);
        l.ow = find(p + "o.w", kWidth, kWidth); l.ob = vector(p + "o.b", kWidth);
        l.pos = find(p + "pos.w", kWidth, kWidth);
        l.u = vector(p + "u", kHead, kHeads); l.v = vector(p + "v0", kHead, kHeads);
        l.c1w = find(p + "c1.w", kWidth, 2 * kWidth); l.c1b = vector(p + "c1.b", 2 * kWidth);
        l.c2w = find(p + "c2.w", kWidth, kWidth); l.c2b = vector(p + "c2.b", kWidth);
        l.dw = vector(p + "dw.w", kKernel, kWidth); l.db = vector(p + "dw.b", kWidth);
        m.layers.push_back(l);
    }
    if (!isComplete) return fail("the file is incomplete");

    m.cpu = ggml_backend_cpu_init();
    ggml_backend_cpu_set_n_threads(m.cpu, threads);
    std::map<ggml_backend_buffer_type_t, std::vector<ggml_tensor *>> places;
    for (ggml_tensor *t = ggml_get_first_tensor(m.weights); t; t = ggml_get_next_tensor(m.weights, t)) {
        ggml_backend_buffer_type_t type = fasterMemory(m.cpu, t);
        places[type ? type : ggml_backend_cpu_buffer_type()].push_back(t);
    }
    FILE *f = fopen(path.c_str(), "rb");
    if (!f) return fail("the file can't be read");
    std::vector<char> bytes;
    bool isRead = true;
    for (auto &place : places) {
        size_t size = 0;
        const size_t alignment = ggml_backend_buft_get_alignment(place.first);
        for (ggml_tensor *t : place.second) size += GGML_PAD(ggml_backend_buft_get_alloc_size(place.first, t), alignment);
        ggml_backend_buffer_t buffer = ggml_backend_buft_alloc_buffer(place.first, size + alignment);
        if (!buffer) { isRead = false; break; }
        ggml_backend_buffer_set_usage(buffer, GGML_BACKEND_BUFFER_USAGE_WEIGHTS);
        m.buffers.push_back(buffer);
        ggml_tallocr allocator = ggml_tallocr_new(buffer);
        for (ggml_tensor *t : place.second) {
            ggml_tallocr_alloc(&allocator, t);
            const int64_t id = gguf_find_tensor(file, t->name);
            bytes.resize(ggml_nbytes(t));
            isRead = isRead && fseek(f, static_cast<long>(gguf_get_data_offset(file) + gguf_get_tensor_offset(file, id)), SEEK_SET) == 0 &&
                     fread(bytes.data(), 1, bytes.size(), f) == bytes.size();
            if (!isRead) break;
            ggml_backend_tensor_set(t, bytes.data(), 0, bytes.size());
        }
        if (!isRead) break;
    }
    fclose(f);
    if (!isRead) return fail("the file is incomplete");
    m.allocator = ggml_gallocr_new(ggml_backend_cpu_buffer_type());
    return std::unique_ptr<Recognizer>(new Recognizer(std::move(model)));
}

namespace {

ggml_tensor *norm(ggml_context *c, ggml_tensor *x, ggml_tensor *w, ggml_tensor *b) {
    return ggml_add(c, ggml_mul(c, ggml_norm(c, x, 1e-5f), w), b);
}

ggml_tensor *linear(ggml_context *c, ggml_tensor *x, ggml_tensor *w, ggml_tensor *b) {
    return ggml_add(c, ggml_mul_mat(c, w, x), b);
}

ggml_tensor *feedForward(ggml_context *c, ggml_tensor *x, ggml_tensor *nw, ggml_tensor *nb, ggml_tensor *aw, ggml_tensor *ab,
                         ggml_tensor *bw, ggml_tensor *bb) {
    ggml_tensor *y = ggml_silu(c, linear(c, norm(c, x, nw, nb), aw, ab));
    return ggml_add(c, x, ggml_scale(c, linear(c, y, bw, bb), 0.5f));
}

/** Every head compares every moment with every other one, by what is there and by how far away it is. */
ggml_tensor *attention(ggml_context *c, ggml_tensor *x, const Layer &l, ggml_tensor *distances) {
    const int64_t n = x->ne[1];
    const auto split = [&](ggml_tensor *t, const int64_t length) { return ggml_reshape_3d(c, t, kHead, kHeads, length); };
    ggml_tensor *q = split(linear(c, x, l.qw, l.qb), n);
    ggml_tensor *k = ggml_cont(c, ggml_permute(c, split(linear(c, x, l.kw, l.kb), n), 0, 2, 1, 3));  // head, n, heads
    ggml_tensor *v = ggml_cont(c, ggml_permute(c, split(linear(c, x, l.vw, l.vb), n), 1, 2, 0, 3));  // n, head, heads
    ggml_tensor *p = ggml_cont(c, ggml_permute(c, split(ggml_mul_mat(c, l.pos, distances), 2 * n - 1), 0, 2, 1, 3));
    ggml_tensor *qu = ggml_cont(c, ggml_permute(c, ggml_add(c, q, l.u), 0, 2, 1, 3));
    ggml_tensor *qv = ggml_cont(c, ggml_permute(c, ggml_add(c, q, l.v), 0, 2, 1, 3));
    ggml_tensor *content = ggml_mul_mat(c, k, qu);  // n, n, heads
    ggml_tensor *place = ggml_mul_mat(c, p, qv);    // 2n - 1, n, heads
    // Row i holds the distances from i; they start one later in every row before it. Shifting is reading the same numbers
    // with rows that are one shorter: entry (j, i) is at (n - 1 - i + j, i).
    place = ggml_view_3d(c, place, n, n, kHeads, place->nb[1] - place->nb[0], place->nb[2], (n - 1) * place->nb[0]);
    ggml_tensor *scores = ggml_scale(c, ggml_add(c, content, place), 1.0f / std::sqrt(static_cast<float>(kHead)));
    ggml_tensor *mixed = ggml_mul_mat(c, v, ggml_soft_max(c, scores));  // head, n, heads
    mixed = ggml_cont_2d(c, ggml_permute(c, mixed, 0, 2, 1, 3), kWidth, n);
    return linear(c, mixed, l.ow, l.ob);
}

ggml_tensor *convolution(ggml_context *c, ggml_tensor *x, const Layer &l) {
    const int64_t n = x->ne[1];
    ggml_tensor *y = linear(c, x, l.c1w, l.c1b);  // 1024, n
    ggml_tensor *value = ggml_view_2d(c, y, kWidth, n, y->nb[1], 0);
    ggml_tensor *gate = ggml_view_2d(c, y, kWidth, n, y->nb[1], kWidth * y->nb[0]);
    y = ggml_mul(c, value, ggml_sigmoid(c, ggml_cont(c, gate)));
    // Every channel is filtered on its own: an image of one row per channel.
    y = ggml_cont(c, ggml_transpose(c, y));  // n, 512
    y = ggml_reshape_4d(c, y, n, 1, kWidth, 1);
    y = ggml_conv_2d_dw_direct(c, ggml_reshape_4d(c, l.dw, kKernel, 1, 1, kWidth), y, 1, 1, kKernel / 2, 0, 1, 1);
    y = ggml_cont(c, ggml_transpose(c, ggml_reshape_2d(c, y, n, kWidth)));
    y = ggml_silu(c, ggml_add(c, y, l.db));
    return linear(c, y, l.c2w, l.c2b);
}

/** A 3 x 3 filter over time and pitch that halves both. in: pitch, time, channels. The filter is a matrix, so that it can
 * be one with few bits. */
ggml_tensor *halve(ggml_context *c, ggml_tensor *x, ggml_tensor *w, ggml_tensor *b) {
    ggml_tensor *shape = ggml_new_tensor_4d(c, GGML_TYPE_F32, 3, 3, x->ne[2], 1);
    // Every output place becomes a column with the 9 values around it, for every channel.
    ggml_tensor *around = ggml_im2col(c, shape, x, 2, 2, 1, 1, 1, 1, true, GGML_TYPE_F32);
    ggml_tensor *y = ggml_mul_mat(c, w, ggml_reshape_2d(c, around, around->ne[0], around->ne[1] * around->ne[2]));
    y = ggml_relu(c, ggml_add(c, y, b));
    return ggml_reshape_3d(c, y, w->ne[1], around->ne[1], around->ne[2]);  // channels, pitch, time
}

}  // namespace

Heard Recognizer::listen(const float *samples, size_t count) {
    Heard heard;
    mIsCancelled = false;
    // Too short for the filters, and no word is that short.
    if (count < kSampleRate / 10) return heard;
    count = std::min(count, static_cast<size_t>(kSampleRate) * kMaxSeconds);
    const std::vector<float> mel = melFrames(samples, count);
    const int64_t frames = static_cast<int64_t>(mel.size()) / kBands;
    Model &m = *mModel;

    ggml_init_params params = {ggml_tensor_overhead() * kGraphSize + ggml_graph_overhead_custom(kGraphSize, false), nullptr, true};
    ggml_context *c = ggml_init(params);
    ggml_tensor *input = ggml_new_tensor_3d(c, GGML_TYPE_F32, kBands, frames, 1);
    ggml_set_input(input);
    ggml_tensor *x = halve(c, input, m.conv0w, m.conv0b);
    x = halve(c, ggml_cont(c, ggml_permute(c, x, 2, 0, 1, 3)), m.conv1w, m.conv1b);  // 512, 20, n
    const int64_t n = x->ne[2];
    x = ggml_cont(c, ggml_permute(c, x, 1, 0, 2, 3));  // pitch, channels, n
    x = linear(c, ggml_reshape_2d(c, x, x->ne[0] * x->ne[1], n), m.outw, m.outb);
    x = ggml_scale(c, x, std::sqrt(static_cast<float>(kWidth)));
    ggml_tensor *distances = ggml_new_tensor_2d(c, GGML_TYPE_F32, kWidth, 2 * n - 1);
    ggml_set_input(distances);
    for (const Layer &l : m.layers) {
        x = feedForward(c, x, l.n1w, l.n1b, l.f1aw, l.f1ab, l.f1bw, l.f1bb);
        x = ggml_add(c, x, attention(c, norm(c, x, l.n2w, l.n2b), l, distances));
        x = ggml_add(c, x, convolution(c, norm(c, x, l.n3w, l.n3b), l));
        x = feedForward(c, x, l.n4w, l.n4b, l.f2aw, l.f2ab, l.f2bw, l.f2bb);
        x = norm(c, x, l.n5w, l.n5b);
    }
    x = linear(c, x, m.ctcw, m.ctcb);
    ggml_set_output(x);
    ggml_cgraph *graph = ggml_new_graph_custom(c, kGraphSize, false);
    ggml_build_forward_expand(graph, x);
    if (!ggml_gallocr_alloc_graph(m.allocator, graph)) {
        ggml_free(c);
        return heard;
    }
    ggml_backend_tensor_set(input, mel.data(), 0, mel.size() * sizeof(float));
    std::vector<float> waves(static_cast<size_t>(kWidth) * (2 * n - 1));
    for (int64_t i = 0; i < 2 * n - 1; i++) {
        const float distance = static_cast<float>(n - 1 - i);
        for (int k = 0; k < kWidth; k += 2) {
            const float speed = std::exp(static_cast<float>(k) * -std::log(10000.0f) / kWidth);
            waves[i * kWidth + k] = std::sin(distance * speed);
            waves[i * kWidth + k + 1] = std::cos(distance * speed);
        }
    }
    ggml_backend_tensor_set(distances, waves.data(), 0, waves.size() * sizeof(float));
    ggml_backend_cpu_set_abort_callback(m.cpu, [](void *flag) { return static_cast<std::atomic<bool> *>(flag)->load(); }, &mIsCancelled);
    if (ggml_backend_graph_compute(m.cpu, graph) != GGML_STATUS_SUCCESS) {
        heard.isCancelled = true;
        ggml_free(c);
        return heard;
    }

    // The likeliest token of every moment; repeated ones count once, and the last one means "nothing new".
    const int64_t answers = x->ne[0], blank = answers - 1;
    std::vector<float> scores(static_cast<size_t>(answers) * n);
    ggml_backend_tensor_get(x, scores.data(), 0, scores.size() * sizeof(float));
    ggml_free(c);
    int64_t before = blank, lastLetter = -1;
    for (int64_t i = 0; i < n; i++) {
        const float *row = scores.data() + i * answers;
        const int64_t best = std::max_element(row, row + answers) - row;
        if (best != blank) lastLetter = i;
        if (best != blank && best != before) heard.text += m.tokens[best];
        before = best;
    }
    heard.silenceAtEnd = static_cast<float>(n - 1 - lastLetter) * kStepSeconds;
    // "▁" stands for a space.
    static const std::string space = "\xe2\x96\x81";
    for (size_t at = 0; (at = heard.text.find(space, at)) != std::string::npos;) heard.text.replace(at, space.size(), " ");
    heard.text.erase(0, heard.text.find_first_not_of(' ') == std::string::npos ? heard.text.size() : heard.text.find_first_not_of(' '));
    return heard;
}

}  // namespace avatartype
