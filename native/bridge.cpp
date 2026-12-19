#include <jni.h>
#include "llama.h"
#include <algorithm>
#include <atomic>
#include <chrono>
#include <memory>
#include <mutex>
#include <stdexcept>
#include <string>
#include <vector>

namespace {
using Clock = std::chrono::steady_clock;
std::mutex compute;
std::once_flag backend_once;
std::atomic<jlong> cancelled{0};

struct Request {
    jlong id;
    Clock::time_point deadline;
};
bool stop(void* payload) {
    auto& request = *static_cast<Request*>(payload);
    return cancelled.load() == request.id || Clock::now() >= request.deadline;
}
void quiet(ggml_log_level, const char*, void*) {}

std::string run(const std::string& path, const std::string& prompt, Request& request) {
    std::lock_guard<std::mutex> lock(compute);
    if (stop(&request)) return {};
    std::call_once(backend_once, [] {
        llama_log_set(quiet, nullptr);
        llama_backend_init();
    });
    llama_model_params mp = llama_model_default_params();
    mp.n_gpu_layers = 0;
    mp.use_mmap = true;
    mp.use_mlock = false;
    using Model = std::unique_ptr<llama_model, decltype(&llama_model_free)>;
    Model model(llama_model_load_from_file(path.c_str(), mp), llama_model_free);
    if (!model) throw std::runtime_error("model");
    if (stop(&request)) return {};
    const llama_vocab* vocab = llama_model_get_vocab(model.get());
    std::vector<llama_token> tokens(672);
    int n = llama_tokenize(vocab, prompt.data(), static_cast<int>(prompt.size()),
                           tokens.data(), static_cast<int>(tokens.size()), false, true);
    if (n < 0) throw std::length_error("context");
    if (n == 0) return {};
    llama_context_params cp = llama_context_default_params();
    cp.n_ctx = 768;
    cp.n_batch = 128;
    cp.n_ubatch = 128;
    cp.n_threads = 3;
    cp.n_threads_batch = 3;
    cp.no_perf = true;
    using Context = std::unique_ptr<llama_context, decltype(&llama_free)>;
    Context ctx(llama_init_from_model(model.get(), cp), llama_free);
    if (!ctx) throw std::runtime_error("memory");
    llama_set_abort_callback(ctx.get(), stop, &request);
    for (int offset = 0; offset < n; offset += 128) {
        if (stop(&request)) return {};
        auto batch = llama_batch_get_one(tokens.data() + offset, std::min(n - offset, 128));
        if (llama_decode(ctx.get(), batch) != 0) throw std::runtime_error("prompt");
    }
    using Sampler = std::unique_ptr<llama_sampler, decltype(&llama_sampler_free)>;
    Sampler sampler(llama_sampler_init_greedy(), llama_sampler_free);
    if (!sampler) throw std::runtime_error("sampler");
    std::string answer;
    for (int index = 0; index < 64; ++index) {
        if (stop(&request)) return {};
        llama_token token = llama_sampler_sample(sampler.get(), ctx.get(), -1);
        if (llama_vocab_is_eog(vocab, token)) break;
        char piece[1024];
        int count = llama_token_to_piece(vocab, token, piece, sizeof(piece), 0, false);
        if (count < 0) throw std::runtime_error("token");
        answer.append(piece, static_cast<size_t>(count));
        auto nl = answer.find('\n');
        if (nl != std::string::npos) {
            if (answer.find_first_not_of(" \r\t\n") < nl) {
                answer.resize(nl);
                break;
            }
            answer.erase(0, nl + 1);
        }
        if (llama_decode(ctx.get(), llama_batch_get_one(&token, 1)) != 0) throw std::runtime_error("decode");
    }
    // RAII releases the context, sampler and mapped model after every answer.
    return answer;
}

std::string bytes(JNIEnv* e, jbyteArray input) {
    const auto size = e->GetArrayLength(input);
    std::string value(size, '\0');
    e->GetByteArrayRegion(input, 0, size, reinterpret_cast<jbyte*>(value.data()));
    return value;
}
}
extern "C" JNIEXPORT jbyteArray JNICALL
Java_ua_svitlo_study_LocalEngine_generate(JNIEnv* e, jobject, jbyteArray path, jbyteArray prompt, jlong id) {
    try {
        Request request{id, Clock::now() + std::chrono::seconds(75)};
        std::string result = run(bytes(e, path), bytes(e, prompt), request);
        auto out = e->NewByteArray(static_cast<jsize>(result.size()));
        if (out && !result.empty()) e->SetByteArrayRegion(out, 0, static_cast<jsize>(result.size()),
                                        reinterpret_cast<const jbyte*>(result.data()));
        return out;
    } catch (const std::length_error&) {
        e->ThrowNew(e->FindClass("java/lang/IllegalArgumentException"), "context");
    } catch (...) {
        e->ThrowNew(e->FindClass("java/lang/IllegalStateException"), "local inference");
    }
    return nullptr;
}
extern "C" JNIEXPORT void JNICALL
Java_ua_svitlo_study_LocalEngine_cancel(JNIEnv*, jobject, jlong id) {
    cancelled.store(id);
}
