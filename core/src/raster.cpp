// *****************************************************************************
// * This file is part of SPC REFS Mobile (derived from wxqt).  Licensed under the GNU General Public License v3.
// *****************************************************************************

#include "raster.h"
#include <algorithm>
#include <cmath>
#include <vector>
#include "grids.h"
#include "parallel.h"

namespace Raster {
    namespace {
        uint32_t argb(int r, int g, int b) {
            return 0xFF000000u | (static_cast<uint32_t>(r) << 16) | (static_cast<uint32_t>(g) << 8) | static_cast<uint32_t>(b);
        }
    }

    uint32_t colorFor(const spc_style& p, double shown) {
        if (std::isnan(shown) || shown < p.hide_below || shown > p.hide_above || p.stop_count <= 0 || p.stops == nullptr) {
            return 0;
        }
        const spc_stop * stops = p.stops;
        const int n = p.stop_count;
        if (p.kind == SPC_BANDED) {
            if (shown < stops[0].value - 1e-9) {
                return 0;
            }
            int band = 0;
            while (band + 1 < n && shown >= stops[band + 1].value - 1e-9) {
                band += 1;
            }
            return argb(stops[band].r, stops[band].g, stops[band].b);
        }
        if (shown <= stops[0].value) {
            return argb(stops[0].r, stops[0].g, stops[0].b);
        }
        for (int i = 1; i < n; i += 1) {
            if (shown <= stops[i].value) {
                const double t = (shown - stops[i - 1].value) / (stops[i].value - stops[i - 1].value);
                return argb(static_cast<int>(stops[i - 1].r + t * (stops[i].r - stops[i - 1].r)),
                            static_cast<int>(stops[i - 1].g + t * (stops[i].g - stops[i - 1].g)),
                            static_cast<int>(stops[i - 1].b + t * (stops[i].b - stops[i - 1].b)));
            }
        }
        return argb(stops[n - 1].r, stops[n - 1].g, stops[n - 1].b);
    }

    float sampleAt(const float * values, int w, int h, double column, double row, bool smooth) {
        if (!smooth) {
            const int c = std::clamp(static_cast<int>(std::lround(column)), 0, w - 1);
            const int r = std::clamp(static_cast<int>(std::lround(row)), 0, h - 1);
            return values[static_cast<size_t>(r) * w + c];
        }
        const double cc = std::clamp(column, 0.0, w - 1.0);
        const double rr = std::clamp(row, 0.0, h - 1.0);
        const int c0 = std::min(static_cast<int>(cc), w - 2);
        const int r0 = std::min(static_cast<int>(rr), h - 2);
        const double fx = cc - c0;
        const double fy = rr - r0;
        const float a = values[static_cast<size_t>(r0) * w + c0];
        const float b = values[static_cast<size_t>(r0) * w + c0 + 1];
        const float c = values[static_cast<size_t>(r0 + 1) * w + c0];
        const float d = values[static_cast<size_t>(r0 + 1) * w + c0 + 1];
        // cells of two families (winter radar: rain, snow and hail are offset by a million) are never blended: the nearest one is taken
        const bool apart = std::fabs(a - b) > 500000.0f || std::fabs(a - c) > 500000.0f || std::fabs(a - d) > 500000.0f;
        if (apart || std::isnan(a) || std::isnan(b) || std::isnan(c) || std::isnan(d)) {
            return fx < 0.5 ? (fy < 0.5 ? a : c) : (fy < 0.5 ? b : d);
        }
        return static_cast<float>((a * (1 - fx) + b * fx) * (1 - fy) + (c * (1 - fx) + d * fx) * fy);
    }

    // clamped Catmull-Rom through the 4 x 4 cells around the point (see SPC_CUBIC)
    float sampleCubic(const float * values, int w, int h, double column, double row) {
        const double cc = std::clamp(column, 0.0, w - 1.0);
        const double rr = std::clamp(row, 0.0, h - 1.0);
        const int c0 = std::min(static_cast<int>(cc), w - 2);
        const int r0 = std::min(static_cast<int>(rr), h - 2);
        const double fx = cc - c0;
        const double fy = rr - r0;
        const auto at = [&](int c, int r) { return values[static_cast<size_t>(std::clamp(r, 0, h - 1)) * w + std::clamp(c, 0, w - 1)]; };
        const float inner[4] = {at(c0, r0), at(c0 + 1, r0), at(c0, r0 + 1), at(c0 + 1, r0 + 1)};
        const double share[4] = {(1 - fx) * (1 - fy), fx * (1 - fy), (1 - fx) * fy, fx * fy};
        double covered = 0.0, sum = 0.0;
        float low = INFINITY, high = -INFINITY;
        for (int i = 0; i < 4; i += 1) {
            if (std::isnan(inner[i])) continue;
            covered += share[i];
            sum += share[i] * inner[i];
            low = std::min(low, inner[i]);
            high = std::max(high, inner[i]);
        }
        if (std::isnan(inner[0]) || std::isnan(inner[1]) || std::isnan(inner[2]) || std::isnan(inner[3])) {
            // the edge of the data: the cells with a value decide, and a cell without one does not pull them down
            return covered >= 0.5 ? static_cast<float>(sum / covered) : std::nanf("");
        }
        const auto curve = [](double a, double b, double c, double d, double t) {
            return b + 0.5 * t * (c - a + t * (2 * a - 5 * b + 4 * c - d + t * (3 * (b - c) + d - a)));
        };
        double rows[4];
        for (int j = 0; j < 4; j += 1) {
            double v[4];
            for (int i = 0; i < 4; i += 1) {
                v[i] = at(c0 - 1 + i, r0 - 1 + j);
                if (std::isnan(v[i])) v[i] = inner[(j >= 2 ? 2 : 0) + (i >= 2 ? 1 : 0)];       // an outer cell without a value: its inner neighbor's
            }
            rows[j] = curve(v[0], v[1], v[2], v[3], fx);
        }
        return std::clamp(static_cast<float>(curve(rows[0], rows[1], rows[2], rows[3], fy)), low, high);
    }

    namespace {
        uint32_t shadeOpaque(const float * values, int w, int h, double column, double row, bool smooth, const spc_style& style);
    }

    // the cell's color with the style's opacity applied (a transparent cell stays transparent)
    uint32_t shade(const float * values, int w, int h, double column, double row, bool smooth, const spc_style& style) {
        const uint32_t c = shadeOpaque(values, w, h, column, row, smooth, style);
        if (c == 0 || style.opacity >= 1.0) {
            return c;
        }
        const uint32_t alpha = static_cast<uint32_t>(std::lround(255.0 * std::clamp(style.opacity, 0.0, 1.0)));
        return alpha == 0 ? 0u : (alpha << 24) | (c & 0x00FFFFFFu);
    }

    namespace {
    uint32_t shadeOpaque(const float * values, int w, int h, double column, double row, bool smooth, const spc_style& style) {
        if (style.kind == SPC_CATEGORICAL) {
            const float raw = sampleAt(values, w, h, column, row, false);   // category codes are never interpolated
            if (std::isnan(raw) || style.stops == nullptr) {
                return 0;
            }
            const double shown = raw * style.factor + style.offset;
            for (int i = 0; i < style.stop_count; i += 1) {
                if (std::fabs(shown - style.stops[i].value) < 0.5) {
                    return argb(style.stops[i].r, style.stops[i].g, style.stops[i].b);
                }
            }
            return 0;
        }
        if (style.kind == SPC_PAINTBALL) {
            const float raw = sampleAt(values, w, h, column, row, false);
            const int mask = std::isnan(raw) ? 0 : (static_cast<int>(raw) & 0x1FFF);          // (bits 13 and up are presence flags, not members)
            if (mask == 0) {
                return 0;
            }
            double r = 255, g = 255, b = 255;
            const double alpha = 0.55;   // each member paints over the ones before it
            for (int bit = 0; bit < 13; bit += 1) {
                if (mask & (1 << bit)) {
                    const uint32_t c = bit < style.member_count && style.member_rgb ? style.member_rgb[bit] : 0x808080u;
                    r = r * (1 - alpha) + ((c >> 16) & 255) * alpha;
                    g = g * (1 - alpha) + ((c >> 8) & 255) * alpha;
                    b = b * (1 - alpha) + (c & 255) * alpha;
                }
            }
            return argb(static_cast<int>(r), static_cast<int>(g), static_cast<int>(b));
        }
        const float raw = sampleAt(values, w, h, column, row, smooth);
        return colorFor(style, std::isnan(raw) ? std::nan("") : raw * style.factor + style.offset);
    }
    }   // namespace

    void render(const float * values, const spc_view& view, const spc_style& style, uint32_t * out) {
        const GridBase& gridInfo = Grids::get(view.grid);
        const int gw = gridInfo.columns;
        const int gh = gridInfo.rows;
        const int step = std::max(view.step, 1);
        const int scale = step > 1 ? 1 : std::max(view.scale, 1);
        const int outW = view.cols * scale / step;
        const int outH = view.rows * scale / step;
        Parallel::parallelRows(outH, [&](int first, int stride) {
        for (int y = first; y < outH; y += stride) {
            const double row = view.row0 + view.rows - (y + 0.5) * step / scale - 0.5;   // north at the top
            for (int x = 0; x < outW; x += 1) {
                const double column = view.col0 + (x + 0.5) * step / scale - 0.5;
                out[static_cast<size_t>(y) * outW + x] = shade(values, gw, gh, column, row, scale > 1, style);
            }
        }
        });
    }

    namespace {
        // where a screen point falls on the data grid
        struct Spot {
            bool on = false;     // on the globe / inside the map's circle, and not rejected as far from the grid
            double column = 0.0;
            double row = 0.0;
        };

        constexpr int kEvery = 8;              // blocks between the points that are really projected
        constexpr double kBend = 0.05;         // cells: how far a tile may be from straight and still be filled in
        constexpr double kNearEdge = 0.2;      // cells: this close to the grid's border a filled-in point is projected after all

        // Fills a screen of stride x stride blocks from a projection. Projecting costs far more than coloring, so it is
        // done for every kEvery-th block each way and filled in between. A tile that is not nearly straight (the globe's
        // limb, a pole, the seam of a world grid) or not wholly on the map is projected block by block.
        template<typename Place, typename Straight, typename Color>
        void drawProjected(int width, int height, int stride, int columns, int rows, uint32_t * out,
                           const Place& place, const Straight& straight, const Color& colorAt) {
            const int blocksX = (width + stride - 1) / stride;
            const int blocksY = (height + stride - 1) / stride;
            const int tilesX = (blocksX + kEvery - 1) / kEvery;
            const int tilesY = (blocksY + kEvery - 1) / kEvery;
            const double half = stride / 2.0;
            const int span = kEvery * stride;
            Parallel::parallelRows(tilesY, [&](int first, int step) {
                std::vector<Spot> above(tilesX + 1);
                std::vector<Spot> below(tilesX + 1);
                for (int ty = first; ty < tilesY; ty += step) {
                    const double top = ty * span + half;
                    for (int tx = 0; tx <= tilesX; tx += 1) {
                        above[tx] = place(tx * span + half, top);
                        below[tx] = place(tx * span + half, top + span);
                    }
                    for (int tx = 0; tx < tilesX; tx += 1) {
                        const Spot& a = above[tx];
                        const Spot& b = above[tx + 1];
                        const Spot& c = below[tx];
                        const Spot& d = below[tx + 1];
                        const double left = tx * span + half;
                        bool fill = a.on && b.on && c.on && d.on && straight(left, top, left + span, top + span);
                        if (fill) {
                            // the middles of the edges, not of the tile: there the bends of these projections cancel out
                            const auto halfway = [](const Spot& m, const Spot& p, const Spot& q) {
                                return m.on && std::fabs((p.column + q.column) / 2 - m.column) < kBend && std::fabs((p.row + q.row) / 2 - m.row) < kBend;
                            };
                            fill = halfway(place(left + span / 2.0, top), a, b) && halfway(place(left, top + span / 2.0), a, c)
                                && halfway(place(left + span / 2.0, top + span), c, d) && halfway(place(left + span, top + span / 2.0), b, d);
                        }
                        for (int by = ty * kEvery; by < std::min((ty + 1) * kEvery, blocksY); by += 1) {
                            const double v = static_cast<double>(by - ty * kEvery) / kEvery;
                            for (int bx = tx * kEvery; bx < std::min((tx + 1) * kEvery, blocksX); bx += 1) {
                                Spot spot;
                                bool exact = !fill;
                                if (fill) {
                                    const double u = static_cast<double>(bx - tx * kEvery) / kEvery;
                                    spot.on = true;
                                    spot.column = (a.column + (b.column - a.column) * u) * (1 - v) + (c.column + (d.column - c.column) * u) * v;
                                    spot.row = (a.row + (b.row - a.row) * u) * (1 - v) + (c.row + (d.row - c.row) * u) * v;
                                    exact = std::fabs(spot.column) < kNearEdge || std::fabs(spot.column - (columns - 1)) < kNearEdge
                                        || std::fabs(spot.row) < kNearEdge || std::fabs(spot.row - (rows - 1)) < kNearEdge;
                                }
                                if (exact) {
                                    spot = place(bx * stride + half, by * stride + half);
                                }
                                const bool inGrid = spot.on && spot.column >= 0.0 && spot.column <= columns - 1 && spot.row >= 0.0 && spot.row <= rows - 1;
                                const uint32_t color = inGrid ? colorAt(spot.column, spot.row) : 0u;
                                const int x0 = bx * stride;
                                const int x1 = std::min(x0 + stride, width);
                                for (int yy = by * stride; yy < std::min((by + 1) * stride, height); yy += 1) {
                                    uint32_t * line = out + static_cast<size_t>(yy) * width;
                                    std::fill(line + x0, line + x1, color);
                                }
                            }
                        }
                    }
                }
            });
        }
    }   // namespace

    void renderGlobe(const float * values, const spc_globe& globe, const spc_style& asked, uint32_t * out) {
        const bool cubic = (asked.kind & SPC_CUBIC) != 0;
        spc_style style = asked;
        style.kind &= ~SPC_CUBIC;
        const GridBase& grid = Grids::get(globe.grid);
        const Grids::Window win = Grids::window(globe.grid);
        const double pi = 3.14159265358979323846;
        const double lat0 = globe.center_lat * pi / 180.0;
        const double lon0 = globe.center_lon * pi / 180.0;
        const double sinLat0 = std::sin(lat0);
        const double cosLat0 = std::cos(lat0);
        const double cx = globe.width / 2.0;
        const double cy = globe.height / 2.0;
        const int stride = std::max(globe.stride, 1);   // >1: coarse preview while the globe is being dragged (stride x stride blocks)
        auto place = [&](double px, double py) {
            Spot spot;
            const double x = (px - cx) / globe.radius;
            const double y = (cy - py) / globe.radius;
            const double rho2 = x * x + y * y;
            if (rho2 > 1.0) return spot;
            const double rho = std::sqrt(rho2);
            const double c = std::asin(rho);
            const double sinC = std::sin(c);
            const double cosC = std::cos(c);
            double lat = lat0;
            double lon = lon0;
            if (rho > 1e-12) {
                lat = std::asin(cosC * sinLat0 + y * sinC * cosLat0 / rho);
                lon = lon0 + std::atan2(x * sinC, rho * cosLat0 * cosC - y * sinLat0 * sinC);
            }
            const double latDeg = lat * 180.0 / pi;
            if (latDeg > win.latMin && latDeg < win.latMax) {   // quick reject before the Lambert projection
                const double lonDeg = std::fmod(lon * 180.0 / pi + 540.0, 360.0) - 180.0;
                if (lonDeg > win.lonMin && lonDeg < win.lonMax) {
                    spot.on = true;
                    grid.toGrid(latDeg, lonDeg, spot.column, spot.row);
                }
            }
            return spot;
        };
        // near the limb the ground under a pixel runs away too fast to be filled in
        auto straight = [&](double x0, double y0, double x1, double y1) {
            const double x = std::max(std::fabs(x0 - cx), std::fabs(x1 - cx));
            const double y = std::max(std::fabs(y0 - cy), std::fabs(y1 - cy));
            return x * x + y * y < 0.9 * globe.radius * globe.radius;
        };
        drawProjected(globe.width, globe.height, stride, grid.columns, grid.rows, out, place, straight, [&](double column, double row) {
            uint32_t color;
            if (cubic && (style.kind == SPC_BLENDED || style.kind == SPC_BANDED)) {
                const float value = sampleCubic(values, grid.columns, grid.rows, column, row);
                color = shade(&value, 1, 1, 0.0, 0.0, false, style);          // the same colors and opacity as a cell of that value
            } else color = shade(values, grid.columns, grid.rows, column, row, true, style);
            return color == 0 ? static_cast<uint32_t>(globe.domain_argb) : color;   // inside the grid but nothing to show
        });
    }

    bool polarToLatLon(bool north, double centerLon, double edgeLat, double x, double y, double& lat, double& lon) {
        const double pi = 3.14159265358979323846;
        const double rho = std::sqrt(x * x + y * y);
        if (rho > 1.0) return false;
        // stereographic: the distance from the center grows as tan(colatitude / 2), scaled so that the edge latitude is at the circle
        const double edgeColat = (90.0 - edgeLat) * pi / 180.0;
        const double colat = 2.0 * std::atan(rho * std::tan(edgeColat / 2.0));
        lat = north ? 90.0 - colat * 180.0 / pi : -90.0 + colat * 180.0 / pi;
        // the center longitude is at the bottom (north) or at the top (south): the same turn as the globe has over a pole
        const double dl = rho < 1e-12 ? 0.0 : (north ? std::atan2(x, -y) : std::atan2(x, y));
        lon = centerLon + dl * 180.0 / pi;
        return true;
    }

    void renderPolar(const float * values, const spc_polar& polar, const spc_style& style, uint32_t * out) {
        const GridBase& grid = Grids::get(polar.grid);
        const double cx = polar.width / 2.0;
        const double cy = polar.height / 2.0;
        const int stride = std::max(polar.stride, 1);
        auto place = [&](double px, double py) {
            Spot spot;
            double lat = 0.0, lon = 0.0;
            if (polarToLatLon(polar.north != 0, polar.center_lon, polar.edge_lat, (px - cx) / polar.radius, (cy - py) / polar.radius, lat, lon)) {
                spot.on = true;
                grid.toGrid(lat, std::fmod(std::fmod(lon + 540.0, 360.0) + 360.0, 360.0) - 180.0, spot.column, spot.row);
            }
            return spot;
        };
        auto straight = [](double, double, double, double) { return true; };
        drawProjected(polar.width, polar.height, stride, grid.columns, grid.rows, out, place, straight, [&](double column, double row) {
            const uint32_t color = shade(values, grid.columns, grid.rows, column, row, true, style);
            return color == 0 ? static_cast<uint32_t>(polar.domain_argb) : color;
        });
    }
}
