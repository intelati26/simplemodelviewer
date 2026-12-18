// *****************************************************************************
// * This file is part of SPC REFS Mobile (derived from wxqt).  Licensed under the GNU General Public License v3.
// *****************************************************************************

#include "spcrefs_core.h"
#include <cmath>
#include <utility>
#include <mutex>
#include <memory>
#include <cstdint>
#include <algorithm>
#include <cstring>
#include <string>
#include <vector>
#include "blosc_decode.h"
#include "chunk_decode.h"
#include <cstdlib>
#include "grids.h"
#include "geotiff_decode.h"
#include "grib_decode.h"
#include "mrms_decode.h"
#include "parallel.h"
#include "raster.h"
#include <new>
#include <exception>

// What an exception inside a decoder becomes: an error string for the caller (a C++ exception that leaves an extern "C" function aborts the process, which no Kotlin code can catch).
static void spcSay(char * error, size_t error_cap, const char * text) {
    if (error && error_cap > 0) { std::strncpy(error, text, error_cap - 1); error[error_cap - 1] = 0; }
}
#define SPC_GUARD_BEGIN try {
#define SPC_GUARD_END(ERR, CAP, RESULT) } catch (const std::bad_alloc &) { spcSay(ERR, CAP, "out of memory"); return RESULT; } catch (const std::exception & e) { spcSay(ERR, CAP, e.what()); return RESULT; } catch (...) { spcSay(ERR, CAP, "the data could not be decoded"); return RESULT; }

extern "C" {

int spc_decode_chunk(const uint8_t * data, size_t size, const char * dtype, int compressed, float * out, size_t count,
                     char * error, size_t error_cap) {
    SPC_GUARD_BEGIN
    std::vector<float> values;
    std::string message;
    if (!ChunkDecode::toFloats(data, size, dtype ? dtype : "", compressed != 0, count, values, message)) {
        if (error && error_cap > 0) {
            std::strncpy(error, message.c_str(), error_cap - 1);
            error[error_cap - 1] = 0;
        }
        return -1;
    }
    std::memcpy(out, values.data(), count * sizeof(float));
    return 0;
    SPC_GUARD_END(error, error_cap, -1)
}

long spc_blosc_inflate(const uint8_t * data, size_t size, uint8_t * out, size_t out_cap, char * error, size_t error_cap) {
    SPC_GUARD_BEGIN
    std::vector<unsigned char> bytes;
    std::string message;
    if (!Blosc::decompress(data, size, bytes, message)) {
        if (error && error_cap > 0) {
            std::strncpy(error, message.c_str(), error_cap - 1);
            error[error_cap - 1] = 0;
        }
        return -1;
    }
    if (out != nullptr && out_cap >= bytes.size()) {
        std::memcpy(out, bytes.data(), bytes.size());
    }
    return static_cast<long>(bytes.size());
    SPC_GUARD_END(error, error_cap, -1)
}

int spc_grid_columns(int grid) { return Grids::get(grid).columns; }
int spc_grid_rows(int grid) { return Grids::get(grid).rows; }

void spc_latlon_to_grid(int grid, double lat, double lon, double * column, double * row) {
    Grids::get(grid).toGrid(lat, lon, *column, *row);
}

void spc_grid_to_latlon(int grid, double column, double row, double * lat, double * lon) {
    Grids::get(grid).toLatLon(column, row, *lat, *lon);
}

void spc_grid_longitudes(int grid, float * out) {
    const GridBase & g = Grids::get(grid);
    for (int r = 0; r < g.rows; r += 1) {
        for (int c = 0; c < g.columns; c += 1) {
            double lat, lon;
            g.toLatLon(c, r, lat, lon);
            out[static_cast<size_t>(r) * g.columns + c] = static_cast<float>(lon);
        }
    }
}

int spc_plan_lambert_box(double west, double south, double east, double north, double cell_meters, int * columns, int * rows) {
    return Grids::planLambertBox(west, south, east, north, cell_meters, columns, rows);
}

int spc_plan_lambert_crop(int base_grid, double col_min, double row_min, double col_max, double row_max, double cell_meters, int * columns, int * rows) {
    return Grids::planLambertCrop(base_grid, col_min, row_min, col_max, row_max, cell_meters, columns, rows);
}

namespace {
    // Which cell goes where when one grid is resampled onto another: it depends on the two grids alone, so it is worked out once for a pair and kept
    // (a grid id always means the same grid). Working it out is a projection for every cell, a hundred times the work of moving the values.
    struct ResamplePlan {
        int from = 0, to = 0;
        std::vector<int32_t> nearest;                          // for each target cell the source cell it takes, -1 outside the source
        std::vector<std::pair<int32_t, int32_t>> unsampled;    // (source cell, its nearest target cell) for the source cells no target cell takes
        size_t bytes() const { return nearest.size() * sizeof(int32_t) + unsampled.size() * sizeof(std::pair<int32_t, int32_t>); }
    };

    // Projects every cell of rows [rowFirst, rowEnd) of a width-wide grid onto another grid's cell coordinates and hands them to visit(c, r, x, y), projecting
    // only every kLattice-th cell and filling in between: the projections are smooth, so the filled-in place is within a few thousandths of a cell. A cell that
    // lands near the edge between two cells (where that could matter) is projected itself, so what is chosen is exactly what projecting every cell chooses; so is a
    // whole block whose middle is not where the filling-in puts it (a wrap of the longitude). wanted(c0, r0, c1, r1) false skips a block altogether.
    constexpr int kLattice = 8;
    constexpr double kNearEdge = 0.02, kBend = 0.005;

    extern "C++" template <class Project, class Wanted, class Visit>      // (this file is C linkage; a template cannot be)
    void projectBlock(int c0, int r0, int c1, int r1, Project&& project, Wanted&& wanted, Visit&& visit) {      // cells c0..c1-1 x r0..r1-1
        if (!wanted(c0, r0, c1, r1)) return;
        const int lc = std::max(c1 - 1, c0 + 1), lr = std::max(r1 - 1, r0 + 1);          // the corners the filling-in goes between
        double x00, y00, x10, y10, x01, y01, x11, y11, mx, my;
        project(c0, r0, x00, y00);
        project(lc, r0, x10, y10);
        project(c0, lr, x01, y01);
        project(lc, lr, x11, y11);
        const int mc = (c0 + lc) / 2, mr = (r0 + lr) / 2;
        project(mc, mr, mx, my);
        const double du = 1.0 / (lc - c0), dv = 1.0 / (lr - r0);
        const double mu = (mc - c0) * du, mv = (mr - r0) * dv;
        auto mix = [](double a, double b, double c, double d, double u, double v) { return (a + (b - a) * u) * (1.0 - v) + (c + (d - c) * u) * v; };
        const bool smooth = std::fabs(mix(x00, x10, x01, x11, mu, mv) - mx) < kBend && std::fabs(mix(y00, y10, y01, y11, mu, mv) - my) < kBend;   // (false for NaN)
        auto nearEdge = [](double v) { return std::fabs(v - std::floor(v) - 0.5) < kNearEdge; };
        for (int r = r0; r < r1; r += 1) {
            for (int c = c0; c < c1; c += 1) {
                double x = 0, y = 0;
                if (smooth) {
                    const double u = (c - c0) * du, v = (r - r0) * dv;
                    x = mix(x00, x10, x01, x11, u, v);
                    y = mix(y00, y10, y01, y11, u, v);
                }
                if (!smooth || nearEdge(x) || nearEdge(y)) project(c, r, x, y);
                visit(c, r, x, y);
            }
        }
    }

    std::shared_ptr<const ResamplePlan> makePlan(int src_grid, int dst_grid) {
        const GridBase& from = Grids::get(src_grid);
        const GridBase& to = Grids::get(dst_grid);
        auto plan = std::make_shared<ResamplePlan>();
        plan->from = src_grid;
        plan->to = dst_grid;
        plan->nearest.assign(static_cast<size_t>(to.columns) * to.rows, -1);
        std::vector<unsigned char> sampled(static_cast<size_t>(from.columns) * from.rows, 0);
        // on several threads: each band of target rows is one thread's; two of them may mark the same source cell, so the mark is stored atomically
        const int toBands = (to.rows + kLattice - 1) / kLattice;
        Parallel::parallelRows(toBands, [&](int first, int stride) {
            for (int band = first; band < toBands; band += stride) {
                for (int c0 = 0; c0 < to.columns; c0 += kLattice) {
                    projectBlock(c0, band * kLattice, std::min(c0 + kLattice, to.columns), std::min((band + 1) * kLattice, to.rows),
                        [&](int c, int r, double& x, double& y) { double lat, lon; to.toLatLon(c, r, lat, lon); from.toGrid(lat, lon, x, y); },
                        [](int, int, int, int) { return true; },
                        [&](int c, int r, double x, double y) {
                            const long ic = std::lround(x), ir = std::lround(y);
                            if (ic < 0 || ir < 0 || ic >= from.columns || ir >= from.rows) return;
                            const size_t k = static_cast<size_t>(ir) * from.columns + ic;
                            __atomic_store_n(&sampled[k], 1, __ATOMIC_RELAXED);
                            plan->nearest[static_cast<size_t>(r) * to.columns + c] = static_cast<int32_t>(k);
                        });
                }
            }
        });
        // The target is rotated against the source, so nearest-cell sampling can step over a source cell: a thin feature (a strike, a narrow track) would
        // vanish. Every source cell nobody sampled is paired with its nearest target cell. (The order of the pairs does not matter: the larger value wins.)
        const int fromBands = (from.rows + kLattice - 1) / kLattice;
        std::mutex collect;
        Parallel::parallelRows(fromBands, [&](int first, int stride) {
            std::vector<std::pair<int32_t, int32_t>> found;
            for (int band = first; band < fromBands; band += stride) {
                for (int c0 = 0; c0 < from.columns; c0 += kLattice) {
                    projectBlock(c0, band * kLattice, std::min(c0 + kLattice, from.columns), std::min((band + 1) * kLattice, from.rows),
                        [&](int c, int r, double& x, double& y) { double lat, lon; from.toLatLon(c, r, lat, lon); to.toGrid(lat, lon, x, y); },
                        [&](int a0, int b0, int a1, int b1) {
                            for (int r = b0; r < b1; r += 1) {
                                for (int c = a0; c < a1; c += 1) {
                                    if (!sampled[static_cast<size_t>(r) * from.columns + c]) return true;
                                }
                            }
                            return false;
                        },
                        [&](int c, int r, double x, double y) {
                            const size_t k = static_cast<size_t>(r) * from.columns + c;
                            if (sampled[k]) return;
                            const long ic = std::lround(x), ir = std::lround(y);
                            if (ic < 0 || ir < 0 || ic >= to.columns || ir >= to.rows) return;
                            found.emplace_back(static_cast<int32_t>(k), static_cast<int32_t>(static_cast<size_t>(ir) * to.columns + ic));
                        });
                }
            }
            std::lock_guard<std::mutex> held(collect);
            plan->unsampled.insert(plan->unsampled.end(), found.begin(), found.end());
        });
        plan->unsampled.shrink_to_fit();
        return plan;
    }

    // the plans used last, newest first, up to about 64 MB of them (always at least the newest)
    std::shared_ptr<const ResamplePlan> planFor(int src_grid, int dst_grid) {
        static std::mutex lock;
        static std::vector<std::shared_ptr<const ResamplePlan>> kept;
        constexpr size_t budget = 64u * 1024u * 1024u;
        std::lock_guard<std::mutex> held(lock);                // (held while one is made: two callers for the same pair make it once)
        for (size_t i = 0; i < kept.size(); i += 1) {
            if (kept[i]->from == src_grid && kept[i]->to == dst_grid) {
                std::rotate(kept.begin(), kept.begin() + i, kept.begin() + i + 1);
                return kept.front();
            }
        }
        kept.insert(kept.begin(), makePlan(src_grid, dst_grid));
        size_t total = 0, keep = 0;
        while (keep < kept.size() && (keep == 0 || total + kept[keep]->bytes() <= budget)) total += kept[keep++]->bytes();
        kept.resize(keep);
        return kept.front();
    }
}

void spc_reproject(const float * src, int src_grid, int dst_grid, float * dst) {
    const std::shared_ptr<const ResamplePlan> plan = planFor(src_grid, dst_grid);
    const size_t count = plan->nearest.size();
    for (size_t i = 0; i < count; i += 1) {
        const int32_t k = plan->nearest[i];
        dst[i] = k < 0 ? std::nanf("") : src[k];
    }
    // the cells nobody sampled, where they hold a value (the larger value wins a clash)
    for (const auto& pair : plan->unsampled) {
        const float v = src[pair.first];
        if (std::isnan(v)) continue;
        float& d = dst[pair.second];
        if (std::isnan(d) || v > d) d = v;
    }
}

int spc_define_latlon_grid(int columns, int rows, double south_lat, double west_lon, double d_lat, double d_lon) {
    return Grids::defineLatLon(columns, rows, south_lat, west_lon, d_lat, d_lon);
}

int spc_mrms_decode(const uint8_t * data, size_t size, const spc_mrms_request * request, float ** out, spc_mrms_result * result,
                    char * error, size_t error_cap) {
    SPC_GUARD_BEGIN
    std::vector<float> values;
    std::string message;
    if (!Mrms::decode(data, size, *request, values, *result, message)) {
        if (error && error_cap > 0) {
            std::strncpy(error, message.c_str(), error_cap - 1);
            error[error_cap - 1] = 0;
        }
        return -1;
    }
    float * copy = static_cast<float *>(std::malloc(values.size() * sizeof(float)));
    if (copy == nullptr) {
        if (error && error_cap > 0) std::strncpy(error, "out of memory", error_cap - 1);
        return -1;
    }
    std::memcpy(copy, values.data(), values.size() * sizeof(float));
    *out = copy;
    return 0;
    SPC_GUARD_END(error, error_cap, -1)
}

int spc_geotiff_decode(const uint8_t * data, size_t size, float ** out, spc_geotiff_result * result, char * error, size_t error_cap) {
    SPC_GUARD_BEGIN
    std::vector<float> values;
    Geotiff::Info info;
    std::string message;
    if (!Geotiff::decode(data, size, values, info, message)) {
        if (error && error_cap > 0) {
            std::strncpy(error, message.c_str(), error_cap - 1);
            error[error_cap - 1] = 0;
        }
        return -1;
    }
    float * copy = static_cast<float *>(std::malloc(values.size() * sizeof(float)));
    if (copy == nullptr) {
        if (error && error_cap > 0) std::strncpy(error, "out of memory", error_cap - 1);
        return -1;
    }
    std::memcpy(copy, values.data(), values.size() * sizeof(float));
    *out = copy;
    result->grid = Grids::defineLambertProjected(info.columns, info.rows, info.cellMeters, info.parallel, info.centralMeridian, info.firstX, info.firstY, info.radius);
    result->columns = info.columns;
    result->rows = info.rows;
    result->has_nodata = info.hasNodata ? 1 : 0;
    result->nodata = info.nodata;
    return 0;
    SPC_GUARD_END(error, error_cap, -1)
}

static int gribDecode(const uint8_t * data, size_t size, float ** out, spc_grib_result * result, char * error, size_t error_cap, bool partial) {
    SPC_GUARD_BEGIN
    std::vector<float> values;
    Grib::Info info;
    std::string message;
    if (!Grib::decode(data, size, values, info, message, partial)) {
        if (error && error_cap > 0) {
            std::strncpy(error, message.c_str(), error_cap - 1);
            error[error_cap - 1] = 0;
        }
        return -1;
    }
    float * copy = static_cast<float *>(std::malloc(values.size() * sizeof(float)));
    if (copy == nullptr) {
        if (error && error_cap > 0) std::strncpy(error, "out of memory", error_cap - 1);
        return -1;
    }
    std::memcpy(copy, values.data(), values.size() * sizeof(float));
    *out = copy;
    result->grid = info.latLon ? Grids::defineLatLon(info.columns, info.rows, info.southLat, info.westLon, info.dLat, info.dLon)
                               : Grids::defineLambertProjected(info.columns, info.rows, info.cellMeters, info.parallel, info.centralMeridian, info.firstX, info.firstY, info.radius, info.parallel2);
    result->columns = info.columns;
    result->rows = info.rows;
    result->reference_time = info.referenceTime;
    result->forecast_hours = info.forecastHours;
    result->category = info.category;
    result->number = info.number;
    result->level_type = info.levelType;
    result->level_value = info.levelValue;
    result->values_decoded = info.valuesDecoded;
    return 0;
    SPC_GUARD_END(error, error_cap, -1)
}

int spc_grib_decode(const uint8_t * data, size_t size, float ** out, spc_grib_result * result, char * error, size_t error_cap) {
    return gribDecode(data, size, out, result, error, error_cap, false);
}

int spc_grib_decode_prefix(const uint8_t * data, size_t size, float ** out, spc_grib_result * result, char * error, size_t error_cap) {
    return gribDecode(data, size, out, result, error, error_cap, true);
}

void spc_free(void * pointer) { std::free(pointer); }

void spc_render_polar(const float * values, const spc_polar * polar, const spc_style * style, uint32_t * argb) {
    Raster::renderPolar(values, *polar, *style, argb);
}

int spc_polar_to_latlon(int north, double center_lon, double edge_lat, double x, double y, double * lat, double * lon) {
    return Raster::polarToLatLon(north != 0, center_lon, edge_lat, x, y, *lat, *lon) ? 1 : 0;
}

void spc_render_globe(const float * values, const spc_globe * globe, const spc_style * style, uint32_t * argb) {
    Raster::renderGlobe(values, *globe, *style, argb);
}

void spc_render(const float * values, const spc_view * view, const spc_style * style, uint32_t * argb) {
    Raster::render(values, *view, *style, argb);
}

}
