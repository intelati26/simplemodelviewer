// *****************************************************************************
// * This file is part of simplemodelview.  Licensed under the GNU General Public License v3.
// *****************************************************************************
#include "grib_decode.h"
#include "openjpeg.h"
#include "libaec.h"
#include <algorithm>
#include <cmath>
#include <cstring>
#include <limits>

namespace Grib {
    namespace {
        bool unpack(const uint8_t * s5, size_t l5, const uint8_t * s6, size_t l6, const uint8_t * s7, size_t l7, int nx, int ny, int scan, std::vector<float>& out, std::string& error, bool partial, int64_t & decoded);
        bool decodeLatLon(const uint8_t * s3, size_t l3, const uint8_t * s5, size_t l5, const uint8_t * s6, size_t l6, const uint8_t * s7, size_t l7, std::vector<float>& out, Info& info, std::string& error, bool partial);
    }
    namespace {
        uint32_t be32(const uint8_t * p) { return (uint32_t(p[0]) << 24) | (uint32_t(p[1]) << 16) | (uint32_t(p[2]) << 8) | uint32_t(p[3]); }
        uint16_t be16(const uint8_t * p) { return static_cast<uint16_t>((p[0] << 8) | p[1]); }
        // GRIB2 signed integers are sign and magnitude
        int32_t sm32(const uint8_t * p) { const uint32_t v = be32(p); return (v & 0x80000000u) ? -static_cast<int32_t>(v & 0x7FFFFFFFu) : static_cast<int32_t>(v); }
        int sm16(const uint8_t * p) { const int v = be16(p); return (v & 0x8000) ? -(v & 0x7FFF) : v; }
        float ieee32(const uint8_t * p) { const uint32_t v = be32(p); float f; std::memcpy(&f, &v, 4); return f; }

        int64_t daysFromCivil(int y, int m, int d) {
            y -= m <= 2;
            const int64_t era = (y >= 0 ? y : y - 399) / 400;
            const int64_t yoe = y - era * 400;
            const int64_t doy = (153 * (m + (m > 2 ? -3 : 9)) + 2) / 5 + d - 1;
            const int64_t doe = yoe * 365 + yoe / 4 - yoe / 100 + doy;
            return era * 146097 + doe - 719468;
        }

        // reads big-endian bit fields from a byte range
        struct Bits {
            const uint8_t * p; size_t size; size_t bit = 0;
            bool ok = true;
            uint64_t read(int n) {
                if (n == 0) return 0;
                if (bit + n > size * 8) { ok = false; return 0; }
                uint64_t v = 0;
                int left = n;
                while (left > 0) {
                    const size_t byte = bit >> 3;
                    const int offset = static_cast<int>(bit & 7);
                    const int take = std::min(left, 8 - offset);
                    const unsigned chunk = (p[byte] >> (8 - offset - take)) & ((1u << take) - 1u);
                    v = (v << take) | chunk;
                    bit += take;
                    left -= take;
                }
                return v;
            }
            void align() { bit = (bit + 7) & ~size_t(7); }
        };

        // ---- JPEG 2000 (data representation template 5.40): the values are the samples of a JPEG 2000 codestream, decoded by OpenJPEG from memory ----
        struct J2kMemory { const uint8_t * data; size_t size; size_t pos; };
        OPJ_SIZE_T j2kRead(void * buffer, OPJ_SIZE_T count, void * user) {
            J2kMemory * m = static_cast<J2kMemory *>(user);
            if (m->pos >= m->size) return static_cast<OPJ_SIZE_T>(-1);
            const size_t n = std::min<size_t>(count, m->size - m->pos);
            std::memcpy(buffer, m->data + m->pos, n);
            m->pos += n;
            return n;
        }
        OPJ_OFF_T j2kSkip(OPJ_OFF_T count, void * user) {
            J2kMemory * m = static_cast<J2kMemory *>(user);
            const int64_t target = static_cast<int64_t>(m->pos) + count;
            if (target < 0 || target > static_cast<int64_t>(m->size)) return -1;
            m->pos = static_cast<size_t>(target);
            return count;
        }
        OPJ_BOOL j2kSeek(OPJ_OFF_T position, void * user) {
            J2kMemory * m = static_cast<J2kMemory *>(user);
            if (position < 0 || position > static_cast<OPJ_OFF_T>(m->size)) return OPJ_FALSE;
            m->pos = static_cast<size_t>(position);
            return OPJ_TRUE;
        }
        void j2kQuiet(const char * msg, void * user) { if (user != nullptr && msg != nullptr) *static_cast<std::string *>(user) = msg; }
        void j2kIgnore(const char *, void *) {}

        // The first component's samples of the codestream [data, data + size), in image order. False (with [error]) when OpenJPEG cannot read it.
        bool decodeJ2k(const uint8_t * data, size_t size, std::vector<int32_t>& out, std::string& error) {
            std::string said;
            opj_codec_t * codec = opj_create_decompress(OPJ_CODEC_J2K);
            if (codec == nullptr) { error = "could not start the JPEG 2000 reader"; return false; }
            opj_set_info_handler(codec, j2kIgnore, nullptr);
            opj_set_warning_handler(codec, j2kIgnore, nullptr);
            opj_set_error_handler(codec, j2kQuiet, &said);
            opj_dparameters_t parameters;
            opj_set_default_decoder_parameters(&parameters);
            opj_image_t * image = nullptr;
            J2kMemory memory{data, size, 0};
            opj_stream_t * stream = opj_stream_default_create(OPJ_TRUE);
            bool ok = false;
            if (stream != nullptr && opj_setup_decoder(codec, &parameters)) {
                opj_stream_set_user_data(stream, &memory, nullptr);
                opj_stream_set_user_data_length(stream, size);
                opj_stream_set_read_function(stream, j2kRead);
                opj_stream_set_skip_function(stream, j2kSkip);
                opj_stream_set_seek_function(stream, j2kSeek);
                // (the image's size is in its header: one larger than any grid the app reads is refused before OpenJPEG makes memory for it)
                const bool headerOk = opj_read_header(stream, codec, &image) && image != nullptr && image->numcomps >= 1 &&
                    static_cast<unsigned long long>(image->comps[0].w) * image->comps[0].h <= 60000000ULL;
                if (headerOk && opj_decode(codec, stream, image) && opj_end_decompress(codec, stream) &&
                    image != nullptr && image->numcomps >= 1 && image->comps[0].data != nullptr) {
                    const size_t n = static_cast<size_t>(image->comps[0].w) * static_cast<size_t>(image->comps[0].h);
                    out.assign(image->comps[0].data, image->comps[0].data + n);
                    ok = true;
                }
            }
            if (!ok) error = said.empty() ? "the JPEG 2000 data could not be decoded" : "JPEG 2000: " + said;
            if (stream != nullptr) opj_stream_destroy(stream);
            if (image != nullptr) opj_image_destroy(image);
            opj_destroy_codec(codec);
            return ok;
        }

        // Unpacks sections 5-7 into floats laid out row 0 = south, columns west to east (whatever the scan order of the file was).
        bool unpack(const uint8_t * s5, size_t l5, const uint8_t * s6, size_t l6, const uint8_t * s7, size_t l7, int nx, int ny, int scan, std::vector<float>& out, std::string& error, bool partial, int64_t & decoded) {
        // ---- the packing (section 5) ----
        const uint32_t npoints = be32(s5 + 5);                         // the values stored (the grid's points that are in the bitmap)
        const int tmpl = be16(s5 + 9);
        if ((tmpl != 0 && tmpl != 2 && tmpl != 3 && tmpl != 40 && tmpl != 42) || l5 < 21) { error = "unsupported data packing (need 5.0, 5.2, 5.3, 5.40 or 5.42)"; return false; }
        const double reference = ieee32(s5 + 11);
        const int e = sm16(s5 + 15), d = sm16(s5 + 17);
        const int bitsPerValue = s5[19];
        const double scale = std::pow(2.0, e), decimal = std::pow(10.0, -d);

        // ---- the bitmap (section 6) ----
        const size_t cells = static_cast<size_t>(nx) * static_cast<size_t>(ny);
        // the values stored can be no more than the grid's points: a header that says otherwise (damaged, or made to) must not size the vectors below from its own number
        if (npoints > cells) { error = "the GRIB holds more values than its grid has points"; return false; }
        std::vector<uint8_t> present;                                   // empty: every cell has a value
        if (l6 < 6) { error = "damaged GRIB bitmap section"; return false; }
        if (s6[5] == 0) {
            Bits b{s6 + 6, l6 - 6};
            present.assign(cells, 0);
            for (size_t i = 0; i < cells; i += 1) present[i] = static_cast<uint8_t>(b.read(1));
            if (!b.ok) { error = "damaged GRIB bitmap"; return false; }
        } else if (s6[5] != 255) { error = "unsupported bitmap indicator"; return false; }

        // ---- the data (section 7) ----
        const uint8_t * data7 = s7 + 5;
        const size_t size7 = l7 - 5;
        std::vector<double> values;                                     // the values stored, in order (NaN where the packing says missing)
        values.reserve(npoints);
        const double nan = std::numeric_limits<double>::quiet_NaN();
        if (tmpl == 0) {
            Bits b{data7, size7};
            for (uint32_t i = 0; i < npoints; i += 1) {
                if (partial && b.bit + static_cast<uint64_t>(bitsPerValue) > size7 * 8) break;
                const double x = bitsPerValue == 0 ? 0.0 : static_cast<double>(b.read(bitsPerValue));
                values.push_back((reference + x * scale) * decimal);
            }
            if (!b.ok) { error = "damaged GRIB data"; return false; }
        } else if (tmpl == 40) {
            // JPEG 2000: the integers are the codestream's samples (a field with no bits is the reference value everywhere, and has no codestream)
            if (partial) { error = "a partial read does not work with JPEG 2000 packing"; return false; }
            if (bitsPerValue == 0) {
                for (uint32_t i = 0; i < npoints; i += 1) values.push_back(reference * decimal);
            } else {
                std::vector<int32_t> samples;
                if (!decodeJ2k(data7, size7, samples, error)) return false;
                if (samples.size() < npoints) { error = "the JPEG 2000 image holds fewer values than the GRIB says"; return false; }
                for (uint32_t i = 0; i < npoints; i += 1) values.push_back((reference + static_cast<double>(static_cast<uint32_t>(samples[i])) * scale) * decimal);
            }
        } else if (tmpl == 42) {
            // CCSDS (libaec): the integers are the decoded samples, bitsPerValue wide, in the stream's byte order (octet 22 flags, 23 block size, 24-25 reference sample interval)
            if (partial) { error = "a partial read does not work with CCSDS packing"; return false; }
            if (l5 < 25 || bitsPerValue > 32) { error = "damaged CCSDS packing section"; return false; }
            if (bitsPerValue == 0) {
                for (uint32_t i = 0; i < npoints; i += 1) values.push_back(reference * decimal);
            } else {
                aec_stream strm{};
                strm.bits_per_sample = static_cast<unsigned>(bitsPerValue);
                strm.flags = s5[21];
                strm.block_size = s5[22];
                strm.rsi = be16(s5 + 23);
                const size_t bytes = bitsPerValue <= 8 ? 1 : bitsPerValue <= 16 ? 2 : bitsPerValue <= 24 ? ((strm.flags & AEC_DATA_3BYTE) ? 3 : 4) : 4;
                std::vector<uint8_t> raw(static_cast<size_t>(npoints) * bytes);
                strm.next_in = data7;
                strm.avail_in = size7;
                strm.next_out = raw.data();
                strm.avail_out = raw.size();
                if (aec_buffer_decode(&strm) != AEC_OK || strm.total_out < raw.size()) { error = "damaged CCSDS data"; return false; }
                const bool msb = (strm.flags & AEC_DATA_MSB) != 0;
                for (uint32_t i = 0; i < npoints; i += 1) {
                    uint32_t x = 0;
                    for (size_t k = 0; k < bytes; k += 1) x |= static_cast<uint32_t>(raw[static_cast<size_t>(i) * bytes + k]) << (8 * (msb ? bytes - 1 - k : k));
                    values.push_back((reference + static_cast<double>(x) * scale) * decimal);
                }
            }
        } else {
            if (l5 < 47) { error = "damaged GRIB packing section"; return false; }
            const int missing = s5[22];
            const uint32_t groups = be32(s5 + 31);
            const int groupWidthRef = s5[35], groupWidthBits = s5[36];
            const uint32_t groupLengthRef = be32(s5 + 37);
            const int groupLengthInc = s5[41];
            const uint32_t lastLength = be32(s5 + 42);
            const int groupLengthBits = s5[46];
            int order = 0, extra = 0;
            if (tmpl == 3) { if (l5 < 49) { error = "damaged GRIB packing section"; return false; } order = s5[47]; extra = s5[48]; }
            if (order > 2 || groups == 0 || groups > npoints + 1) { error = "unsupported spatial differencing"; return false; }

            Bits b{data7, size7};
            int64_t first[2] = {0, 0};
            int64_t minimum = 0;
            auto signedField = [&](int octets) -> int64_t {
                const int bits = octets * 8;
                const uint64_t sign = b.read(1);
                const int64_t mag = static_cast<int64_t>(b.read(bits - 1));
                return sign ? -mag : mag;
            };
            if (order > 0) {
                for (int k = 0; k < order; k += 1) first[k] = signedField(extra);
                minimum = signedField(extra);
            }
            std::vector<uint32_t> refs(groups), widths(groups), lengths(groups);
            for (uint32_t g = 0; g < groups; g += 1) refs[g] = static_cast<uint32_t>(b.read(bitsPerValue));
            b.align();
            for (uint32_t g = 0; g < groups; g += 1) widths[g] = static_cast<uint32_t>(b.read(groupWidthBits)) + groupWidthRef;
            b.align();
            for (uint32_t g = 0; g < groups; g += 1) lengths[g] = static_cast<uint32_t>(b.read(groupLengthBits)) * groupLengthInc + groupLengthRef;
            lengths[groups - 1] = lastLength;
            b.align();
            if (!b.ok) { error = "damaged GRIB group tables"; return false; }

            std::vector<int64_t> x;                                     // the integers of the groups; missing ones are flagged
            std::vector<uint8_t> gone;
            x.reserve(npoints);
            gone.reserve(npoints);
            const uint64_t refAllOnes = bitsPerValue >= 64 ? ~uint64_t(0) : ((uint64_t(1) << bitsPerValue) - 1);
            for (uint32_t g = 0; g < groups; g += 1) {
                const int w = static_cast<int>(widths[g]);
                if (w > 32) { error = "unsupported group width"; return false; }
                if (partial && w > 0 && b.bit + static_cast<uint64_t>(w) * lengths[g] > size7 * 8) break;       // the data stops inside this group: whole groups only
                const uint64_t allOnes = w == 0 ? 0 : ((uint64_t(1) << w) - 1);
                for (uint32_t i = 0; i < lengths[g]; i += 1) {
                    bool miss = false;
                    int64_t v;
                    if (w == 0) {
                        v = static_cast<int64_t>(refs[g]);
                        miss = (missing >= 1 && refs[g] == refAllOnes) || (missing == 2 && refs[g] == refAllOnes - 1);
                    } else {
                        const uint64_t raw = b.read(w);
                        v = static_cast<int64_t>(refs[g]) + static_cast<int64_t>(raw);
                        miss = (missing >= 1 && raw == allOnes) || (missing == 2 && raw == allOnes - 1);
                    }
                    x.push_back(v);
                    gone.push_back(miss ? 1 : 0);
                }
            }
            if (!b.ok) { error = "damaged GRIB data"; return false; }
            if (!partial && x.size() != npoints) { error = "the GRIB group lengths do not add up to the point count"; return false; }

            // undo the spatial differencing over the values that are there
            if (order > 0) {
                int64_t prev1 = 0, prev2 = 0;                           // the last and the one before
                int count = 0;
                for (size_t i = 0; i < x.size(); i += 1) {
                    if (gone[i]) continue;
                    int64_t v;
                    if (count < order) v = first[count];
                    else if (order == 1) v = x[i] + minimum + prev1;
                    else v = x[i] + minimum + 2 * prev1 - prev2;
                    x[i] = v;
                    prev2 = prev1; prev1 = v;
                    count += 1;
                }
            }
            for (size_t i = 0; i < x.size(); i += 1) values.push_back(gone[i] ? nan : (reference + static_cast<double>(x[i]) * scale) * decimal);
        }
        if (!partial && values.size() != npoints) { error = "the GRIB value count does not match"; return false; }
        decoded = static_cast<int64_t>(values.size());

        // ---- lay the values out: row 0 = south, columns west to east ----
        const bool iNegative = (scan & 0x80) != 0, jPositive = (scan & 0x40) != 0, jConsecutive = (scan & 0x20) != 0, alternate = (scan & 0x10) != 0;
        if (alternate && jConsecutive) { error = "unsupported scanning mode"; return false; }
        out.assign(cells, std::numeric_limits<float>::quiet_NaN());
        size_t next = 0;
        for (size_t k = 0; k < cells; k += 1) {
            if (!present.empty() && !present[k]) continue;
            if (next >= values.size()) {
                if (partial) break;                                  // the cells after the last decoded value stay NaN
                error = "the GRIB bitmap has more points than values"; return false;
            }
            const double v = values[next++];
            // k is the position in the file's scan order
            size_t a = jConsecutive ? k / ny : k % nx;                  // the i index along the scan (before direction)
            const size_t b2 = jConsecutive ? k % ny : k / nx;           // the j index
            if (alternate && (b2 & 1)) a = static_cast<size_t>(nx) - 1 - a;      // every other row runs the other way
            const size_t col = iNegative ? static_cast<size_t>(nx) - 1 - a : a;
            const size_t row = jPositive ? b2 : static_cast<size_t>(ny) - 1 - b2;
            out[row * nx + col] = static_cast<float>(v);
        }
            return true;
        }

        // Grid template 3.0: a regular latitude / longitude grid (GFS, 0.25 degrees, 1440 x 721). A grid around the whole globe is rolled to start at -180 degrees.
        bool decodeLatLon(const uint8_t * s3, size_t l3, const uint8_t * s5, size_t l5, const uint8_t * s6, size_t l6, const uint8_t * s7, size_t l7, std::vector<float>& out, Info& info, std::string& error, bool partial) {
            if (l3 < 72) { error = "damaged GRIB grid section"; return false; }
            const int nx = static_cast<int>(be32(s3 + 30)), ny = static_cast<int>(be32(s3 + 34));
            if (nx <= 0 || ny <= 0 || static_cast<int64_t>(nx) * ny > 60000000) { error = "unreasonable GRIB grid size"; return false; }
            if (be32(s3 + 6) != static_cast<uint32_t>(nx) * static_cast<uint32_t>(ny)) { error = "the grid size does not match its point count"; return false; }
            const double la1 = sm32(s3 + 46) * 1e-6, lo1 = be32(s3 + 50) * 1e-6, la2 = sm32(s3 + 55) * 1e-6, lo2 = be32(s3 + 59) * 1e-6;
            const double di = be32(s3 + 63) * 1e-6, dj = be32(s3 + 67) * 1e-6;
            const int scan = s3[71];
            if (di <= 0 || dj <= 0) { error = "unsupported grid spacing"; return false; }
            int64_t decoded = 0;
            if (!unpack(s5, l5, s6, l6, s7, l7, nx, ny, scan, out, error, partial, decoded)) return false;
            info.valuesDecoded = decoded;
            const bool iNegative = (scan & 0x80) != 0;
            double west = iNegative ? lo2 : lo1;
            if (west >= 180.0) west -= 360.0;
            const double south = std::min(la1, la2);
            if (nx * di >= 359.9) {                              // all the way around: start at -180, so a longitude is its column whatever the file's start
                const int shift = ((static_cast<int>(std::lround((west + 180.0) / di)) % nx) + nx) % nx;
                if (shift != 0) {
                    std::vector<float> rolled(out.size());
                    for (int r = 0; r < ny; r += 1)
                        for (int c = 0; c < nx; c += 1) rolled[static_cast<size_t>(r) * nx + (c + shift) % nx] = out[static_cast<size_t>(r) * nx + c];
                    out.swap(rolled);
                }
                west = -180.0;
            }
            info.columns = nx; info.rows = ny;
            info.latLon = true;
            info.southLat = south; info.westLon = west; info.dLat = dj; info.dLon = di;
            info.cellMeters = di * 111195.0;
            return true;
        }
    }

    bool decode(const uint8_t * data, size_t size, std::vector<float>& out, Info& info, std::string& error, bool partial) {
        if (size < 20 || std::memcmp(data, "GRIB", 4) != 0) { error = "not a GRIB message"; return false; }
        if (data[7] != 2) { error = "not GRIB edition 2"; return false; }
        uint64_t total = 0;
        for (int i = 8; i < 16; i += 1) total = (total << 8) | data[i];
        const size_t end = std::min<uint64_t>(total, size);

        const uint8_t * s3 = nullptr; size_t l3 = 0;
        const uint8_t * s5 = nullptr; size_t l5 = 0;
        const uint8_t * s6 = nullptr; size_t l6 = 0;
        const uint8_t * s7 = nullptr; size_t l7 = 0;
        size_t pos = 16;
        while (pos + 5 <= end) {
            if (std::memcmp(data + pos, "7777", 4) == 0) break;
            size_t length = be32(data + pos);
            const int section = data[pos + 4];
            if (partial && section == 7 && pos + 5 <= end && pos + length > end) length = end - pos;        // cut off: what there is of the data
            if (length < 5 || pos + length > end) { error = "damaged GRIB section"; return false; }
            const uint8_t * s = data + pos;
            switch (section) {
                case 1:
                    if (length >= 19) info.referenceTime = daysFromCivil(be16(s + 12), s[14], s[15]) * 86400LL + s[16] * 3600 + s[17] * 60 + s[18];
                    break;
                case 3: s3 = s; l3 = length; break;
                case 4:
                    if (length >= 28) {
                        info.category = s[9]; info.number = s[10];
                        if (length >= 28 && s[22] != 255) {
                            info.levelType = s[22];
                            info.levelValue = static_cast<int>(std::lround(be32(s + 24) * std::pow(10.0, -static_cast<int>(static_cast<int8_t>(s[23])))));
                        }
                        if (s[17] == 1) info.forecastHours = static_cast<int>(be32(s + 18));
                        // a message over a period (an accumulation, a probability over one, a derived field over one: product templates 4.8, 4.9, 4.11, 4.12) has the period's START in the
                        // forecast time (a 3-6 hour total says 3; a 0-6 hour one says 0); the hour it is for is the END of the period, given after the template's own fields
                        {
                            const int tmplNo = length >= 9 ? be16(s + 7) : -1;
                            const size_t at = tmplNo == 8 ? 34 : tmplNo == 9 ? 47 : tmplNo == 11 ? 37 : tmplNo == 12 ? 36 : 0;
                            if (at != 0 && length >= at + 7 && info.referenceTime != 0) {
                                const int64_t end = daysFromCivil(be16(s + at), s[at + 2], s[at + 3]) * 86400LL + s[at + 4] * 3600 + s[at + 5] * 60 + s[at + 6];
                                if (end > info.referenceTime) info.forecastHours = static_cast<int>((end - info.referenceTime + 1800) / 3600);
                            }
                        }
                    }
                    break;
                case 5: s5 = s; l5 = length; break;
                case 6: s6 = s; l6 = length; break;
                case 7: s7 = s; l7 = length; break;
                default: break;
            }
            pos += length;
        }
        if (!s3 || !s5 || !s6 || !s7) { error = "the GRIB message is missing a section"; return false; }

        // ---- the grid (section 3) ----
        const int gridTemplate = l3 >= 14 ? be16(s3 + 12) : -1;
        if (gridTemplate == 0) return decodeLatLon(s3, l3, s5, l5, s6, l6, s7, l7, out, info, error, partial);
        if (l3 < 81 || gridTemplate != 30) { error = "unsupported grid template (need Lambert conformal 3.30 or latitude / longitude 3.0)"; return false; }
        const int shape = s3[14];
        double radius = 6371229.0;
        if (shape == 0) radius = 6367470.0;
        else if (shape == 1) radius = be32(s3 + 16) / std::pow(10.0, s3[15]);
        else if (shape == 6) radius = 6371229.0;
        else { error = "unsupported earth shape (need a sphere)"; return false; }
        const int nx = static_cast<int>(be32(s3 + 30)), ny = static_cast<int>(be32(s3 + 34));
        if (nx <= 0 || ny <= 0 || static_cast<int64_t>(nx) * ny > 60000000) { error = "unreasonable GRIB grid size"; return false; }
        const double la1 = sm32(s3 + 38) * 1e-6, lo1 = be32(s3 + 42) * 1e-6;
        const double lov = be32(s3 + 51) * 1e-6;
        const double dx = be32(s3 + 55) * 1e-3, dy = be32(s3 + 59) * 1e-3;
        const int scan = s3[64];
        const double latin1 = sm32(s3 + 65) * 1e-6, latin2 = sm32(s3 + 69) * 1e-6;
        if (std::fabs(dx - dy) > 1.0 || dx <= 0) { error = "unsupported grid spacing (need square cells)"; return false; }
        if (be32(s3 + 6) != static_cast<uint32_t>(nx) * static_cast<uint32_t>(ny)) { error = "the grid size does not match its point count"; return false; }

        const double pi = 3.14159265358979323846;
        const double lovWest = (lov > 180.0) ? lov - 360.0 : lov;
        const double lo1West = (lo1 > 180.0) ? lo1 - 360.0 : lo1;
        const double phi1 = latin1 * pi / 180.0;
        const double phi2 = latin2 * pi / 180.0;
        // one standard parallel: the cone constant is its sine; two: from both (Lambert conformal conic, as in grid.lambert_grid's setup)
        const double n = std::fabs(latin1 - latin2) < 1e-6 ? std::sin(phi1)
            : std::log(std::cos(phi1) / std::cos(phi2)) / std::log(std::tan(pi / 4.0 + phi2 / 2.0) / std::tan(pi / 4.0 + phi1 / 2.0));
        const double f = std::cos(phi1) * std::pow(std::tan(pi / 4.0 + phi1 / 2.0), n) / n;
        auto rho = [&](double phi) { return radius * f / std::pow(std::tan(pi / 4.0 + phi / 2.0), n); };
        const double rho0 = rho(phi1);
        double dl = (lo1West - lovWest) * pi / 180.0;
        dl = std::fmod(dl + 3.0 * pi, 2.0 * pi) - pi;
        const double r1 = rho(la1 * pi / 180.0);
        const double firstX = r1 * std::sin(n * dl);
        const double firstY = rho0 - r1 * std::cos(n * dl);

        int64_t decoded = 0;
        if (!unpack(s5, l5, s6, l6, s7, l7, nx, ny, scan, out, error, partial, decoded)) return false;
        info.valuesDecoded = decoded;
        const bool iNegative = (scan & 0x80) != 0, jPositive = (scan & 0x40) != 0;
        info.columns = nx; info.rows = ny;
        info.parallel = latin1; info.parallel2 = latin2; info.centralMeridian = lovWest; info.radius = radius; info.cellMeters = dx;
        info.firstX = firstX; info.firstY = firstY;
        // the grid is aligned with the projection's axes: when the file starts at the east or north edge, the south-west cell is the rest of the row / column away
        if (iNegative) info.firstX = firstX - (nx - 1) * dx;
        if (!jPositive) info.firstY = firstY - (ny - 1) * dy;
        return true;
    }
}
