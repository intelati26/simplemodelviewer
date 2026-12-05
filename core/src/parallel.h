// *****************************************************************************
// * This file is part of SPC REFS Mobile (derived from wxqt).  Licensed under the GNU General Public License v3.
// *****************************************************************************

#pragma once

#include <algorithm>
#include <thread>
#include <vector>

namespace Parallel {
    // Runs body(first, step) on a few threads, each taking every step-th row (interleaved, so rows that cost more than others are shared out).
    // A body writes only its own rows and reads fields that nothing is writing.
    template <class F> void parallelRows(int rows, F&& body) {
        const unsigned hardware = std::thread::hardware_concurrency();
        const int workers = static_cast<int>(std::min(std::max(hardware, 1u), 6u));
        if (workers <= 1 || rows < 32) {
            body(0, 1);
            return;
        }
        std::vector<std::thread> pool;
        pool.reserve(static_cast<size_t>(workers - 1));
        for (int w = 1; w < workers; w += 1) {
            pool.emplace_back([&body, w, workers]() { body(w, workers); });
        }
        body(0, workers);
        for (std::thread& t : pool) {
            t.join();
        }
    }
}
