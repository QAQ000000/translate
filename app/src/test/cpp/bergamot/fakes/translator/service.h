#pragma once

#include <chrono>
#include <condition_variable>
#include <deque>
#include <functional>
#include <memory>
#include <mutex>
#include <stdexcept>
#include <string>

namespace marian::bergamot {

struct AnnotatedText {
    std::string text;
    size_t numSentences() const { return text.empty() ? 0 : 1; }
    size_t numWords(size_t) const { return 2; }
};
struct Response { AnnotatedText target; };
struct ResponseOptions {};
struct TranslationModel {};
inline std::string parseOptionsFromFilePath(const std::string &path) { return path; }
using Callback = std::function<void(Response &&)>;

// Models the relevant upstream contract: clear drops callbacks; a running
// pivot can enqueue its next stage; enqueue after shutdown is ignored.
struct FakeBackend {
    std::mutex mutex;
    std::condition_variable changed;
    std::deque<Callback> queue;
    bool shutdown = false;
    bool fail_enqueue = false;
    bool pause_enqueue = false;
    bool enqueue_entered = false;
    int clears = 0;

    void enqueue(Callback callback) {
        std::unique_lock<std::mutex> lock(mutex);
        enqueue_entered = true;
        changed.notify_all();
        changed.wait(lock, [&] { return !pause_enqueue; });
        if (fail_enqueue) throw std::runtime_error("test enqueue failed");
        if (!shutdown) queue.push_back(std::move(callback));
        changed.notify_all();
    }

    Callback take() {
        std::unique_lock<std::mutex> lock(mutex);
        if (!changed.wait_for(lock, std::chrono::seconds(2), [&] { return !queue.empty(); })) {
            throw std::runtime_error("translation was not enqueued");
        }
        auto callback = std::move(queue.front());
        queue.pop_front();
        return callback;
    }

    void clear() {
        std::lock_guard<std::mutex> lock(mutex);
        ++clears;
        queue.clear();
    }
};

class AsyncService {
public:
    struct Config {};
    std::shared_ptr<FakeBackend> backend = std::make_shared<FakeBackend>();
    explicit AsyncService(Config) {}
    std::shared_ptr<TranslationModel> createCompatibleModel(const std::string &) {
        return std::make_shared<TranslationModel>();
    }
    void translate(std::shared_ptr<TranslationModel>, std::string &&, Callback callback,
                   ResponseOptions) {
        backend->enqueue(std::move(callback));
    }
    void pivot(std::shared_ptr<TranslationModel>, std::shared_ptr<TranslationModel>,
               std::string &&, Callback callback, ResponseOptions) {
        backend->enqueue([state = backend, callback](Response &&) {
            state->enqueue(callback);
        });
    }
    void clear() { backend->clear(); }
    ~AsyncService() {
        std::lock_guard<std::mutex> lock(backend->mutex);
        backend->shutdown = true;
        backend->queue.clear();
    }
};

}  // namespace marian::bergamot
