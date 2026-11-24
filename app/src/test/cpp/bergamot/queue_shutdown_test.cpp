#include <cassert>
#include <condition_variable>
#include <future>
#include <iostream>
#include <mutex>

// Declare the upstream monitor without pulling in Marian model headers, then
// compile its actual template implementation selected by the test runner.
namespace marian::bergamot {
template <class BatchingPoolType>
class ThreadsafeBatchingPool {
public:
    template <class... Args> ThreadsafeBatchingPool(Args &&...args);
    ~ThreadsafeBatchingPool();
    template <class... Args> void enqueueRequest(Args &&...args);
    template <class... Args> size_t generateBatch(Args &&...args);
    void clear();
    void shutdown();
private:
    BatchingPoolType backend_;
    size_t enqueued_;
    bool shutdown_;
    std::mutex mutex_;
    std::condition_variable work_;
};
}

#define SRC_BERGAMOT_THREADSAFE_BATCHING_POOL_IMPL
#include BERGAMOT_POOL_IMPLEMENTATION

struct Backend {
    size_t pending = 0;
    size_t enqueueRequest() { ++pending; return 1; }
    size_t generateBatch() { auto count = pending; pending = 0; return count; }
    void clear() { pending = 0; }
};

int main() {
    marian::bergamot::ThreadsafeBatchingPool<Backend> pool;
    pool.enqueueRequest();
    assert(pool.generateBatch() == 1);
    pool.enqueueRequest();
    pool.clear();
    // A pivot first stage completes only after shutdown. The actual upstream
    // implementation used to assert here; it must now refuse the continuation.
    std::promise<void> stage;
    auto ready = stage.get_future();
    auto pivot = std::async(std::launch::async, [&] {
        ready.wait();
        pool.enqueueRequest();
    });
    pool.shutdown();
    stage.set_value();
    pivot.get();
    assert(pool.generateBatch() == 0);
    std::cout << "PASS: actual Bergamot batching pool rejects pivot enqueue after shutdown\n";
}
