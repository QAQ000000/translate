#include <jni.h>

#include <chrono>
#include <memory>
#include <mutex>
#include <stdexcept>
#include <string>
#include <unordered_map>

#include "bergamot_completion.h"
#include "translator/parser.h"
#include "translator/response.h"
#include "translator/response_options.h"
#include "translator/service.h"

namespace {

using Clock = std::chrono::steady_clock;
using marian::bergamot::AsyncService;
using marian::bergamot::Response;
using marian::bergamot::ResponseOptions;
using marian::bergamot::TranslationModel;

struct EngineState {
    std::shared_ptr<TranslationModel> model;
    std::shared_ptr<TranslationModel> secondary_model;
    lingualive::BergamotRequests<Response> requests;
    std::mutex mutex;
    long last_duration_ms = 0;
    int last_tokens = 0;
    // Destroy/join the service before releasing models and completion state.
    AsyncService service;

    EngineState(const std::string &config_path,
                const std::string &secondary_config_path)
        : service(AsyncService::Config()) {
        model = service.createCompatibleModel(
                marian::bergamot::parseOptionsFromFilePath(config_path));
        if (!secondary_config_path.empty()) {
            secondary_model = service.createCompatibleModel(
                    marian::bergamot::parseOptionsFromFilePath(
                            secondary_config_path));
        }
    }

    void cancel() {
        requests.cancel([this] { service.clear(); });
    }
};

// cancel() runs outside the Java translate/close monitor. Retain the state for
// every native call, including the interval after cancellation wakes translate.
std::mutex engines_mutex;
std::unordered_map<jlong, std::shared_ptr<EngineState>> engines;
jlong next_handle = 1;

std::shared_ptr<EngineState> acquire_engine(jlong handle) {
    std::lock_guard<std::mutex> lock(engines_mutex);
    auto found = engines.find(handle);
    return found == engines.end() ? nullptr : found->second;
}

std::string to_utf8(JNIEnv *env, jstring value) {
    if (value == nullptr) {
        return {};
    }
    jclass string_class = env->FindClass("java/lang/String");
    jclass charset_class = env->FindClass("java/nio/charset/StandardCharsets");
    jfieldID utf8_field = env->GetStaticFieldID(
            charset_class, "UTF_8", "Ljava/nio/charset/Charset;");
    jobject utf8 = env->GetStaticObjectField(charset_class, utf8_field);
    jmethodID get_bytes = env->GetMethodID(
            string_class, "getBytes", "(Ljava/nio/charset/Charset;)[B");
    auto bytes = static_cast<jbyteArray>(env->CallObjectMethod(value, get_bytes, utf8));
    if (env->ExceptionCheck() || bytes == nullptr) {
        throw std::runtime_error("Unable to encode Java string as UTF-8");
    }
    const jsize size = env->GetArrayLength(bytes);
    std::string result(static_cast<size_t>(size), '\0');
    env->GetByteArrayRegion(bytes, 0, size,
                            reinterpret_cast<jbyte *>(result.data()));
    env->DeleteLocalRef(bytes);
    env->DeleteLocalRef(utf8);
    env->DeleteLocalRef(charset_class);
    env->DeleteLocalRef(string_class);
    return result;
}

jstring from_utf8(JNIEnv *env, const std::string &value) {
    jclass string_class = env->FindClass("java/lang/String");
    jclass charset_class = env->FindClass("java/nio/charset/StandardCharsets");
    jfieldID utf8_field = env->GetStaticFieldID(
            charset_class, "UTF_8", "Ljava/nio/charset/Charset;");
    jobject utf8 = env->GetStaticObjectField(charset_class, utf8_field);
    jmethodID constructor = env->GetMethodID(
            string_class, "<init>", "([BLjava/nio/charset/Charset;)V");
    jbyteArray bytes = env->NewByteArray(static_cast<jsize>(value.size()));
    env->SetByteArrayRegion(bytes, 0, static_cast<jsize>(value.size()),
                            reinterpret_cast<const jbyte *>(value.data()));
    auto result = static_cast<jstring>(env->NewObject(
            string_class, constructor, bytes, utf8));
    env->DeleteLocalRef(bytes);
    env->DeleteLocalRef(utf8);
    env->DeleteLocalRef(charset_class);
    env->DeleteLocalRef(string_class);
    return result;
}

void throw_illegal_state(JNIEnv *env, const std::string &message) {
    jclass type = env->FindClass("java/lang/IllegalStateException");
    if (type != nullptr) {
        env->ThrowNew(type, message.c_str());
        env->DeleteLocalRef(type);
    }
}

int target_token_count(const Response &response) {
    size_t count = 0;
    for (size_t sentence = 0; sentence < response.target.numSentences(); ++sentence) {
        count += response.target.numWords(sentence);
    }
    return static_cast<int>(count);
}

}  // namespace

extern "C" JNIEXPORT jlong JNICALL
Java_app_lingualive_caption_BergamotTranslationEngine_nativeOpen(
        JNIEnv *env, jclass, jstring config_path,
        jstring secondary_config_path) {
    try {
        auto state = std::make_shared<EngineState>(
                to_utf8(env, config_path), to_utf8(env, secondary_config_path));
        std::lock_guard<std::mutex> lock(engines_mutex);
        const jlong handle = next_handle++;
        engines.emplace(handle, std::move(state));
        return handle;
    } catch (const std::exception &error) {
        throw_illegal_state(env, error.what());
        return 0;
    }
}

extern "C" JNIEXPORT jstring JNICALL
Java_app_lingualive_caption_BergamotTranslationEngine_nativeTranslate(
        JNIEnv *env, jclass, jlong handle, jstring source) {
    auto state = acquire_engine(handle);
    if (state == nullptr) {
        throw_illegal_state(env, "Bergamot engine is closed");
        return nullptr;
    }
    try {
        std::lock_guard<std::mutex> lock(state->mutex);
        std::string input = to_utf8(env, source);
        const auto started = Clock::now();
        auto future = state->requests.start([&](auto callback) {
            if (state->secondary_model != nullptr) {
                state->service.pivot(state->model, state->secondary_model,
                                     std::move(input), callback, ResponseOptions());
            } else {
                state->service.translate(state->model, std::move(input),
                                         callback, ResponseOptions());
            }
        });
        Response response = future.get();
        state->last_duration_ms = std::chrono::duration_cast<std::chrono::milliseconds>(
                Clock::now() - started).count();
        state->last_tokens = target_token_count(response);
        return from_utf8(env, response.target.text);
    } catch (const std::exception &error) {
        throw_illegal_state(env, error.what());
        return nullptr;
    }
}

extern "C" JNIEXPORT jlong JNICALL
Java_app_lingualive_caption_BergamotTranslationEngine_nativeLastDurationMs(
        JNIEnv *, jclass, jlong handle) {
    auto state = acquire_engine(handle);
    return state == nullptr ? 0 : state->last_duration_ms;
}

extern "C" JNIEXPORT jint JNICALL
Java_app_lingualive_caption_BergamotTranslationEngine_nativeLastTokens(
        JNIEnv *, jclass, jlong handle) {
    auto state = acquire_engine(handle);
    return state == nullptr ? 0 : state->last_tokens;
}

extern "C" JNIEXPORT void JNICALL
Java_app_lingualive_caption_BergamotTranslationEngine_nativeCancel(
        JNIEnv *, jclass, jlong handle) {
    auto state = acquire_engine(handle);
    if (state != nullptr) {
        state->cancel();
    }
}

extern "C" JNIEXPORT void JNICALL
Java_app_lingualive_caption_BergamotTranslationEngine_nativeClose(
        JNIEnv *, jclass, jlong handle) {
    std::shared_ptr<EngineState> state;
    {
        std::lock_guard<std::mutex> lock(engines_mutex);
        auto found = engines.find(handle);
        if (found == engines.end()) {
            return;
        }
        state = std::move(found->second);
        engines.erase(found);
    }
    state->cancel();
}
