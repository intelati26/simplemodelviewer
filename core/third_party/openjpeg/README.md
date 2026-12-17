# OpenJPEG 2.5.4 (decoder)

The JPEG 2000 reader of the core, for GRIB2 data packed with template 5.40 (SPC's `spc_post` files on NOMADS).
Source: https://github.com/uclouvain/openjpeg, tag v2.5.4 (`src/lib/openjp2`), BSD 2-clause license (`LICENSE`).
Only the library's own sources (the list of `OPENJPEG_SRCS` in its CMakeLists) are here, unchanged; `opj_config.h` and
`opj_config_private.h` replace the two files its build generates. Built with `OPJ_STATIC` and `MUTEX_stub` (one thread).
