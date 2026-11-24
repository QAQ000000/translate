#include <atomic>
#include <cstdlib>
#include <future>
#include <iostream>
#include <thread>

// Compile the shipping translation unit. Only JNI strings and the async model
// scheduler are replaced, so no Android device or downloaded models are needed.
#include "../../../main/cpp/bergamot_jni.cpp"

using namespace std::chrono_literals;
using Backend = marian::bergamot::FakeBackend;
constexpr auto open_engine = Java_app_lingualive_caption_BergamotTranslationEngine_nativeOpen;
constexpr auto translate = Java_app_lingualive_caption_BergamotTranslationEngine_nativeTranslate;
constexpr auto cancel = Java_app_lingualive_caption_BergamotTranslationEngine_nativeCancel;
constexpr auto close_engine = Java_app_lingualive_caption_BergamotTranslationEngine_nativeClose;

void require(bool ok, const char *message) {
    if (!ok) {
        std::cerr << "FAIL: " << message << '\n';
        std::abort();
    }
}

struct Result {
    std::string text;
    std::string error;
};

struct Engine {
    JNIEnv env;
    jlong handle;
    std::shared_ptr<Backend> backend;

    explicit Engine(bool pivot) {
        handle = open_engine(&env, nullptr, env.value("stage1"),
                             pivot ? env.value("stage2") : nullptr);
        require(handle != 0, "engine opens");
        backend = acquire_engine(handle)->service.backend;
    }
    ~Engine() { close_engine(&env, nullptr, handle); }
    std::future<Result> run() {
        return std::async(std::launch::async, [active = handle] {
            JNIEnv local;
            auto text = translate(&local, nullptr, active, local.value("source"));
            return Result{text == nullptr ? "" : text->text, local.exception};
        });
    }
    void stop() { cancel(&env, nullptr, handle); }
    void close() { close_engine(&env, nullptr, handle); }
};

Result finish(std::future<Result> &result) {
    require(result.wait_for(2s) == std::future_status::ready, "JNI waiter is released");
    return result.get();
}

void cancelled(std::future<Result> &result) {
    auto actual = finish(result);
    require(actual.text.empty(), "cancel has no output");
    require(actual.error == "Bergamot translation cancelled", "cancel settles with exception");
}

marian::bergamot::Response response() { return {{"translated text"}}; }

void success_and_repeat(bool pivot) {
    Engine engine(pivot);
    for (int i = 0; i < 2; ++i) {
        auto result = engine.run();
        auto callback = engine.backend->take();
        if (pivot) {
            callback(response());
            callback = engine.backend->take();
        }
        callback(response());
        auto actual = finish(result);
        require(actual.error.empty() && actual.text == "translated text", "successful translation");
        callback(response());  // Duplicate callbacks must also be harmless.
        require(Java_app_lingualive_caption_BergamotTranslationEngine_nativeLastTokens(
                        &engine.env, nullptr, engine.handle) == 2, "metrics survive completion");
    }
}

void dropped_queue(bool pivot, bool second_stage) {
    Engine engine(pivot);
    auto result = engine.run();
    if (second_stage) {
        auto first = engine.backend->take();
        first(response());
    }
    {
        std::unique_lock<std::mutex> lock(engine.backend->mutex);
        require(engine.backend->changed.wait_for(lock, 2s, [&] {
            return !engine.backend->queue.empty();
        }), "request reaches queue");
    }
    engine.stop(); // clear() destroys the queued callback without calling it.
    cancelled(result);
    engine.close();
    require(engine.backend->shutdown, "close reaches service destruction");
}

void late_callback(bool pivot, bool first_stage) {
    Engine engine(pivot);
    auto result = engine.run();
    auto callback = engine.backend->take();  // Already taken by a worker.
    if (pivot && !first_stage) {
        callback(response());
        callback = engine.backend->take();
    }
    engine.stop();
    cancelled(result);
    engine.close();
    require(engine.backend->shutdown, "state closed before late callback");
    callback(response());
    callback(response());
    require(engine.backend->queue.empty(), "late pivot does not enqueue after shutdown");
}

void cancel_before_enqueue(bool pivot) {
    Engine engine(pivot);
    engine.stop();
    auto result = engine.run();
    cancelled(result);
    require(engine.backend->queue.empty(), "retired engine rejects a late translation");
}

void cancel_during_enqueue(bool pivot) {
    Engine engine(pivot);
    engine.backend->pause_enqueue = true;
    auto result = engine.run();
    {
        std::unique_lock<std::mutex> lock(engine.backend->mutex);
        require(engine.backend->changed.wait_for(lock, 2s, [&] {
            return engine.backend->enqueue_entered;
        }), "enqueue entered");
    }
    auto stopped = std::async(std::launch::async, [&] { engine.stop(); });
    {
        std::lock_guard<std::mutex> lock(engine.backend->mutex);
        engine.backend->pause_enqueue = false;
        engine.backend->changed.notify_all();
    }
    require(stopped.wait_for(2s) == std::future_status::ready, "cancel and enqueue are serialized");
    stopped.get();
    cancelled(result);
    require(engine.backend->queue.empty(), "clear occurs after enqueue");
}

void completion_cancel_race(bool pivot) {
    for (int i = 0; i < 200; ++i) {
        Engine engine(pivot);
        auto result = engine.run();
        auto callback = engine.backend->take();
        if (pivot) {
            callback(response());
            callback = engine.backend->take();
        }
        std::promise<void> start;
        auto ready = start.get_future().share();
        std::thread completed([&] { ready.wait(); callback(response()); });
        std::thread stopped([&] { ready.wait(); engine.stop(); });
        start.set_value();
        completed.join();
        stopped.join();
        auto actual = finish(result);
        require((actual.text == "translated text" && actual.error.empty())
                        || (actual.text.empty()
                            && actual.error == "Bergamot translation cancelled"),
                "exactly one terminal result wins the race");
        engine.close();
        callback(response());
    }
}

void close_cancel_race() {
    for (int i = 0; i < 100; ++i) {
        Engine engine(false);
        auto result = engine.run();
        auto callback = engine.backend->take();
        std::thread stopped([&] { engine.stop(); });
        std::thread closed([&] { engine.close(); });
        stopped.join();
        closed.join();
        cancelled(result);
        callback(response());
    }
}

void enqueue_failure() {
    Engine engine(false);
    engine.backend->fail_enqueue = true;
    auto result = engine.run();
    require(finish(result).error == "test enqueue failed", "enqueue errors reach Java");
    engine.stop();
}

int main() {
    for (bool pivot : {false, true}) {
        success_and_repeat(pivot);
        dropped_queue(pivot, false);
        late_callback(pivot, false);
        cancel_before_enqueue(pivot);
        cancel_during_enqueue(pivot);
        completion_cancel_race(pivot);
    }
    dropped_queue(true, true);
    late_callback(true, true);
    close_cancel_race();
    enqueue_failure();
    require(engines.empty(), "all native handles released");
    std::cout << "PASS: Bergamot JNI direct/pivot cancellation; 500 terminal/close races\n";
}
