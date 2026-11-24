// Host regression: include the production generation loop and replace only llama runtime calls.
// Build with -ffunction-sections -fdata-sections -Wl,--gc-sections so unused JNI exports
// do not require the Android runtime or a GGUF model.
#ifndef __ANDROID__
// Android allocator option in the unused nativeClose export; glibc has no M_PURGE.
#define M_PURGE 0
#endif
#include "../../main/cpp/zimu_llm.cpp"

#include <cassert>
#include <iostream>

namespace {
std::vector<std::string> pieces;
size_t next_piece = 0;
int generated_decodes = 0;
int decode_status = 0;
constexpr llama_token prompt_token = 1000;

void reset(std::vector<std::string> output) {
    pieces = std::move(output);
    next_piece = 0;
    generated_decodes = 0;
    decode_status = 0;
}
}

uint32_t llama_n_ctx(const llama_context *) { return 1024; }
llama_memory_t llama_get_memory(const llama_context *) { return nullptr; }
void llama_memory_clear(llama_memory_t, bool) {}
bool llama_memory_seq_rm(llama_memory_t, llama_seq_id, llama_pos, llama_pos) { return true; }
void llama_free(llama_context *) {}
void llama_model_free(llama_model *) {}

int32_t llama_tokenize(const llama_vocab *, const char *, int32_t, llama_token * tokens,
                       int32_t capacity, bool, bool) {
    if (capacity < 1) {
        return -1;
    }
    tokens[0] = prompt_token;
    return 1;
}

llama_batch llama_batch_get_one(llama_token * tokens, int32_t count) {
    llama_batch batch{};
    batch.token = tokens;
    batch.n_tokens = count;
    return batch;
}

int32_t llama_decode(llama_context *, llama_batch batch) {
    if (batch.token[0] != prompt_token) {
        generated_decodes++;
        return decode_status;
    }
    return 0;
}

llama_sampler * llama_sampler_init_greedy() {
    return reinterpret_cast<llama_sampler *>(1);
}
void llama_sampler_free(llama_sampler *) {}
void llama_sampler_accept(llama_sampler *, llama_token) {}
llama_token llama_sampler_sample(llama_sampler *, llama_context *, int32_t) {
    return next_piece < pieces.size() ? static_cast<llama_token>(++next_piece) : 0;
}
bool llama_vocab_is_eog(const llama_vocab *, llama_token token) { return token == 0; }
int32_t llama_token_to_piece(const llama_vocab *, llama_token token, char * buffer,
                             int32_t capacity, int32_t, bool) {
    const std::string & piece = pieces.at(static_cast<size_t>(token - 1));
    if (capacity < static_cast<int32_t>(piece.size())) {
        return -static_cast<int32_t>(piece.size());
    }
    std::memcpy(buffer, piece.data(), piece.size());
    return static_cast<int32_t>(piece.size());
}

int main() {
    for (const std::string architecture : {"qwen35", "hunyuan-dense"}) {
        TranslationState state;
        state.architecture = architecture;

        // Preserve a newline and the remaining bytes of that SAME token, then sample again.
        reset({"第一句。\n第二", "句。", "\n尾句。"});
        assert(translate(state, "source", "zh-CN", 8) == "第一句。\n第二句。\n尾句。");
        assert(state.last_eos_reached);
        assert(state.last_tokens == 3);
        assert(generated_decodes == 3);

        // Whitespace tokens also consume the generation budget; they cannot invent EOG.
        reset({"\n", "one\n", "two\n", "three", "four", "five", "six", "seven"});
        assert(translate(state, "source", "en", 8) == "\none\ntwo\nthreefourfivesixseven");
        assert(!state.last_eos_reached);
        assert(state.last_tokens == state.last_generation_budget);
        assert(generated_decodes == 8);

        // A cancellation/decode error after a newline must still propagate, not return success.
        reset({"first\nsecond"});
        decode_status = 2;
        state.abort_requested.store(true);
        bool cancelled = false;
        try {
            translate(state, "source", "en", 8);
        } catch (const std::runtime_error & error) {
            cancelled = std::string(error.what()) == "翻译已取消";
        }
        assert(cancelled);
        assert(!state.last_eos_reached);
        assert(generated_decodes == 1);
        state.abort_requested.store(false);
    }
    std::cout << "GGUF generation regressions passed (Qwen and HY-MT; 6 cases)\n";
}
