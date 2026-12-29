#ifndef BLOOD_READER_TRANSPORT
#define BLOOD_READER_TRANSPORT
#include <stdint.h>
#include <stddef.h>
// Private to one synchronous invocation on the native owner thread.
struct transport {
    void *context;
    int32_t (*next)(void *, uint64_t *, size_t, uint8_t *, size_t);
    int32_t (*reply)(void *, uint64_t, uint64_t, int32_t, const uint32_t *, size_t, const uint8_t *, size_t);
};
#endif
