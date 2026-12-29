#include "transport.h"
int32_t reader_take_command(uint8_t *ctx, uint64_t *header, size_t fields, uint8_t *html, size_t capacity) {
    struct transport *t = (struct transport *)ctx;
    if (!t || !t->next || fields != 9 || capacity != 65536) return -1;
    return t->next(t->context, header, fields, html, capacity);
}
int32_t reader_emit_reply(uint8_t *ctx, uint64_t generation, uint64_t sequence,
                          int32_t status, const uint32_t *meta, size_t count,
                          const uint8_t *pixels, size_t length) {
    struct transport *t = (struct transport *)ctx;
    if (!t || !t->reply || length > 12000000) return -1;
    if (status > 0 ? (length != (size_t)status || count != 4) : (length || count)) return -1;
    return t->reply(t->context, generation, sequence, status, meta, count, pixels, length);
}
