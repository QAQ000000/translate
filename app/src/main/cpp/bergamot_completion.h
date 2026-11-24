#pragma once

#include <future>
#include <memory>
#include <mutex>
#include <stdexcept>
#include <utility>

namespace lingualive {

// AsyncService::clear() can discard a request without invoking its callback.
// Both cancellation and a possibly late callback therefore own this state.
template <class Response>
class BergamotCompletion {
public:
    std::future<Response> future() { return promise_.get_future(); }

    void complete(Response &&response) {
        std::lock_guard<std::mutex> lock(mutex_);
        if (!settled_) {
            promise_.set_value(std::move(response));
            settled_ = true;
        }
    }

    void cancel() {
        std::lock_guard<std::mutex> lock(mutex_);
        if (!settled_) {
            promise_.set_exception(std::make_exception_ptr(
                    std::runtime_error("Bergamot translation cancelled")));
            settled_ = true;
        }
    }

private:
    std::mutex mutex_;
    std::promise<Response> promise_;
    bool settled_ = false;
};

template <class Response>
class BergamotRequests {
public:
    template <class Enqueue>
    std::future<Response> start(Enqueue &&enqueue) {
        auto completion = std::make_shared<BergamotCompletion<Response>>();
        auto future = completion->future();
        std::lock_guard<std::mutex> lock(mutex_);
        if (cancelled_) {
            completion->cancel();
        } else {
            active_ = completion;
            // Publish and enqueue atomically with respect to clear(). The
            // callback never takes this mutex, including synchronous cache hits.
            enqueue([completion](Response &&response) {
                completion->complete(std::move(response));
            });
        }
        return future;
    }

    template <class Clear>
    void cancel(Clear &&clear) {
        std::lock_guard<std::mutex> lock(mutex_);
        // Java uses cancel() when retiring an engine. Keep it latched so a
        // translate entering after controller.close() cannot enqueue new work.
        cancelled_ = true;
        if (active_ != nullptr) {
            active_->cancel();
            active_.reset();
        }
        clear();
    }

private:
    std::mutex mutex_;
    bool cancelled_ = false;
    std::shared_ptr<BergamotCompletion<Response>> active_;
};

}  // namespace lingualive
