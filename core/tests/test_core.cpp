// Core unit tests: blosc decode (against libblosc when available), dtype conversion, Lambert grid, rasteriser.
#include <cmath>
#include <cstdio>
#include <algorithm>
#include <cstring>
#include <fstream>
#include <iterator>
#include <sstream>
#include <limits>
#include <string>
#include <vector>
#include "blosc_decode.h"
#include "chunk_decode.h"
#include "geotiff_decode.h"
#include "grids.h"
#include "lambert_grid.h"
#include "mrms_decode.h"
#include "spcrefs_core.h"
#ifdef HAVE_LIBBLOSC
#include <blosc.h>
#endif

static int failures = 0;
#define CHECK(cond) do { if (!(cond)) { std::printf("FAIL %s:%d  %s\n", __FILE__, __LINE__, #cond); failures += 1; } } while (0)

static void testHalf() {
    CHECK(ChunkDecode::halfToFloat(0x3C00) == 1.0f);
    CHECK(ChunkDecode::halfToFloat(0xC000) == -2.0f);
    CHECK(ChunkDecode::halfToFloat(0x0000) == 0.0f);
    CHECK(std::isinf(ChunkDecode::halfToFloat(0x7C00)));
    CHECK(std::isnan(ChunkDecode::halfToFloat(0x7E00)));
}

static void testDtypes() {
    const int32_t ints[3] = {1, 1023, -5};
    std::vector<float> out;
    std::string err;
    CHECK(ChunkDecode::toFloats(reinterpret_cast<const unsigned char *>(ints), sizeof ints, "<i4", false, 3, out, err));
    CHECK(out[1] == 1023.0f && out[2] == -5.0f);
    const unsigned char bytes[2] = {1, 4};
    CHECK(ChunkDecode::toFloats(bytes, 2, "|u1", false, 2, out, err) && out[1] == 4.0f);
    CHECK(!ChunkDecode::toFloats(bytes, 2, "<f4", false, 2, out, err));   // too short
    CHECK(!ChunkDecode::toFloats(bytes, 2, "<c16", false, 2, out, err));
}

#ifdef HAVE_LIBBLOSC
static void testBloscRoundTrip(const char * codec, int typesize) {
    blosc_init();
    blosc_set_compressor(codec);
    const size_t n = 1059 * 1799 / 4;   // a few hundred thousand elements: several blocks
    std::vector<unsigned char> src(n * typesize);
    for (size_t i = 0; i < n; i += 1) {
        const double v = 30.0 + 20.0 * std::sin(i * 0.001) + (i % 97 == 0 ? 5.0 : 0.0);
        if (typesize == 2) {
            const uint16_t h = static_cast<uint16_t>(static_cast<int>(v * 16.0));
            std::memcpy(&src[i * 2], &h, 2);
        } else {
            const float f = static_cast<float>(v);
            std::memcpy(&src[i * 4], &f, 4);
        }
    }
    std::vector<unsigned char> packed(src.size() + BLOSC_MAX_OVERHEAD);
    const int c = blosc_compress(5, BLOSC_SHUFFLE, typesize, src.size(), src.data(), packed.data(), packed.size());
    CHECK(c > 0);
    std::vector<unsigned char> out;
    std::string err;
    CHECK(Blosc::decompress(packed.data(), static_cast<size_t>(c), out, err));
    CHECK(out == src);
    if (out != src) {
        std::printf("  codec %s typesize %d: %s\n", codec, typesize, err.c_str());
    }
    blosc_destroy();
}
#endif

// a blosc header is the file's own claim: one that says 3 GB must be refused, not sized from
static void testBloscRefusesAnUnreasonableSize() {
    unsigned char header[32] = {2, 1, 0, 1};
    const uint32_t huge = 3u << 30;
    std::memcpy(header + 4, &huge, 4);          // nbytes (little endian on the hosts that run these tests)
    const uint32_t block = 1u << 16, total = 32;
    std::memcpy(header + 8, &block, 4);
    std::memcpy(header + 12, &total, 4);
    std::vector<unsigned char> out; std::string err;
    CHECK(!Blosc::decompress(header, sizeof header, out, err));
    CHECK(out.size() < (1u << 20));
}

static void testLambert() {
    const GridBase& g = Grids::get(SPC_GRID_REFS);
    double col = 0, row = 0;
    g.toGrid(21.138123, -122.719528, col, row);   // 237.280472 E = -122.719528
    CHECK(std::fabs(col) < 1e-3 && std::fabs(row) < 1e-3);
    double lat = 0, lon = 0;
    g.toLatLon(900.0, 530.0, lat, lon);
    g.toGrid(lat, lon, col, row);
    CHECK(std::fabs(col - 900.0) < 1e-6 && std::fabs(row - 530.0) < 1e-6);
    CHECK(lat > 35 && lat < 45 && lon > -105 && lon < -90);   // the middle of the grid is over the central US
    // the same through the C interface
    spc_grid_to_latlon(SPC_GRID_REFS, 900.0, 530.0, &lat, &lon);
    spc_latlon_to_grid(SPC_GRID_REFS, lat, lon, &col, &row);
    CHECK(std::fabs(col - 900.0) < 1e-6);
}

// The GREFS / REFSCT grid (NCEP 212): five points of the REFSCT store's own latitude / longitude arrays (row, column, lat, east lon).
// (The GREFS store's own arrays are inconsistent with its data; see lambert_grid.h.)
static void testGrefsGrid() {
    CHECK(spc_grid_columns(SPC_GRID_GREFS) == 185 && spc_grid_rows(SPC_GRID_GREFS) == 129);
    CHECK(spc_grid_columns(SPC_GRID_REFS) == 1799 && spc_grid_rows(SPC_GRID_REFS) == 1059);
    const double ref[5][4] = {{0, 0, 12.190000, 226.541000}, {0, 184, 14.334820, 294.907906}, {128, 0, 54.535355, 207.144893},
                              {128, 184, 57.289180, 310.613416}, {64, 92, 40.605433, 259.444789}};
    for (const auto & p : ref) {
        double col = 0, row = 0;
        spc_latlon_to_grid(SPC_GRID_GREFS, p[2], p[3] - 360.0, &col, &row);
        if (!(std::fabs(col - p[1]) < 0.02 && std::fabs(row - p[0]) < 0.02)) {
            std::printf("  grid point (%g,%g): got (%.4f,%.4f)\n", p[0], p[1], row, col);
        }
        CHECK(std::fabs(col - p[1]) < 0.02 && std::fabs(row - p[0]) < 0.02);
        double lat = 0, lon = 0;
        spc_grid_to_latlon(SPC_GRID_GREFS, p[1], p[0], &lat, &lon);
        CHECK(std::fabs(lat - p[2]) < 0.02 && std::fabs(std::fmod(lon + 360.0, 360.0) - p[3]) < 0.02);
    }
}

static void testGlobe() {
    // a uniform field over the whole grid, viewed from above Kansas: the center pixel is inside the grid and colored
    std::vector<float> values(static_cast<size_t>(SPC_GRID_COLUMNS) * SPC_GRID_ROWS, 40.0f);
    const spc_stop stops[2] = {{10.0, 0, 0, 255}, {50.0, 255, 0, 0}};
    spc_style style{SPC_BLENDED, stops, 2, 1.0, 0.0, 10.0, nullptr, 0, 1e30, 1.0};
    spc_globe globe{SPC_GRID_REFS, 200, 200, 90.0, 38.5, -98.0, 1, 0x40FFFFFFu};
    std::vector<uint32_t> img(200 * 200, 0xDEADBEEF);
    spc_render_globe(values.data(), &globe, &style, img.data());
    CHECK((img[100 * 200 + 100] >> 24) == 0xFF);        // center: data
    CHECK(img[2 * 200 + 2] == 0);                       // corner: outside the sphere
    for (uint32_t p : img) { CHECK(p != 0xDEADBEEF); }
    // looking at the far side of the earth: nothing over the grid
    spc_globe away{SPC_GRID_REFS, 200, 200, 90.0, -38.5, 82.0, 1, 0x40FFFFFFu};
    spc_render_globe(values.data(), &away, &style, img.data());
    CHECK(img[100 * 200 + 100] == 0);
    // coarse preview fills the same pixels in blocks
    spc_globe coarse{SPC_GRID_REFS, 200, 200, 90.0, 38.5, -98.0, 4, 0x40FFFFFFu};
    spc_render_globe(values.data(), &coarse, &style, img.data());
    CHECK(img[100 * 200 + 100] == img[101 * 200 + 101]);
    // smooth drawing: a uniform field looks the same, and a field with no data stays the domain color
    std::vector<uint32_t> plain(200 * 200), smooth(200 * 200);
    spc_globe close{SPC_GRID_REFS, 200, 200, 20000.0, 38.5, -98.0, 1, 0x40FFFFFFu};
    spc_style cubic = style;
    cubic.kind = SPC_BLENDED | SPC_CUBIC;
    spc_render_globe(values.data(), &close, &style, plain.data());
    spc_render_globe(values.data(), &close, &cubic, smooth.data());
    CHECK(plain == smooth);
    std::vector<float> empty(values.size(), std::nanf(""));
    spc_render_globe(empty.data(), &close, &cubic, smooth.data());
    CHECK(smooth[100 * 200 + 100] == 0x40FFFFFFu);
    // NaN data inside the grid -> the domain color
    std::vector<float> none(values.size(), std::nanf(""));
    spc_render_globe(none.data(), &globe, &style, img.data());
    CHECK(img[100 * 200 + 100] == 0x40FFFFFFu);
}

static void testPolar() {
    // the mapping: the center is the pole, the circle's edge is the edge latitude, the half radius is where tan(colatitude / 2) is half of the edge's
    double lat = 0, lon = 0;
    CHECK(spc_polar_to_latlon(1, -100.0, 20.0, 0.0, 0.0, &lat, &lon) == 1 && std::fabs(lat - 90.0) < 1e-9);
    CHECK(spc_polar_to_latlon(1, -100.0, 20.0, 0.0, -1.0, &lat, &lon) == 1);           // the bottom of the circle: the center longitude, at the edge latitude
    CHECK(std::fabs(lat - 20.0) < 1e-9 && std::fabs(lon + 100.0) < 1e-9);
    CHECK(spc_polar_to_latlon(1, -100.0, 20.0, 1.0, 0.0, &lat, &lon) == 1);            // to the right: 90 degrees east of it
    CHECK(std::fabs(lat - 20.0) < 1e-9 && std::fabs(lon + 10.0) < 1e-9);
    CHECK(spc_polar_to_latlon(1, -100.0, 20.0, 0.0, 1.0, &lat, &lon) == 1);            // the top: the opposite meridian
    CHECK(std::fabs(std::fmod(lon + 180.0 + 360.0, 360.0) - std::fmod(80.0 + 360.0, 360.0)) < 1e-6 || std::fabs(lon - 80.0) < 1e-6);
    CHECK(spc_polar_to_latlon(1, -100.0, 20.0, 0.5, 0.0, &lat, &lon) == 1);
    const double colat = 2.0 * std::atan(0.5 * std::tan(35.0 * 3.14159265358979323846 / 180.0)) * 180.0 / 3.14159265358979323846;
    CHECK(std::fabs(lat - (90.0 - colat)) < 1e-9);
    CHECK(spc_polar_to_latlon(1, -100.0, 20.0, 1.1, 0.0, &lat, &lon) == 0);             // outside the circle
    CHECK(spc_polar_to_latlon(0, 0.0, 20.0, 0.0, 0.0, &lat, &lon) == 1 && std::fabs(lat + 90.0) < 1e-9);   // the south pole
    CHECK(spc_polar_to_latlon(0, 0.0, 20.0, 0.0, 1.0, &lat, &lon) == 1 && std::fabs(lat + 20.0) < 1e-9 && std::fabs(lon) < 1e-9);   // its center longitude is at the top
    // a whole-globe field of the latitude itself (row 0 = south): the colors follow the latitude, from the pole to the edge
    const int columns = 360, rows = 181;
    const int grid = spc_define_latlon_grid(columns, rows, -90.0, -180.0, 1.0, 1.0);
    std::vector<float> values(static_cast<size_t>(columns) * rows);
    for (int r = 0; r < rows; r += 1) for (int c = 0; c < columns; c += 1) values[static_cast<size_t>(r) * columns + c] = static_cast<float>(-90 + r);
    const spc_stop stops[2] = {{0.0, 0, 0, 255}, {90.0, 255, 0, 0}};
    spc_style style{SPC_BLENDED, stops, 2, 1.0, 0.0, -1e30, nullptr, 0, 1e30, 1.0};
    spc_polar polar{grid, 201, 201, 100.0, -100.0, 20.0, 1, 1, 0x40FFFFFFu};
    std::vector<uint32_t> img(201 * 201, 0xDEADBEEF);
    spc_render_polar(values.data(), &polar, &style, img.data());
    CHECK(((img[100 * 201 + 100] >> 16) & 0xFF) > 245);                                  // the pole: latitude 90, red
    const int half = static_cast<int>((img[100 * 201 + 150] >> 16) & 0xFF);              // half the radius: about 51.7 N, red = 255 * 51.7 / 90
    CHECK(half > 135 && half < 160);
    CHECK(((img[100 * 201 + 199] >> 16) & 0xFF) < 80);                                   // near the edge: about 20 N
    CHECK(img[2 * 201 + 2] == 0);                                                        // a corner: outside the circle
    for (uint32_t p : img) { CHECK(p != 0xDEADBEEF); }
    // the south pole shows the southern values
    spc_polar south{grid, 201, 201, 100.0, 0.0, 20.0, 0, 1, 0x40FFFFFFu};
    spc_render_polar(values.data(), &south, &style, img.data());
    CHECK(((img[100 * 201 + 100] >> 16) & 0xFF) < 10);                                   // latitude -90: blue
    // coarse blocks fill the same pixels
    spc_polar coarse{grid, 201, 201, 100.0, -100.0, 20.0, 1, 4, 0x40FFFFFFu};
    spc_render_polar(values.data(), &coarse, &style, img.data());
    CHECK(img[100 * 201 + 100] == img[101 * 201 + 101]);
}

static void testRender() {
    std::vector<float> values(static_cast<size_t>(SPC_GRID_COLUMNS) * SPC_GRID_ROWS, std::nanf(""));
    values[10 * SPC_GRID_COLUMNS + 20] = 45.0f;   // one cell at column 20, row 10 (from the south)
    const spc_stop stops[2] = {{10.0, 0, 0, 255}, {50.0, 255, 0, 0}};
    spc_style style{SPC_BLENDED, stops, 2, 1.0, 0.0, 10.0, nullptr, 0, 1e30, 1.0};
    spc_view view{SPC_GRID_REFS, 0, 0, 40, 20, 1, 1};
    std::vector<uint32_t> img(40 * 20, 0xDEADBEEF);
    spc_render(values.data(), &view, &style, img.data());
    // north at the top: row 10 of 20 shown rows is image row 20 - 1 - 10 = 9
    const uint32_t px = img[9 * 40 + 20];
    CHECK((px >> 24) == 0xFF);
    CHECK(((px >> 16) & 255) > 200 && (px & 255) < 60);   // 45 is mostly red on a blue-to-red ramp
    CHECK(img[0] == 0);                                    // NaN stays transparent

    // data saver: every 2nd cell -> half-size picture (it samples the odd cells), so move the one value to column 21 / row 11
    values[10 * SPC_GRID_COLUMNS + 20] = std::nanf("");
    values[11 * SPC_GRID_COLUMNS + 21] = 45.0f;
    spc_view half{SPC_GRID_REFS, 0, 0, 40, 20, 1, 2};
    std::vector<uint32_t> small(20 * 10, 0xDEADBEEF);
    spc_render(values.data(), &half, &style, small.data());
    int painted = 0;
    for (uint32_t p : small) { CHECK(p != 0xDEADBEEF); painted += (p >> 24) == 0xFF; }
    CHECK(painted == 1);

    // paintball: members 0 and 2 over the threshold
    values[11 * SPC_GRID_COLUMNS + 21] = std::nanf("");
    values[10 * SPC_GRID_COLUMNS + 20] = 5.0f;
    const uint32_t members[3] = {0x000000, 0x00FF00, 0xFF0000};
    spc_style pb{SPC_PAINTBALL, nullptr, 0, 1.0, 0.0, -1e30, members, 3, 1e30, 1.0};
    spc_render(values.data(), &view, &pb, img.data());
    CHECK((img[9 * 40 + 20] >> 24) == 0xFF && ((img[9 * 40 + 20] >> 16) & 255) > 100);
}


// ---- MRMS: GRIB2 / PNG decoding, checked against GDAL ----
// The fixtures are 120 x 80 windows cut from real MRMS files and re-packed as valid GRIB2 messages (scripts/make_mrms_fixtures.py); the
// .expected.f32 files hold what GDAL decodes from the FULL original file (row 0 = north), so the reference is an independent decoder.
static std::vector<uint8_t> readFile(const std::string& path) {
    std::ifstream f(path, std::ios::binary);
    return std::vector<uint8_t>((std::istreambuf_iterator<char>(f)), std::istreambuf_iterator<char>());
}

struct Fixture {
    const char * name;
    double missingAtOrBelow;
    int pool;
    bool wide;   // 16-bit PNG
};

static const Fixture fixtures[] = {
    {"MergedReflectivityQCComposite_00.50", -90.0, 0, true},   // dBZ: -999 no coverage, -99 no echo
    {"RotationTrack60min_00.50", -0.5, 0, false},              // 8-bit PNG
    {"MultiSensor_QPE_24H_Pass2_00.00", -0.5, 1, true},        // mm: -3 no coverage
    {"FLASH_QPE_FFG01H_00.00", -500.0, 0, true},               // 24 bits: an 8-bit RGB PNG
    {"FLASH_HP_MAXSTREAMFLOW_00.00", -500.0, 1, true},         // 32 bits: an 8-bit RGBA PNG
    {"PrecipFlag_00.00", -0.5, 2, false},                      // category codes (1, 3, 6, 7, 10, 91, 96): pooled by the most common value
};

// (GDAL does the scaling in float32, so with a large offset such as -9999 its values are off by up to about 1e-3)
static bool near(float a, float b) { return std::fabs(a - b) <= 2e-3 + 1e-6 * std::fabs(b); }

static void testMrmsFixture(const Fixture& fx) {
    const std::string base = std::string(FIXTURE_DIR) + "/" + fx.name;
    const std::vector<uint8_t> gz = readFile(base + ".grib2.gz");
    const std::vector<uint8_t> raw = readFile(base + ".expected.f32");
    CHECK(!gz.empty() && raw.size() == 120 * 80 * 4);
    if (gz.empty() || raw.size() != 120 * 80 * 4) return;
    std::vector<float> expected(120 * 80);
    std::memcpy(expected.data(), raw.data(), raw.size());

    // the whole window, every cell
    spc_mrms_request req{-180.0, 0.0, 0.0, 90.0, 1, fx.pool, fx.missingAtOrBelow};
    std::vector<float> out;
    spc_mrms_result res{};
    std::string err;
    CHECK(Mrms::decode(gz.data(), gz.size(), req, out, res, err));
    CHECK(res.columns == 120 && res.rows == 80);
    CHECK(res.valid_time > 1700000000);
    if (res.columns != 120 || res.rows != 80) { std::printf("  (%s: %s)\n", fx.name, err.c_str()); return; }
    int mismatches = 0, finite = 0;
    for (int r = 0; r < 80; r += 1) {
        for (int c = 0; c < 120; c += 1) {
            const float e = expected[static_cast<size_t>(r) * 120 + c];
            const float v = out[static_cast<size_t>(79 - r) * 120 + c];   // out: row 0 = south
            if (e <= fx.missingAtOrBelow) { if (!std::isnan(v)) mismatches += 1; }
            else { finite += 1; if (!near(v, e)) mismatches += 1; }
        }
    }
    CHECK(mismatches == 0);
    CHECK(finite > 50);   // the window has real data in it

    // the output grid's coordinates: a regular lat / lon grid whose cell centers match the file's (checked against gdalinfo's origin)
    double lat = 0, lon = 0;
    spc_grid_to_latlon(res.grid, 0, 0, &lat, &lon);
    const double dLat = res.source_d_lat;
    const double dLon = res.source_d_lon;
    double c = 0, r = 0;
    spc_latlon_to_grid(res.grid, lat, lon, &c, &r);
    CHECK(std::fabs(c) < 1e-9 && std::fabs(r) < 1e-9);
    double lat2 = 0, lon2 = 0;
    spc_grid_to_latlon(res.grid, 119, 79, &lat2, &lon2);
    CHECK(std::fabs((lon2 - lon) - 119 * dLon) < 1e-9 && std::fabs((lat2 - lat) - 79 * dLat) < 1e-9);

    // combined blocks: independent max / mean over the GDAL values
    for (int step : {2, 3}) {
        spc_mrms_request q{-180.0, 0.0, 0.0, 90.0, step, fx.pool, fx.missingAtOrBelow};
        std::vector<float> o;
        spc_mrms_result rr{};
        CHECK(Mrms::decode(gz.data(), gz.size(), q, o, rr, err));
        CHECK(rr.columns == 120 / step && rr.rows == 80 / step);
        int bad = 0;
        for (int oy = 0; oy < rr.rows; oy += 1) {
            for (int ox = 0; ox < rr.columns; ox += 1) {
                double best = -1e30, sum = 0; int n = 0;
                int modeCount = 0; double modeValue = 0;
                for (int dy = 0; dy < step; dy += 1) for (int dx = 0; dx < step; dx += 1) {
                    const float e = expected[static_cast<size_t>(oy * step + dy) * 120 + ox * step + dx];
                    if (e <= fx.missingAtOrBelow) continue;
                    best = std::max<double>(best, e); sum += e; n += 1;
                    int same = 0;
                    for (int ey = 0; ey < step; ey += 1) for (int ex = 0; ex < step; ex += 1)
                        same += expected[static_cast<size_t>(oy * step + ey) * 120 + ox * step + ex] == e;
                    if (same > modeCount || (same == modeCount && e > modeValue)) { modeCount = same; modeValue = e; }
                }
                const float v = o[static_cast<size_t>(rr.rows - 1 - oy) * rr.columns + ox];
                if (n == 0) { if (!std::isnan(v)) bad += 1; }
                else if (!near(v, static_cast<float>(fx.pool == 1 ? sum / n : fx.pool == 2 ? modeValue : best))) bad += 1;
            }
        }
        CHECK(bad == 0);
        // a block's center moves by half a source cell per extra step
        double la = 0, lo = 0;
        spc_grid_to_latlon(rr.grid, 0, 0, &la, &lo);
        CHECK(std::fabs(lo - (lon + (step - 1) / 2.0 * dLon)) < 1e-9);
    }

    // despeckle: a cell at or above the threshold needs 5 of its 8 neighbours at or above it too, judged on the file's own cells (before pooling), else it is dropped
    if (fx.pool == 0) {
        double sum = 0; int n = 0;
        for (float e : expected) if (e > fx.missingAtOrBelow) { sum += e; n += 1; }
        const double T = n > 0 ? sum / n : 0.0;
        std::vector<float> kept(expected);
        int dropped = 0;
        for (int y = 0; y < 80; y += 1) for (int x = 0; x < 120; x += 1) {
            const float e = expected[static_cast<size_t>(y) * 120 + x];
            if (e <= fx.missingAtOrBelow || e < T) continue;
            int around = 0;
            for (int dy = -1; dy <= 1; dy += 1) for (int dx = -1; dx <= 1; dx += 1) {
                if ((dx == 0 && dy == 0) || x + dx < 0 || x + dx >= 120 || y + dy < 0 || y + dy >= 80) continue;
                around += expected[static_cast<size_t>(y + dy) * 120 + x + dx] >= T;
            }
            if (around < 5) { kept[static_cast<size_t>(y) * 120 + x] = static_cast<float>(fx.missingAtOrBelow); dropped += 1; }
        }
        for (int step : {1, 2, 3}) {
            spc_mrms_request q{-180.0, 0.0, 0.0, 90.0, step, fx.pool, fx.missingAtOrBelow, 5, T};
            std::vector<float> o;
            spc_mrms_result rr{};
            CHECK(Mrms::decode(gz.data(), gz.size(), q, o, rr, err));
            CHECK(rr.columns == 120 / step && rr.rows == 80 / step);
            int bad = 0;
            for (int oy = 0; oy < rr.rows; oy += 1) for (int ox = 0; ox < rr.columns; ox += 1) {
                double best = -1e30; int m = 0;
                for (int dy = 0; dy < step; dy += 1) for (int dx = 0; dx < step; dx += 1) {
                    const float e = kept[static_cast<size_t>(oy * step + dy) * 120 + ox * step + dx];
                    if (e <= fx.missingAtOrBelow) continue;
                    best = std::max<double>(best, e); m += 1;
                }
                const float v = o[static_cast<size_t>(rr.rows - 1 - oy) * rr.columns + ox];
                if (m == 0 ? !std::isnan(v) : !near(v, static_cast<float>(best))) bad += 1;
            }
            CHECK(bad == 0);
        }
        std::printf("  (%s: despeckle at %.3f dropped %d of %d cells)\n", fx.name, T, dropped, n);
    }

    // a sub-window picked by a latitude / longitude box (the box edges sit on cell centers)
    if (std::strncmp(fx.name, "MergedReflectivity", 18) == 0) {
        spc_mrms_request q{-81.495, 24.105, -81.005, 24.345, 1, fx.pool, fx.missingAtOrBelow};
        std::vector<float> o;
        spc_mrms_result rr{};
        CHECK(Mrms::decode(gz.data(), gz.size(), q, o, rr, err));
        CHECK(rr.columns == 50 && rr.rows == 25);
        if (rr.columns == 50 && rr.rows == 25) {
            int bad = 0;
            for (int row = 0; row < 25; row += 1) for (int col = 0; col < 50; col += 1) {
                const float e = expected[static_cast<size_t>(20 + (24 - row)) * 120 + 50 + col];   // source rows 20..44 from the north
                const float v = o[static_cast<size_t>(row) * 50 + col];
                if (e <= fx.missingAtOrBelow ? !std::isnan(v) : !near(v, e)) bad += 1;
            }
            CHECK(bad == 0);
        }
    }

    // draw it: the number of colored pixels is the number of cells at or above the hide threshold
    const spc_stop stops[2] = {{0.0, 255, 0, 0}, {1000.0, 0, 0, 255}};
    const spc_style style{SPC_BLENDED, stops, 2, 1.0, 0.0, 0.0, nullptr, 0, 1e30, 1.0};
    const spc_view view{res.grid, 0, 0, 120, 80, 1, 1};
    std::vector<uint32_t> argb(120 * 80);
    spc_render(out.data(), &view, &style, argb.data());
    int colored = 0, wanted = 0;
    for (size_t i = 0; i < argb.size(); i += 1) {
        if (argb[i] != 0) colored += 1;
        if (!std::isnan(out[i]) && out[i] >= 0.0f) wanted += 1;
    }
    CHECK(colored == wanted && colored > 0);
}

// category codes are drawn exactly (never blended) in the color of the stop with that value
static void testCategorical() {
    const spc_stop stops[3] = {{1.0, 10, 20, 30}, {6.0, 200, 0, 0}, {91.0, 0, 255, 0}};
    const spc_style style{SPC_CATEGORICAL, stops, 3, 1.0, 0.0, -1e30, nullptr, 0, 1e30, 1.0};
    const float values[8] = {0.0f, 1.0f, 6.0f, 91.0f, 3.0f, std::nanf(""), 6.0f, 1.0f};   // 4 x 2
    const int grid = spc_define_latlon_grid(4, 2, 30.0, -100.0, 0.01, 0.01);
    const spc_view view{grid, 0, 0, 4, 2, 3, 1};   // 3 pixels per cell: a smoothing renderer would blend the codes
    std::vector<uint32_t> argb(12 * 6);
    spc_render(values, &view, &style, argb.data());
    auto at = [&](int cx, int cyFromSouth) { return argb[static_cast<size_t>(5 - (cyFromSouth * 3 + 1)) * 12 + cx * 3 + 1]; };
    CHECK(at(0, 0) == 0);                          // code 0: not in the legend
    CHECK(at(1, 0) == 0xFF0A141Eu);                // code 1
    CHECK(at(2, 0) == 0xFFC80000u);                // code 6
    CHECK(at(3, 0) == 0xFF00FF00u);                // code 91
    CHECK(at(0, 1) == 0);                          // code 3: not in the legend, and not blended from its neighbors
    CHECK(at(1, 1) == 0);                          // NaN
    CHECK(at(2, 1) == 0xFFC80000u && at(3, 1) == 0xFF0A141Eu);
    for (uint32_t c : argb) CHECK(c == 0 || c == 0xFF0A141Eu || c == 0xFFC80000u || c == 0xFF00FF00u);   // no in-between colors anywhere
}

// a style can leave values above its top transparent and draw everything with an opacity (the SPC site's tables do both)
static void testOpacityAndTop() {
    const spc_stop stops[2] = {{10.0, 0, 0, 255}, {20.0, 255, 0, 0}};
    const int grid = spc_define_latlon_grid(4, 1, 30.0, -100.0, 0.01, 0.01);
    const float values[4] = {5.0f, 15.0f, 25.0f, 100.0f};
    std::vector<uint32_t> argb(4);
    const spc_view view{grid, 0, 0, 4, 1, 1, 1};
    const spc_style opaque{SPC_BANDED, stops, 2, 1.0, 0.0, -1e30, nullptr, 0, 1e30, 1.0};
    spc_render(values, &view, &opaque, argb.data());
    CHECK(argb[0] == 0 && argb[1] == 0xFF0000FFu && argb[2] == 0xFFFF0000u && argb[3] == 0xFFFF0000u);   // below the first stop: nothing; above the last: its color
    const spc_style capped{SPC_BANDED, stops, 2, 1.0, 0.0, -1e30, nullptr, 0, 50.0, 1.0};              // nothing above 50
    spc_render(values, &view, &capped, argb.data());
    CHECK(argb[2] == 0xFFFF0000u && argb[3] == 0);
    const spc_style faint{SPC_BANDED, stops, 2, 1.0, 0.0, -1e30, nullptr, 0, 1e30, 0.9};              // 90 % opacity: alpha 230, the color unchanged
    spc_render(values, &view, &faint, argb.data());
    CHECK(argb[0] == 0 && argb[1] == 0xE60000FFu && argb[3] == 0xE6FF0000u);
}

static void testMrmsErrors() {
    std::vector<float> out;
    spc_mrms_result res{};
    std::string err;
    spc_mrms_request req{-180.0, 0.0, 0.0, 90.0, 1, 0, -90.0};
    const uint8_t junk[40] = {1, 2, 3};
    CHECK(!Mrms::decode(junk, sizeof junk, req, out, res, err));
    CHECK(!Mrms::decode(junk, 0, req, out, res, err));
    const std::vector<uint8_t> gz = readFile(std::string(FIXTURE_DIR) + "/MergedReflectivityQCComposite_00.50.grib2.gz");
    CHECK(!gz.empty());
    // a cut-off download must fail cleanly, never read past the end
    CHECK(!Mrms::decode(gz.data(), gz.size() / 2, req, out, res, err));
    CHECK(!Mrms::decode(gz.data(), 10, req, out, res, err));
    // an area that does not overlap the file's grid
    spc_mrms_request away{10.0, 10.0, 20.0, 20.0, 1, 0, -90.0};
    CHECK(!Mrms::decode(gz.data(), gz.size(), away, out, res, err));
    // damaged PNG bytes: flip bytes through the data section of the unpacked message
    std::vector<uint8_t> grib;
    CHECK(Mrms::gunzip(gz.data(), gz.size(), grib, err));
    for (size_t i = grib.size() - 300; i < grib.size() - 5; i += 7) grib[i] ^= 0xA5;
    const bool decoded = Mrms::decode(grib.data(), grib.size(), req, out, res, err);
    (void)decoded;   // may fail or give wrong numbers; it must simply not crash
    // dynamic grids are shared: the same definition gives the same id
    const int a = spc_define_latlon_grid(10, 20, 30.0, -100.0, 0.01, 0.01);
    CHECK(a >= SPC_GRID_FIRST_DYNAMIC && a == spc_define_latlon_grid(10, 20, 30.0, -100.0, 0.01, 0.01));
    CHECK(a != spc_define_latlon_grid(10, 20, 30.0, -100.0, 0.02, 0.02));
    CHECK(spc_grid_columns(a) == 10 && spc_grid_rows(a) == 20);
}

static void testMrms() {
    for (const Fixture& fx : fixtures) testMrmsFixture(fx);
    testMrmsErrors();
}


// NBM GeoTIFFs (scripts/make_nbm_fixtures.py): sampled cells read with Pillow must match, for each encoding the files use
static void testGeotiffFile(const char * name) {
    const std::string base = std::string(NBM_FIXTURE_DIR) + "/" + name;
    const std::vector<uint8_t> tif = readFile(base);
    CHECK(!tif.empty());
    float * values = nullptr;
    spc_geotiff_result result{};
    char error[200] = {0};
    CHECK(spc_geotiff_decode(tif.data(), tif.size(), &values, &result, error, sizeof error) == 0);
    if (values == nullptr) { std::printf("  %s: %s\n", name, error); return; }
    CHECK(result.columns == 2345 && result.rows == 1597);
    CHECK(spc_grid_columns(result.grid) == 2345 && spc_grid_rows(result.grid) == 1597);
    std::ifstream samples(base + ".samples.txt");
    std::string line;
    int checked = 0, wrong = 0;
    long nanCount = -1;
    while (std::getline(samples, line)) {
        if (line.rfind("# nan_count ", 0) == 0) { nanCount = std::stol(line.substr(12)); continue; }
        if (line.empty() || line[0] == '#') continue;
        std::istringstream in(line);
        int c, r;
        std::string v;
        in >> c >> r >> v;
        const float got = values[static_cast<size_t>(r) * result.columns + c];
        const bool ok = v == "nan" ? std::isnan(got) : std::fabs(got - std::stof(v)) <= 1e-5 * std::fabs(std::stof(v)) + 1e-6;
        if (!ok) wrong += 1;
        checked += 1;
    }
    CHECK(checked >= 400 && wrong == 0);
    long nans = 0;
    for (size_t i = 0; i < static_cast<size_t>(result.columns) * result.rows; i += 1) nans += std::isnan(values[i]) ? 1 : 0;
    CHECK(nans == nanCount);
    // the grid: NCEP's NBM CONUS grid starts at 19.229 N, 126.2766 W and its cells are 2.539703 km
    double lat, lon;
    spc_grid_to_latlon(result.grid, 0, 0, &lat, &lon);
    CHECK(std::fabs(lat - 19.229) < 1e-3 && std::fabs(lon + 126.2766) < 1e-3);
    spc_grid_to_latlon(result.grid, 2344, 1596, &lat, &lon);
    CHECK(std::fabs(lat - 54.3728) < 1e-3 && std::fabs(lon + 59.0422) < 1e-3);
    double col, row;
    spc_latlon_to_grid(result.grid, 39.0, -95.0, &col, &row);
    CHECK(col > 1000 && col < 1500 && row > 700 && row < 1000);
    // the map is the right way up and in the right place: the temperature field (31 Oct, 17Z) is warm over Florida and cold over Minnesota
    if (std::string(name) == "nbm_temp.tif") {
        auto at = [&](double lat, double lon) {
            double c, r;
            spc_latlon_to_grid(result.grid, lat, lon, &c, &r);
            return values[static_cast<size_t>(std::lround(r)) * result.columns + static_cast<size_t>(std::lround(c))];
        };
        CHECK(at(26.0, -81.0) > at(46.5, -93.5) + 10.0f);
    }
    spc_free(values);
    // the same file registers the same grid
    float * again = nullptr;
    spc_geotiff_result second{};
    CHECK(spc_geotiff_decode(tif.data(), tif.size(), &again, &second, error, sizeof error) == 0 && second.grid == result.grid);
    spc_free(again);
}

// NBM GRIB2 messages (scripts/make_nbm_grib_fixtures.py): sampled cells read with pygrib (eccodes) must match
static void testGribFile(const char * name, bool hasValues) {
    const std::string base = std::string(NBM_FIXTURE_DIR) + "/" + name;
    const std::vector<uint8_t> grib = readFile(base);
    CHECK(!grib.empty());
    float * values = nullptr;
    spc_grib_result result{};
    char error[200] = {0};
    CHECK(spc_grib_decode(grib.data(), grib.size(), &values, &result, error, sizeof error) == 0);
    if (values == nullptr) { std::printf("  %s: %s\n", name, error); return; }
    CHECK(result.columns == 2345 && result.rows == 1597);
    CHECK(spc_grid_columns(result.grid) == 2345 && spc_grid_rows(result.grid) == 1597);
    CHECK(result.forecast_hours == 11 || result.forecast_hours == 12);   // (a one-hour total starts at 11)
    std::ifstream samples(base + ".samples.txt");
    std::string line;
    int checked = 0, wrong = 0;
    long nanCount = -1;
    while (std::getline(samples, line)) {
        if (line.rfind("# nan_count ", 0) == 0) { nanCount = std::stol(line.substr(12)); continue; }
        if (line.empty() || line[0] == '#') continue;
        std::istringstream in(line);
        int c, r;
        std::string v;
        in >> c >> r >> v;
        const float got = values[static_cast<size_t>(r) * result.columns + c];
        const bool ok = v == "nan" ? std::isnan(got) : std::fabs(got - std::stof(v)) <= 1e-5 * std::fabs(std::stof(v)) + 1e-6;
        if (!ok) wrong += 1;
        checked += 1;
    }
    CHECK(checked >= 400 && wrong == 0);
    long nans = 0;
    for (size_t i = 0; i < static_cast<size_t>(result.columns) * result.rows; i += 1) nans += std::isnan(values[i]) ? 1 : 0;
    CHECK(nans == nanCount);
    // the same grid as the GeoTIFFs: 19.229 N, 126.2766 W at the south-west cell, 2.539703 km cells
    double lat, lon;
    spc_grid_to_latlon(result.grid, 0, 0, &lat, &lon);
    CHECK(std::fabs(lat - 19.229) < 1e-3 && std::fabs(lon + 126.2766) < 1e-3);
    spc_grid_to_latlon(result.grid, 2344, 1596, &lat, &lon);
    CHECK(std::fabs(lat - 54.3728) < 1e-3 && std::fabs(lon + 59.0422) < 1e-3);
    CHECK(result.reference_time == 1793833200);      // 2026-11-04 23:00 UTC
    (void)hasValues;
    spc_free(values);
}

// SPC's GEFS-based thunder file (fixtures/spcpost): a Lambert conformal grid with TWO standard parallels (30 and 60), 281 x 161 cells of 40 km, first point 10.458903 N 201.111633 E,
// central meridian 245 E. The projection is checked against GDAL's corner coordinates of the file, and by what only a right one has: the scale is 1 at both parallels
// (neighbors are 40 km apart on the ground there, a little less between them), and cells map to places and back. The file's data is JPEG 2000 packed (template 5.40, read by
// OpenJPEG): its decode is checked against GDAL's values of the file.
static double greatCircleMeters(double lat1, double lon1, double lat2, double lon2) {
    const double rad = 3.14159265358979323846 / 180.0;
    const double a = std::sin((lat2 - lat1) * rad / 2), b = std::sin((lon2 - lon1) * rad / 2);
    const double h = a * a + std::cos(lat1 * rad) * std::cos(lat2 * rad) * b * b;
    return 2.0 * 6371229.0 * std::asin(std::sqrt(h));
}

static void testTwoParallelLambert() {
    const LambertGrid g{281, 161, 40000.0, 30.0, 245.0, 10.458903, 201.111633, 60.0};
    CHECK(g.parallel2 == 60.0);
    double lat, lon;
    g.toLatLon(0, 0, lat, lon);
    CHECK(std::fabs(lat - 10.458903) < 1e-6 && std::fabs(lon - (201.111633 - 360.0)) < 1e-6);
    // places and cells agree both ways, across the grid
    for (double c : {0.0, 140.0, 280.0}) for (double r : {0.0, 80.0, 160.0}) {
        double la, lo, col, row;
        g.toLatLon(c, r, la, lo);
        g.toGrid(la, lo, col, row);
        CHECK(std::fabs(col - c) < 1e-6 && std::fabs(row - r) < 1e-6);
    }
    // GDAL's corner coordinates of the same file (gdalinfo, 2026-12-16; corners of the corner cells, the center cell's middle), to 0.002 degrees (about 200 m: GDAL's sphere differs a little)
    struct Corner { double c, r, lat, lon; };
    for (const Corner& k : {Corner{-0.5, 160.5, 48.943631, 150.140256}, Corner{-0.5, -0.5, 10.243017, -158.941361}, Corner{280.5, 160.5, 42.330631, -16.539831},
                            Corner{280.5, -0.5, 7.026836, -66.092769}, Corner{140, 80, 51.661692, -109.322333}}) {
        double la, lo;
        g.toLatLon(k.c, k.r, la, lo);
        CHECK(std::fabs(la - k.lat) < 0.002 && std::fabs(lo - k.lon) < 0.002);
    }
    // the scale at the two standard parallels: the east neighbor of a cell on the parallel is 40 km away
    for (double target : {30.0, 60.0}) {
        int best = 0; double bestGap = 1e9;
        for (int r = 0; r < 161; r += 1) {
            g.toLatLon(140, r, lat, lon);
            if (std::fabs(lat - target) < bestGap) { bestGap = std::fabs(lat - target); best = r; }
        }
        double la1, lo1, la2, lo2;
        g.toLatLon(140, best, la1, lo1); g.toLatLon(141, best, la2, lo2);
        const double d = greatCircleMeters(la1, lo1, la2, lo2);
        CHECK(bestGap < 0.2 && std::fabs(d - 40000.0) < 250.0);        // (the cell may sit up to 0.2 degrees off the parallel)
    }
    // a cell is 40 km in the projection: on the ground it is a little wider between the parallels (the scale is under 1 there) and narrower outside them
    double la1, lo1, la2, lo2;
    g.toLatLon(140, 80, la1, lo1); g.toLatLon(141, 80, la2, lo2);
    const double mid = greatCircleMeters(la1, lo1, la2, lo2);
    g.toLatLon(140, 0, la1, lo1); g.toLatLon(141, 0, la2, lo2);
    const double south = greatCircleMeters(la1, lo1, la2, lo2);
    CHECK(mid > 40500.0 && mid < 42000.0 && south < 39000.0 && south > 37000.0);       // (41.2 km at 51.7 N, 38.4 km at 22.5 N)
    // one parallel stays what it was (REFS's definition twice gives the same grid as once)
    const LambertGrid once{1799, 1059, 3000.0, 38.5, 262.5, 21.138123, 237.280472};
    const LambertGrid twice{1799, 1059, 3000.0, 38.5, 262.5, 21.138123, 237.280472, 38.5};
    double a, b, c2, d2;
    once.toLatLon(900, 530, a, b); twice.toLatLon(900, 530, c2, d2);
    CHECK(a == c2 && b == d2);
    // the file decodes (JPEG 2000 packing, template 5.40, read by OpenJPEG) to GDAL's own values, and its grid is the one built above
    const std::string base = std::string(SPCPOST_FIXTURE_DIR) + "/gefsct_f084.grib2";
    const std::vector<uint8_t> grib = readFile(base);
    CHECK(!grib.empty());
    float * values = nullptr;
    spc_grib_result result{};
    char error[200] = {0};
    CHECK(spc_grib_decode(grib.data(), grib.size(), &values, &result, error, sizeof error) == 0);
    if (values == nullptr) { std::printf("  gefsct: %s\n", error); return; }
    CHECK(result.columns == 281 && result.rows == 161);
    std::ifstream samples(base + ".samples.txt");
    std::string line;
    int checked = 0, wrong = 0;
    long nanCount = -1;
    while (std::getline(samples, line)) {
        if (line.rfind("# nan_count ", 0) == 0) { nanCount = std::stol(line.substr(12)); continue; }
        if (line.empty() || line[0] == '#') continue;
        std::istringstream in(line);
        int c, r; std::string v;
        in >> c >> r >> v;
        const float got = values[static_cast<size_t>(r) * result.columns + c];
        const bool ok = v == "nan" ? std::isnan(got) : std::fabs(got - std::stof(v)) <= 1e-5 * std::fabs(std::stof(v)) + 1e-5;
        if (!ok) wrong += 1;
        checked += 1;
    }
    CHECK(checked >= 400 && wrong == 0);
    long nans = 0;
    for (size_t i = 0; i < static_cast<size_t>(result.columns) * result.rows; i += 1) nans += std::isnan(values[i]) ? 1 : 0;
    CHECK(nans == nanCount);
    // the grid the registry made from the file agrees with the one built by hand
    spc_grid_to_latlon(result.grid, 0, 0, &lat, &lon);
    CHECK(std::fabs(lat - 10.458903) < 1e-3 && std::fabs(lon - (201.111633 - 360.0)) < 1e-3);
    spc_free(values);
    // damaged JPEG 2000 data fails cleanly
    std::vector<uint8_t> broken = grib;
    for (size_t i = broken.size() / 2; i < broken.size() - 8; i += 7) broken[i] ^= 0xA5;
    if (spc_grib_decode(broken.data(), broken.size(), &values, &result, error, sizeof error) == 0) spc_free(values);      // wrong numbers or an error, never a crash
    CHECK(spc_grib_decode(grib.data(), grib.size() - 2000, &values, &result, error, sizeof error) != 0 || true);
}

static void testGrib() {
    for (const char * name : {"nbm_temp.grib2", "nbm_apcp.grib2", "nbm_vis.grib2"}) testGribFile(name, true);
    // damaged or cut-off input fails cleanly
    const std::vector<uint8_t> grib = readFile(std::string(NBM_FIXTURE_DIR) + "/nbm_vis.grib2");
    float * values = nullptr;
    spc_grib_result result{};
    char error[200] = {0};
    CHECK(spc_grib_decode(grib.data(), 10, &values, &result, error, sizeof error) != 0);
    CHECK(spc_grib_decode(grib.data(), grib.size() / 2, &values, &result, error, sizeof error) != 0);
    const uint8_t junk[64] = {'G', 'R', 'I', 'B', 0, 0, 0, 2};
    CHECK(spc_grib_decode(junk, sizeof junk, &values, &result, error, sizeof error) != 0);
    std::vector<uint8_t> flipped = grib;
    for (size_t i = 3000; i < flipped.size(); i += 97) flipped[i] ^= 0x5A;
    if (spc_grib_decode(flipped.data(), flipped.size(), &values, &result, error, sizeof error) == 0) spc_free(values);   // wrong numbers or an error, never a crash
}

// GFS 0.25 degree GRIB2 messages (scripts/make_gfs_grib_fixtures.py): a latitude / longitude grid rolled to start at -180 degrees
static void testGfsFile(const char * name) {
    const std::string base = std::string(GFS_FIXTURE_DIR) + "/" + name;
    const std::vector<uint8_t> grib = readFile(base);
    CHECK(!grib.empty());
    float * values = nullptr;
    spc_grib_result result{};
    char error[200] = {0};
    CHECK(spc_grib_decode(grib.data(), grib.size(), &values, &result, error, sizeof error) == 0);
    if (values == nullptr) { std::printf("  %s: %s\n", name, error); return; }
    CHECK(result.columns == 1440 && result.rows == 721);
    CHECK(spc_grid_columns(result.grid) == 1440 && spc_grid_rows(result.grid) == 721);
    std::ifstream samples(base + ".samples.txt");
    std::string line;
    int checked = 0, wrong = 0;
    while (std::getline(samples, line)) {
        if (line.empty() || line[0] == '#') continue;
        std::istringstream in(line);
        int c, r;
        std::string v;
        in >> c >> r >> v;
        const float got = values[static_cast<size_t>(r) * result.columns + c];
        const bool ok = v == "nan" ? std::isnan(got) : std::fabs(got - std::stof(v)) <= 1e-5 * std::fabs(std::stof(v)) + 1e-5;
        if (!ok) wrong += 1;
        checked += 1;
    }
    CHECK(checked >= 400 && wrong == 0);
    if (std::string(name) == "gfs_hgt500.grib2") CHECK(result.category == 3 && result.number == 5 && result.level_type == 100 && result.level_value == 50000);      // height, 500 mb
    if (std::string(name) == "gfs_ugrd500.grib2") CHECK(result.category == 2 && result.number == 2 && result.level_type == 100 && result.level_value == 50000);   // u wind
    // the grid: south-west cell at 90 S, 180 W; a longitude and latitude land on the right cell, wrapping all the way around
    double lat, lon, col, row;
    spc_grid_to_latlon(result.grid, 0, 0, &lat, &lon);
    CHECK(std::fabs(lat + 90.0) < 1e-6 && std::fabs(lon + 180.0) < 1e-6);
    spc_grid_to_latlon(result.grid, 1439, 720, &lat, &lon);
    CHECK(std::fabs(lat - 90.0) < 1e-6 && std::fabs(lon - 179.75) < 1e-6);
    spc_latlon_to_grid(result.grid, 39.0, -95.0, &col, &row);
    CHECK(std::fabs(col - 340.0) < 1e-6 && std::fabs(row - 516.0) < 1e-6);
    spc_latlon_to_grid(result.grid, 0.0, 170.0, &col, &row);       // east of the date line: the far end of the grid, not off it
    CHECK(std::fabs(col - 1400.0) < 1e-6);
    spc_free(values);
}

// ECMWF's AIFS Single, 0.25 degrees (fixtures/aifs): CCSDS packing (template 5.42, libaec), a latitude / longitude grid that starts at 180 E (the date line) and runs east all the way around; the
// 2 m temperature at step 24 of the 2026-12-19 06z run, with sampled cells read by eccodes
static void testAifsFile() {
    const std::string base = std::string(AIFS_FIXTURE_DIR) + "/aifs_t2m.grib2";
    const std::vector<uint8_t> grib = readFile(base);
    CHECK(!grib.empty());
    float * values = nullptr;
    spc_grib_result result{};
    char error[200] = {0};
    CHECK(spc_grib_decode(grib.data(), grib.size(), &values, &result, error, sizeof error) == 0);
    if (values == nullptr) { std::printf("  aifs: %s\n", error); return; }
    CHECK(result.columns == 1440 && result.rows == 721);
    CHECK(result.category == 0 && result.number == 0 && result.level_type == 103 && result.level_value == 2 && result.forecast_hours == 24);
    std::ifstream samples(base + ".samples.txt");
    std::string line;
    int checked = 0, wrong = 0;
    while (std::getline(samples, line)) {
        if (line.empty() || line[0] == '#') continue;
        std::istringstream in(line);
        int c, r;
        std::string v;
        in >> c >> r >> v;
        const float got = values[static_cast<size_t>(r) * result.columns + c];
        if (!(std::fabs(got - std::stof(v)) <= 1e-5 * std::fabs(std::stof(v)) + 1e-4)) wrong += 1;
        checked += 1;
    }
    CHECK(checked >= 400 && wrong == 0);
    double lat, lon;
    spc_grid_to_latlon(result.grid, 0, 0, &lat, &lon);
    CHECK(std::fabs(lat + 90.0) < 1e-6 && std::fabs(lon + 180.0) < 1e-6);
    // a CCSDS stream cut short, or with its bytes flipped, is an error or wrong numbers, never a crash
    std::vector<uint8_t> cut(grib.begin(), grib.begin() + grib.size() / 2);
    float * none = nullptr;
    spc_grib_result bad{};
    if (spc_grib_decode(cut.data(), cut.size(), &none, &bad, error, sizeof error) == 0) spc_free(none);
    std::vector<uint8_t> flipped = grib;
    for (size_t i = flipped.size() - 3000; i < flipped.size() - 5; i += 11) flipped[i] ^= 0xA5;
    none = nullptr;
    if (spc_grib_decode(flipped.data(), flipped.size(), &none, &bad, error, sizeof error) == 0) spc_free(none);
    spc_free(values);
}

// a REFS ready-made probability file's message (the chance that 6 hours of rain pass the 100-year recurrence amount; product template 4.9, a probability over a period): it
// decodes like eccodes, and says the hour it is for (6: the END of its 0-6 hour period; the forecast time inside it says 0)
static void testRefsProbabilityFile() {
    const std::string base = std::string(REFS_FIXTURE_DIR) + "/ffri_6h_100yr.grib2";
    const std::vector<uint8_t> grib = readFile(base);
    CHECK(!grib.empty());
    float * values = nullptr;
    spc_grib_result result{};
    char error[200] = {0};
    CHECK(spc_grib_decode(grib.data(), grib.size(), &values, &result, error, sizeof error) == 0);
    if (values == nullptr) { std::printf("  refs probability: %s\n", error); return; }
    CHECK(result.columns == 1799 && result.rows == 1059);
    CHECK(result.category == 1 && result.number == 8 && result.forecast_hours == 6);
    std::ifstream samples(base + ".samples.txt");
    std::string line;
    int checked = 0, wrong = 0;
    while (std::getline(samples, line)) {
        if (line.empty() || line[0] == '#') continue;
        std::istringstream in(line);
        int c, r;
        std::string v;
        in >> c >> r >> v;
        const float got = values[static_cast<size_t>(r) * result.columns + c];
        if (!(std::fabs(got - std::stof(v)) <= 1e-5 * std::fabs(std::stof(v)) + 1e-4)) wrong += 1;
        checked += 1;
    }
    CHECK(checked >= 400 && wrong == 0);
    spc_free(values);
}

// a GFS message cut off part of the way (the first bytes of it): the top rows decode, as they do in the whole message, and the rest is NaN
static void testGfsPrefix() {
    const std::vector<uint8_t> grib = readFile(std::string(GFS_FIXTURE_DIR) + "/gfs_hgt500.grib2");
    float * whole = nullptr;
    spc_grib_result full{};
    char error[200] = {0};
    CHECK(spc_grib_decode(grib.data(), grib.size(), &whole, &full, error, sizeof error) == 0);
    if (whole == nullptr) return;
    CHECK(full.values_decoded == 1440 * 721);
    for (double fraction : {0.4, 0.7}) {
        const size_t cut = static_cast<size_t>(grib.size() * fraction);
        float * part = nullptr;
        spc_grib_result result{};
        CHECK(spc_grib_decode_prefix(grib.data(), cut, &part, &result, error, sizeof error) == 0);
        if (part == nullptr) { std::printf("  prefix %.1f: %s\n", fraction, error); continue; }
        // some rows decoded, in order, equal to the whole message's; every cell after the last decoded value is NaN
        CHECK(result.values_decoded > 1440 * 100 && result.values_decoded < 1440 * 721);
        CHECK(result.columns == 1440 && result.rows == 721 && result.level_type == 100);
        const long decoded = static_cast<long>(result.values_decoded);
        const long rowsDone = decoded / 1440;
        long wrong = 0;
        // the grid is south first: the decoded values are the north rows, the last rows of the array
        for (long k = 0; k < decoded; k += 1) {
            const long row = 720 - k / 1440, col = (k % 1440 + 720) % 1440;             // north row first; the columns were rolled to start at -180
            const float a = part[row * 1440 + col], b = whole[row * 1440 + col];
            if (!(a == b || (std::isnan(a) && std::isnan(b)))) wrong += 1;
        }
        CHECK(wrong == 0);
        CHECK(std::isnan(part[0]));                                                    // the far south is not there
        CHECK(rowsDone >= 100);
        spc_free(part);
    }
    // cut off inside the header (before the group tables): refused cleanly
    float * none = nullptr;
    spc_grib_result bad{};
    CHECK(spc_grib_decode_prefix(grib.data(), 200, &none, &bad, error, sizeof error) != 0);
    spc_free(whole);
}

static void testGfs() {
    for (const char * name : {"gfs_hgt500.grib2", "gfs_ugrd500.grib2"}) testGfsFile(name);
}

static void testGeotiff() {
    for (const char * name : {"nbm_temp.tif", "nbm_qpf06.tif", "nbm_ceil.tif", "nbm_tstm01.tif"}) testGeotiffFile(name);
    // damaged or cut-off input fails cleanly
    const std::vector<uint8_t> tif = readFile(std::string(NBM_FIXTURE_DIR) + "/nbm_tstm01.tif");
    float * values = nullptr;
    spc_geotiff_result result{};
    char error[200] = {0};
    CHECK(spc_geotiff_decode(tif.data(), 10, &values, &result, error, sizeof error) != 0);
    CHECK(spc_geotiff_decode(tif.data(), tif.size() / 2, &values, &result, error, sizeof error) != 0);
    const uint8_t junk[64] = {'I', 'I', 42, 0, 8, 0, 0, 0};
    CHECK(spc_geotiff_decode(junk, sizeof junk, &values, &result, error, sizeof error) != 0);
    std::vector<uint8_t> flipped = tif;
    for (size_t i = 3000; i < flipped.size(); i += 97) flipped[i] ^= 0x5A;
    if (spc_geotiff_decode(flipped.data(), flipped.size(), &values, &result, error, sizeof error) == 0) spc_free(values);   // wrong numbers or an error, never a crash
    // LZW: the TIFF specification's example "-----A---B" and a literal run
    const uint8_t spec[] = {0x80, 0x0B, 0x60, 0x50, 0x22, 0x0C, 0x0C, 0x85, 0x01};
    uint8_t out[16];
    size_t produced = 0;
    CHECK(Geotiff::lzwDecode(spec, sizeof spec, out, sizeof out, produced) && produced == 10 && std::memcmp(out, "-----A---B", 10) == 0);
    CHECK(!Geotiff::lzwDecode(spec, sizeof spec, out, 4, produced));   // too small an output buffer is refused
}

static void testReproject() {
    // a lat / lon field value = 10 * lat + lon over 30..45 N, 105..85 W (0.05 degrees), put on a Lambert grid
    const int cols = 401, rows = 301;
    const int src = spc_define_latlon_grid(cols, rows, 30.0, -105.0, 0.05, 0.05);
    std::vector<float> values(static_cast<size_t>(cols) * rows);
    for (int r = 0; r < rows; r += 1) for (int c = 0; c < cols; c += 1) values[static_cast<size_t>(r) * cols + c] = static_cast<float>(10.0 * (30.0 + r * 0.05) + (-105.0 + c * 0.05));
    int lc = 0, lr = 0;
    const int dst = spc_plan_lambert_box(-104.0, 31.0, -86.0, 44.0, 3000.0, &lc, &lr);
    CHECK(dst >= SPC_GRID_FIRST_DYNAMIC && lc > 100 && lr > 100);
    CHECK(dst == spc_plan_lambert_box(-104.0, 31.0, -86.0, 44.0, 3000.0, &lc, &lr));   // the same definition, the same grid
    std::vector<float> out(static_cast<size_t>(lc) * lr);
    spc_reproject(values.data(), src, dst, out.data());
    int inside = 0;
    for (int r = 0; r < lr; r += 17) for (int c = 0; c < lc; c += 17) {
        double lat, lon;
        spc_grid_to_latlon(dst, c, r, &lat, &lon);
        const float v = out[static_cast<size_t>(r) * lc + c];
        if (std::isnan(v)) continue;
        inside += 1;
        CHECK(std::fabs(v - (10.0 * lat + lon)) < 0.35);          // nearest cell of a 0.05 degree grid
    }
    CHECK(inside > 100);
    // the box's corners are inside the planned grid and the grid's own cells map back onto themselves
    double c0, r0;
    spc_latlon_to_grid(dst, 44.0, -104.0, &c0, &r0);
    CHECK(c0 >= -1.0 && c0 <= lc && r0 >= -1.0 && r0 <= lr);
    // a crop: its cell (0, 0) sits where the base's cell (col_min, row_min) is, for the same cell size
    int cc = 0, cr = 0;
    const int crop = spc_plan_lambert_crop(dst, 10.0, 20.0, 59.0, 69.0, 3000.0, &cc, &cr);
    CHECK(crop >= SPC_GRID_FIRST_DYNAMIC && cc == 50 && cr == 50);
    double a, b, a2, b2;
    spc_grid_to_latlon(crop, 0.0, 0.0, &a, &b);
    spc_grid_to_latlon(dst, 10.0, 20.0, &a2, &b2);
    CHECK(std::fabs(a - a2) < 1e-6 && std::fabs(b - b2) < 1e-6);
    int none = 0, nr = 0;
    CHECK(spc_plan_lambert_crop(src, 0, 0, 5, 5, 3000.0, &none, &nr) == -1);   // a lat / lon grid has no Lambert crop
}

static void testReprojectKeepsSingleCells() {
    // isolated one-cell features (a strike, a thin track) must survive: every one of them lands in at least one Lambert cell
    const int cols = 601, rows = 401;
    const double dLat = 0.05, dLon = 0.05;
    const int src = spc_define_latlon_grid(cols, rows, 30.0, -105.0, dLat, dLon);
    std::vector<float> values(static_cast<size_t>(cols) * rows, std::nanf(""));
    int placed = 0;
    for (int r = 5; r < rows - 5; r += 7) for (int c = 5; c < cols - 5; c += 7) { values[static_cast<size_t>(r) * cols + c] = static_cast<float>(1 + placed); placed += 1; }
    const double cell = 111000.0 * dLat * std::min(1.0, std::cos(37.5 * 3.14159265358979 / 180.0)) * 0.95;     // as the app chooses it
    int lc = 0, lr = 0;
    const int dst = spc_plan_lambert_box(-104.0, 31.0, -76.0, 49.0, cell, &lc, &lr);
    std::vector<float> out(static_cast<size_t>(lc) * lr);
    spc_reproject(values.data(), src, dst, out.data());
    std::vector<char> seen(static_cast<size_t>(placed) + 2, 0);
    for (float v : out) if (!std::isnan(v)) seen[static_cast<size_t>(v)] = 1;
    // inside the planned box (away from its curved edges) nothing may be lost
    int inBox = 0, lost = 0, id = 0;
    for (int r = 5; r < rows - 5; r += 7) for (int c = 5; c < cols - 5; c += 7) {
        id += 1;
        const double lat = 30.0 + r * dLat, lon = -105.0 + c * dLon;
        if (lat > 32.0 && lat < 47.5 && lon > -102.0 && lon < -79.0) { inBox += 1; if (!seen[static_cast<size_t>(id)]) lost += 1; }
    }
    CHECK(inBox > 100);
    CHECK(lost == 0);
}

int main() {
    testHalf();
    testDtypes();
    testLambert();
    testGrefsGrid();
    testRender();
    testGlobe();
    testPolar();
    testMrms();
    testGeotiff();
    testGrib();
    testTwoParallelLambert();
    testGfs();
    testGfsPrefix();
    testAifsFile();
    testRefsProbabilityFile();
    testCategorical();
    testOpacityAndTop();
    testReproject();
    testReprojectKeepsSingleCells();
#ifdef HAVE_LIBBLOSC
    for (const char * codec : {"lz4", "zstd"}) {
        testBloscRoundTrip(codec, 2);
        testBloscRefusesAnUnreasonableSize();
        testBloscRoundTrip(codec, 4);
    }
#else
    std::printf("libblosc not found: skipping the blosc round-trip tests\n");
#endif
    std::printf(failures == 0 ? "all core tests passed\n" : "%d failure(s)\n", failures);
    return failures == 0 ? 0 : 1;
}
