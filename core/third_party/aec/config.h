/* the decoder of libaec (Mathis Rosenhauer et al., BSD 2-clause, LICENSE.txt here), as the GRIB2 template 5.42 (CCSDS) of DWD's ICON files needs it: only decode.c, vector.c and their headers; this
   replaces the config.h the library's build makes */
#ifndef AEC_CONFIG_H
#define AEC_CONFIG_H
#ifdef _MSC_VER
#define HAVE_BSR64 1
#endif
#endif
