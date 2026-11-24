#!/usr/bin/env bash
set -euo pipefail
repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
source_dir="${1:-$repo_root/work/bergamot-native/source}"
output_dir="${2:-$repo_root/work/bergamot-native-tests}"
mkdir -p "$output_dir"
cxx="${CXX:-g++}"
flags=(-std=c++17 -O1 -g -Wall -Wextra -Werror -pthread
       "-fsanitize=${SANITIZERS:-address,undefined}" -fno-omit-frame-pointer -no-pie)
"$cxx" "${flags[@]}" -I"$repo_root/app/src/test/cpp/bergamot/fakes" \
    "$repo_root/app/src/test/cpp/bergamot/bergamot_jni_test.cpp" \
    -o "$output_dir/bergamot-jni-test"
timeout 45s "$output_dir/bergamot-jni-test"
implementation="$source_dir/src/translator/threadsafe_batching_pool.cpp"
"$cxx" "${flags[@]}" "-DBERGAMOT_POOL_IMPLEMENTATION=\"$implementation\"" \
    "$repo_root/app/src/test/cpp/bergamot/queue_shutdown_test.cpp" \
    -o "$output_dir/bergamot-queue-test"
timeout 15s "$output_dir/bergamot-queue-test"
