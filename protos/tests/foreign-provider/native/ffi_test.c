/*
 * THE LICENSED WORK IS PROVIDED UNDER THE TERMS OF THE ADAPTIVE PUBLIC LICENSE
 * ("LICENSE") AS FIRST COMPLETED BY: Guillermo Adrián Molina. ANY USE, PUBLIC
 * DISPLAY, PUBLIC PERFORMANCE, REPRODUCTION OR DISTRIBUTION OF, OR PREPARATION OF
 * DERIVATIVE WORKS BASED ON, THE LICENSED WORK CONSTITUTES RECIPIENT'S ACCEPTANCE
 * OF THIS LICENSE AND ITS TERMS, WHETHER OR NOT SUCH RECIPIENT READS THE TERMS OF
 * THE LICENSE. "LICENSED WORK" AND "RECIPIENT" ARE DEFINED IN THE LICENSE. A COPY
 * OF THE LICENSE IS LOCATED IN THE TEXT FILE ENTITLED "LICENSE.TXT" ACCOMPANYING
 * THE CONTENTS OF THIS FILE. IF A COPY OF THE LICENSE DOES NOT ACCOMPANY THIS
 * FILE, A COPY OF THE LICENSE MAY ALSO BE OBTAINED AT THE FOLLOWING WEB SITE:
 * https://github.com/guillermomolina/protos
 *
 * Software distributed under the License is distributed on an "AS IS" basis,
 * WITHOUT WARRANTY OF ANY KIND, either express or implied. See the License for
 * the specific language governing rights and limitations under the License.
 */

/*
 * I144 generic ABI fixture for the external FFM provider. It depends on no
 * library beyond the C runtime and is compiled only by
 * dist/test_external_foreign_providers.py. Every symbol is small and generic;
 * none imitates SQLite.
 */

#include <stdarg.h>
#include <stddef.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>

/* ---- scalars */

int32_t ffi_test_add_i32(int32_t left, int32_t right) { return left + right; }

int32_t ffi_test_i32_identity(int32_t value) { return value; }

int64_t ffi_test_i64_identity(int64_t value) { return value; }

size_t ffi_test_size_identity(size_t value) { return value; }

size_t ffi_test_size_max(void) { return SIZE_MAX; }

double ffi_test_scale(double value, double factor) { return value * factor; }

static int32_t ffi_test_calls;

void ffi_test_touch(void) { ffi_test_calls++; }

int32_t ffi_test_touch_count(void) { return ffi_test_calls; }

/* ---- NUL-terminated UTF-8 text input */

size_t ffi_test_utf8_length(const char *text) { return text == NULL ? 0 : strlen(text); }

/* Sum of the octets, to prove the exact UTF-8 encoding crossed. */
int64_t ffi_test_octet_sum(const char *text) {
    int64_t sum = 0;
    for (const unsigned char *p = (const unsigned char *)text; *p != 0; p++) {
        sum += *p;
    }
    return sum;
}

/* ---- out parameters */

int32_t ffi_test_divmod(int32_t dividend, int32_t divisor, int32_t *quotient, int32_t *remainder) {
    if (divisor == 0) {
        return 1;
    }
    *quotient = dividend / divisor;
    *remainder = dividend % divisor;
    return 0;
}

/* Reports whether the out slot arrived zero-initialized. */
int32_t ffi_test_out_was_zero(int64_t *slot) {
    int32_t was_zero = *slot == 0;
    *slot = 77;
    return was_zero;
}

/* ---- opaque owned resources */

typedef struct ffi_test_counter {
    int64_t value;
} ffi_test_counter;

static int32_t ffi_test_live;
static int32_t ffi_test_destroyed;

ffi_test_counter *ffi_test_counter_new(int64_t initial) {
    ffi_test_counter *counter = malloc(sizeof *counter);
    if (counter != NULL) {
        counter->value = initial;
        ffi_test_live++;
    }
    return counter;
}

/* Status-and-resource: answers 0 or 7 and always delivers a resource. */
int32_t ffi_test_counter_open(int64_t initial, int32_t fail, ffi_test_counter **out) {
    *out = ffi_test_counter_new(initial);
    return fail ? 7 : 0;
}

/* Answers NULL through the out slot. */
int32_t ffi_test_counter_open_none(ffi_test_counter **out) {
    *out = NULL;
    return 3;
}

/*
 * Two pointer outs: NULL into the first, a fresh owned counter into the
 * second; answers status 5. Declaring the first as a non-nullable opaque
 * makes the conversion fail after the second was produced (custody regression).
 */
int32_t ffi_test_counter_open_pair(ffi_test_counter **missing, ffi_test_counter **out,
                                   int64_t initial) {
    *missing = NULL;
    *out = ffi_test_counter_new(initial);
    return 5;
}

int64_t ffi_test_counter_increment(ffi_test_counter *counter) { return ++counter->value; }

int32_t ffi_test_counter_free(ffi_test_counter *counter) {
    if (counter == NULL) {
        return -1;
    }
    free(counter);
    ffi_test_live--;
    ffi_test_destroyed++;
    return 0;
}

int32_t ffi_test_live_count(void) { return ffi_test_live; }

int32_t ffi_test_destroyed_count(void) { return ffi_test_destroyed; }

/* Accepts NULL; answers 1 for a NULL pointer and 0 otherwise. */
int32_t ffi_test_is_null(const ffi_test_counter *counter) { return counter == NULL; }

/* ---- borrowed memory with explicit length and later invalidation */

static unsigned char ffi_test_buffer[8];
static int32_t ffi_test_buffer_length;

/* Fills the static buffer with 0..length-1 (length <= 8) and answers it. */
const unsigned char *ffi_test_bytes(int32_t length) {
    if (length < 0 || length > 8) {
        return NULL;
    }
    for (int32_t i = 0; i < length; i++) {
        ffi_test_buffer[i] = (unsigned char)(i * 3 + 250);
    }
    ffi_test_buffer_length = length;
    return ffi_test_buffer;
}

int32_t ffi_test_bytes_length(void) { return ffi_test_buffer_length; }

/* Overwrites the buffer: borrowed regions obtained before are no longer valid. */
void ffi_test_bytes_clobber(void) {
    memset(ffi_test_buffer, 0xEE, sizeof ffi_test_buffer);
    ffi_test_buffer_length = 0;
}

const unsigned char *ffi_test_null_bytes(void) { return NULL; }

/* ---- LIB030 private length-carrying inputs */

/*
 * Copies a length-carrying input only when the destructor is the copy sentinel
 * ((void (*)(void *)) -1), as a copying C API does, and records whether the
 * region was non-NULL and NUL-guarded. Answers the length, or -1 on misuse.
 */
#define FFI_TEST_INPUT_MAX 64
static unsigned char ffi_test_input[FFI_TEST_INPUT_MAX];
static int32_t ffi_test_input_length = -1;
static int32_t ffi_test_input_calls;
static int32_t ffi_test_input_guarded;

int32_t ffi_test_input_copy(const unsigned char *data, int32_t length, void (*destructor)(void *)) {
    ffi_test_input_calls++;
    if (data == NULL || length < 0 || destructor != (void (*)(void *))-1) {
        return -1;
    }
    int32_t kept = length < FFI_TEST_INPUT_MAX ? length : FFI_TEST_INPUT_MAX;
    memcpy(ffi_test_input, data, (size_t)kept);
    ffi_test_input_length = length;
    ffi_test_input_guarded = data[length] == 0;
    return length;
}

/* Reads the private copy after the call that supplied it has returned. */
int32_t ffi_test_input_byte(int32_t index) {
    if (index < 0 || index >= ffi_test_input_length || index >= FFI_TEST_INPUT_MAX) {
        return -1;
    }
    return ffi_test_input[index];
}

int32_t ffi_test_input_calls_count(void) { return ffi_test_input_calls; }

int32_t ffi_test_input_was_guarded(void) { return ffi_test_input_guarded; }

/* Writes text + skip as the tail; a negative skip writes NULL. */
int32_t ffi_test_tail(const char *text, int32_t skip, const char **tail) {
    *tail = skip < 0 ? NULL : text + skip;
    return 0;
}

/* First octet of the private copy, readable from any session as int32_t f(void). */
int32_t ffi_test_input_byte_zero(void) { return ffi_test_input_byte(0); }

/* ---- fixed-width scalars: identities, outputs and an entry counter */

static int32_t ffi_test_scalar_calls;

int32_t ffi_test_scalar_calls_count(void) { return ffi_test_scalar_calls; }

int8_t ffi_test_i8_identity(int8_t value) {
    ffi_test_scalar_calls++;
    return value;
}

uint8_t ffi_test_u8_identity(uint8_t value) {
    ffi_test_scalar_calls++;
    return value;
}

int16_t ffi_test_i16_identity(int16_t value) {
    ffi_test_scalar_calls++;
    return value;
}

uint16_t ffi_test_u16_identity(uint16_t value) {
    ffi_test_scalar_calls++;
    return value;
}

uint32_t ffi_test_u32_identity(uint32_t value) {
    ffi_test_scalar_calls++;
    return value;
}

uint64_t ffi_test_u64_identity(uint64_t value) {
    ffi_test_scalar_calls++;
    return value;
}

float ffi_test_f32_identity(float value) {
    ffi_test_scalar_calls++;
    return value;
}

/* A valid C signature whose physical shape is deliberately not registered for Native Image. */
float ffi_test_f32_add(float left, float right) {
    ffi_test_scalar_calls++;
    return left + right;
}

/* Writes the extreme values of the narrow widths through real native pointers. */
int32_t ffi_test_out_narrow(int8_t *i8, uint8_t *u8, int16_t *i16, uint16_t *u16) {
    ffi_test_scalar_calls++;
    *i8 = INT8_MIN;
    *u8 = UINT8_MAX;
    *i16 = INT16_MIN;
    *u16 = UINT16_MAX;
    return 4;
}

/* Writes unsigned values above the signed ranges and one binary32 value. */
int32_t ffi_test_out_wide(uint32_t *u32, uint64_t *u64, float *f32) {
    ffi_test_scalar_calls++;
    *u32 = UINT32_MAX;
    *u64 = UINT64_MAX - 1;
    *f32 = -1.5f;
    return 3;
}

/* ---- C aggregate layouts measured by the C compiler itself */

struct ffi_test_padded {
    int8_t a;
    int32_t b;
    int16_t c;
};

struct ffi_test_nested {
    int8_t tag;
    struct ffi_test_padded inner;
    double d;
};

union ffi_test_mixed {
    int8_t small;
    int64_t wide;
    uint16_t half[5];
};

struct ffi_test_with_array {
    int16_t head;
    struct ffi_test_padded items[3];
    int8_t tail;
};

struct ffi_test_with_pointer {
    int8_t flag;
    void *data;
    float ratio;
};

struct ffi_test_with_union {
    uint8_t kind;
    union ffi_test_mixed value;
    uint32_t after;
};

/* C has no pointer nullability: a pointer that may be NULL has the pointer layout. */
struct ffi_test_with_nullable {
    uint8_t tag;
    struct ffi_test_padded *next;
    float ratio;
};

/*
 * One numbered C fact per query, computed with sizeof, _Alignof and offsetof;
 * answers -1 for an unknown query.
 */
int64_t ffi_test_layout(int64_t query) {
    switch (query) {
    case 0: return (int64_t)sizeof(int8_t);
    case 1: return (int64_t)_Alignof(int8_t);
    case 2: return (int64_t)sizeof(uint8_t);
    case 3: return (int64_t)_Alignof(uint8_t);
    case 4: return (int64_t)sizeof(int16_t);
    case 5: return (int64_t)_Alignof(int16_t);
    case 6: return (int64_t)sizeof(uint16_t);
    case 7: return (int64_t)_Alignof(uint16_t);
    case 8: return (int64_t)sizeof(int32_t);
    case 9: return (int64_t)_Alignof(int32_t);
    case 10: return (int64_t)sizeof(uint32_t);
    case 11: return (int64_t)_Alignof(uint32_t);
    case 12: return (int64_t)sizeof(int64_t);
    case 13: return (int64_t)_Alignof(int64_t);
    case 14: return (int64_t)sizeof(uint64_t);
    case 15: return (int64_t)_Alignof(uint64_t);
    case 16: return (int64_t)sizeof(size_t);
    case 17: return (int64_t)_Alignof(size_t);
    case 18: return (int64_t)sizeof(float);
    case 19: return (int64_t)_Alignof(float);
    case 20: return (int64_t)sizeof(double);
    case 21: return (int64_t)_Alignof(double);
    case 22: return (int64_t)sizeof(void *);
    case 23: return (int64_t)_Alignof(void *);

    case 30: return (int64_t)sizeof(struct ffi_test_padded);
    case 31: return (int64_t)_Alignof(struct ffi_test_padded);
    case 32: return (int64_t)offsetof(struct ffi_test_padded, a);
    case 33: return (int64_t)offsetof(struct ffi_test_padded, b);
    case 34: return (int64_t)offsetof(struct ffi_test_padded, c);

    case 40: return (int64_t)sizeof(struct ffi_test_nested);
    case 41: return (int64_t)_Alignof(struct ffi_test_nested);
    case 42: return (int64_t)offsetof(struct ffi_test_nested, inner);
    case 43: return (int64_t)offsetof(struct ffi_test_nested, inner.c);
    case 44: return (int64_t)offsetof(struct ffi_test_nested, d);

    case 50: return (int64_t)sizeof(union ffi_test_mixed);
    case 51: return (int64_t)_Alignof(union ffi_test_mixed);
    case 52: return (int64_t)offsetof(union ffi_test_mixed, wide);
    case 53: return (int64_t)offsetof(union ffi_test_mixed, half[4]);

    case 60: return (int64_t)sizeof(struct ffi_test_padded[4]);
    case 61: return (int64_t)_Alignof(struct ffi_test_padded[4]);

    case 70: return (int64_t)sizeof(struct ffi_test_with_array);
    case 71: return (int64_t)_Alignof(struct ffi_test_with_array);
    case 72: return (int64_t)offsetof(struct ffi_test_with_array, items);
    case 73: return (int64_t)offsetof(struct ffi_test_with_array, items[2].c);
    case 74: return (int64_t)offsetof(struct ffi_test_with_array, tail);

    case 80: return (int64_t)sizeof(struct ffi_test_with_pointer);
    case 81: return (int64_t)_Alignof(struct ffi_test_with_pointer);
    case 82: return (int64_t)offsetof(struct ffi_test_with_pointer, data);
    case 83: return (int64_t)offsetof(struct ffi_test_with_pointer, ratio);

    case 90: return (int64_t)sizeof(struct ffi_test_with_union);
    case 91: return (int64_t)_Alignof(struct ffi_test_with_union);
    case 92: return (int64_t)offsetof(struct ffi_test_with_union, value);
    case 93: return (int64_t)offsetof(struct ffi_test_with_union, value.half[3]);
    case 94: return (int64_t)offsetof(struct ffi_test_with_union, after);

    case 100: return (int64_t)sizeof(struct ffi_test_with_nullable);
    case 101: return (int64_t)_Alignof(struct ffi_test_with_nullable);
    case 102: return (int64_t)offsetof(struct ffi_test_with_nullable, tag);
    case 103: return (int64_t)offsetof(struct ffi_test_with_nullable, next);
    case 104: return (int64_t)offsetof(struct ffi_test_with_nullable, ratio);
    default: return -1;
    }
}

/*
 * ---- typed pointers: real pointer results, parameters and out slots
 *
 * Every function counts its entries, so a rejected call is observable as an
 * unchanged counter. The static storage is never written by Protos: pointer
 * capabilities carry no readable extent.
 */

static const uint8_t ffi_test_pointer_storage[4] = {42, 7, 255, 0};
static int32_t ffi_test_pointer_calls;

/* Answers the static storage, or NULL when present is zero. */
const uint8_t *ffi_test_pointer_octets(int32_t present) {
    ffi_test_pointer_calls++;
    return present ? ffi_test_pointer_storage : NULL;
}

/* Reads the first octet; answers -1 for NULL. */
int32_t ffi_test_pointer_first(const uint8_t *data) {
    ffi_test_pointer_calls++;
    return data == NULL ? -1 : data[0];
}

/* Writes the static storage through a pointer out slot; answers 1. */
int32_t ffi_test_pointer_out(const uint8_t **out) {
    ffi_test_pointer_calls++;
    *out = ffi_test_pointer_storage;
    return 1;
}

/*
 * NULL into the pointer out, a fresh owned counter (initial 11) into the
 * second out; answers 9. Declaring the first out as a non-nullable pointer
 * makes the conversion fail after the owned counter was produced.
 */
int32_t ffi_test_pointer_mixed(const uint8_t **missing, ffi_test_counter **out) {
    ffi_test_pointer_calls++;
    *missing = NULL;
    *out = ffi_test_counter_new(11);
    return 9;
}

/* Receives a counter through an untyped pointer and answers its value. */
int32_t ffi_test_pointer_counter_value(const void *data) {
    ffi_test_pointer_calls++;
    return (int32_t)((const ffi_test_counter *)data)->value;
}

int32_t ffi_test_pointer_calls_count(void) { return ffi_test_pointer_calls; }

/*
 * ---- native memory: Protos-allocated regions observed and mutated by C
 *
 * The structures mirror layouts declared in ffm-native-memory.protos; Protos
 * computes their offsets independently and the program cross-checks them with
 * ffi_test_memory_layout. Every function counts its entries, so a call
 * rejected before native entry leaves the counter unchanged. Only registered
 * physical shapes are used: I(I), I(P), I(P,I), L(P,I), D(P,I), P(I), L().
 */

typedef struct ffi_test_memory_inner {
    int32_t a;
    double b;
} ffi_test_memory_inner;

typedef struct ffi_test_memory_outer {
    uint8_t tag;
    ffi_test_memory_inner inner;
    int16_t values[3];
    const ffi_test_memory_inner *next;
} ffi_test_memory_outer;

static int32_t ffi_test_memory_calls;

/* Mutable library-static storage, accredited only by an explicit assertion. */
static ffi_test_memory_inner ffi_test_memory_static_inner = {7, 2.5};

/* 0 sizeof outer, 1 offsetof inner, 2 offsetof values, 3 offsetof next, 4 sizeof inner. */
int32_t ffi_test_memory_layout(int32_t query) {
    ffi_test_memory_calls++;
    switch (query) {
    case 0: return (int32_t)sizeof(ffi_test_memory_outer);
    case 1: return (int32_t)offsetof(ffi_test_memory_outer, inner);
    case 2: return (int32_t)offsetof(ffi_test_memory_outer, values);
    case 3: return (int32_t)offsetof(ffi_test_memory_outer, next);
    case 4: return (int32_t)sizeof(ffi_test_memory_inner);
    default: return -1;
    }
}

/*
 * Reads one integer of an outer structure: 0 tag, 1 inner.a, 2..4
 * values[0..2], 5 next->a (-1 when next is NULL).
 */
int64_t ffi_test_memory_read(const ffi_test_memory_outer *outer, int32_t field) {
    ffi_test_memory_calls++;
    switch (field) {
    case 0: return outer->tag;
    case 1: return outer->inner.a;
    case 2: case 3: case 4: return outer->values[field - 2];
    case 5: return outer->next == NULL ? -1 : outer->next->a;
    default: return -2;
    }
}

/* 0 inner.b, 1 next->b (NaN when next is NULL). */
double ffi_test_memory_double(const ffi_test_memory_outer *outer, int32_t which) {
    ffi_test_memory_calls++;
    if (which == 0) {
        return outer->inner.b;
    }
    return outer->next == NULL ? 0.0 / 0.0 : outer->next->b;
}

/* Writes tag, inner.a, inner.b and values from one seed; answers 1. */
int32_t ffi_test_memory_write(ffi_test_memory_outer *outer, int32_t seed) {
    ffi_test_memory_calls++;
    outer->tag = (uint8_t)seed;
    outer->inner.a = seed;
    outer->inner.b = seed * 0.5;
    for (int index = 0; index < 3; index++) {
        outer->values[index] = (int16_t)(seed + index);
    }
    return 1;
}

/* Reads the a member of an inner structure received through a typed pointer. */
int32_t ffi_test_memory_inner_a(const ffi_test_memory_inner *inner) {
    ffi_test_memory_calls++;
    return inner == NULL ? -1 : inner->a;
}

/* Answers the mutable static inner structure, or NULL when present is zero. */
ffi_test_memory_inner *ffi_test_memory_static(int32_t present) {
    ffi_test_memory_calls++;
    return present ? &ffi_test_memory_static_inner : NULL;
}

/* The current a member of the static inner structure. */
int64_t ffi_test_memory_static_a(void) {
    ffi_test_memory_calls++;
    return ffi_test_memory_static_inner.a;
}

int32_t ffi_test_memory_calls_count(void) { return ffi_test_memory_calls; }

/*
 * ---- by-value groups: structs and unions passed and returned by value
 *
 * Every group entry point counts its entries in ffi_test_group_calls, so a
 * call rejected before native entry leaves the counter unchanged; the query
 * itself does not count. The layouts are measured independently by
 * ffi_test_group_layout with sizeof, _Alignof and offsetof.
 */

typedef struct ffi_test_group_large {
    int64_t x;
    int64_t y;
    int64_t z;
} ffi_test_group_large;

typedef union ffi_test_group_choice {
    int64_t integer;
    double real;
} ffi_test_group_choice;

typedef union ffi_test_group_padded_union {
    int64_t wide;
    uint8_t bytes[9];
} ffi_test_group_padded_union;

typedef struct ffi_test_group_nested {
    ffi_test_group_choice choice;
    float ratios[2];
} ffi_test_group_nested;

/* Same size and alignment as ffi_test_memory_inner, different physical layout. */
typedef struct ffi_test_group_reversed {
    double b;
    int32_t a;
} ffi_test_group_reversed;

_Static_assert(sizeof(ffi_test_group_padded_union) == 16, "padded union size");
_Static_assert(_Alignof(ffi_test_group_padded_union) == 8, "padded union alignment");

static int32_t ffi_test_group_calls;

int32_t ffi_test_group_calls_count(void) { return ffi_test_group_calls; }

ffi_test_memory_inner ffi_test_group_inner_make(void) {
    ffi_test_group_calls++;
    ffi_test_memory_inner value = {17, 2.5};
    return value;
}

ffi_test_memory_inner ffi_test_group_inner_transform(ffi_test_memory_inner value) {
    ffi_test_group_calls++;
    value.a += 7;
    value.b *= 2.0;
    return value;
}

int32_t ffi_test_group_inner_measure(ffi_test_memory_inner value) {
    ffi_test_group_calls++;
    return value.a;
}

ffi_test_group_large ffi_test_group_large_transform(ffi_test_group_large value) {
    ffi_test_group_calls++;
    value.x += 1;
    value.y *= 2;
    value.z = -value.z;
    return value;
}

ffi_test_group_choice ffi_test_group_union_integer(ffi_test_group_choice value) {
    ffi_test_group_calls++;
    value.integer += 100;
    return value;
}

ffi_test_group_choice ffi_test_group_union_float(ffi_test_group_choice value) {
    ffi_test_group_calls++;
    value.real *= 4.0;
    return value;
}

ffi_test_group_padded_union
ffi_test_group_padded_union_transform(ffi_test_group_padded_union value) {
    ffi_test_group_calls++;
    value.bytes[0] = (uint8_t)(value.bytes[0] + 1);
    value.bytes[8] = (uint8_t)(value.bytes[8] ^ 0xFF);
    return value;
}

/* The pointer member is preserved as pointer bits and never dereferenced. */
ffi_test_memory_outer ffi_test_group_outer_transform(ffi_test_memory_outer value) {
    ffi_test_group_calls++;
    value.tag = (uint8_t)(value.tag + 1);
    value.inner.a *= 3;
    value.inner.b += 0.5;
    for (int index = 0; index < 3; index++) {
        value.values[index] = (int16_t)(value.values[index] + 10 * (index + 1));
    }
    return value;
}

ffi_test_group_nested ffi_test_group_nested_transform(ffi_test_group_nested value) {
    ffi_test_group_calls++;
    value.choice.integer -= 5;
    value.ratios[0] *= 2.0f;
    value.ratios[1] += 0.25f;
    return value;
}

/* A group return, a struct out and a union out, each with distinct values. */
ffi_test_memory_inner ffi_test_group_mixed(ffi_test_memory_inner value, int32_t delta,
                                           ffi_test_memory_inner *first,
                                           ffi_test_group_choice *second) {
    ffi_test_group_calls++;
    first->a = value.a * 2;
    first->b = value.b - 1.0;
    second->integer = (int64_t)value.a + delta + 1000;
    value.a += delta;
    value.b += 0.5;
    return value;
}

/*
 * NULL into the first out, a deterministic group into the second and a fresh
 * owned counter (initial 23) into the third; answers 6. Declaring the first
 * out as a non-nullable pointer makes the conversion fail after both the
 * group root and the owned counter exist.
 */
int32_t ffi_test_group_failure(int32_t **missing, ffi_test_memory_inner *group,
                               ffi_test_counter **owned) {
    ffi_test_group_calls++;
    *missing = NULL;
    group->a = 41;
    group->b = 0.75;
    *owned = ffi_test_counter_new(23);
    return 6;
}

/* A valid by-value signature deliberately absent from the Native Image registration. */
ffi_test_group_reversed ffi_test_group_reverse(ffi_test_group_reversed value) {
    ffi_test_group_calls++;
    value.b = value.b * 10.0;
    value.a = value.a - 3;
    return value;
}

/* One numbered C fact per query about the group fixtures; -1 when unknown. */
int64_t ffi_test_group_layout(int64_t query) {
    switch (query) {
    case 0: return (int64_t)sizeof(ffi_test_memory_inner);
    case 1: return (int64_t)_Alignof(ffi_test_memory_inner);
    case 2: return (int64_t)offsetof(ffi_test_memory_inner, b);
    case 10: return (int64_t)sizeof(ffi_test_group_large);
    case 11: return (int64_t)_Alignof(ffi_test_group_large);
    case 12: return (int64_t)offsetof(ffi_test_group_large, z);
    case 20: return (int64_t)sizeof(ffi_test_group_choice);
    case 21: return (int64_t)_Alignof(ffi_test_group_choice);
    case 22: return (int64_t)offsetof(ffi_test_group_choice, real);
    case 30: return (int64_t)sizeof(ffi_test_group_padded_union);
    case 31: return (int64_t)_Alignof(ffi_test_group_padded_union);
    case 32: return (int64_t)offsetof(ffi_test_group_padded_union, bytes[8]);
    case 40: return (int64_t)sizeof(ffi_test_memory_outer);
    case 41: return (int64_t)_Alignof(ffi_test_memory_outer);
    case 42: return (int64_t)offsetof(ffi_test_memory_outer, inner);
    case 43: return (int64_t)offsetof(ffi_test_memory_outer, inner.b);
    case 44: return (int64_t)offsetof(ffi_test_memory_outer, values);
    case 45: return (int64_t)offsetof(ffi_test_memory_outer, values[2]);
    case 46: return (int64_t)offsetof(ffi_test_memory_outer, next);
    case 50: return (int64_t)sizeof(ffi_test_group_nested);
    case 51: return (int64_t)_Alignof(ffi_test_group_nested);
    case 52: return (int64_t)offsetof(ffi_test_group_nested, ratios);
    case 53: return (int64_t)offsetof(ffi_test_group_nested, ratios[1]);
    case 60: return (int64_t)sizeof(ffi_test_group_reversed);
    case 61: return (int64_t)_Alignof(ffi_test_group_reversed);
    case 62: return (int64_t)offsetof(ffi_test_group_reversed, a);
    default: return -1;
    }
}

/*
 * ---- explicit variadic downcalls
 *
 * Genuinely variadic entry points read their tail with va_arg in the C
 * default-promoted types. Every one counts its entries in
 * ffi_test_variadic_calls, so a call rejected before native entry leaves the
 * counter unchanged; the queries below never count. The registered Native
 * shapes are I(I)@1, I(I,I)@1, D(I,D)@1, I(I,I,L,L,L)@1,
 * I(I,L,D,L,D,L,D,L,D,L,D,L,D,P,D,P,D,D)@1, I(P,I,I)@2, I(I,P)@1,
 * I(I,L,P)@2 and struct(L,L,L)(struct(I,padding(4),D),I,I)@2;
 * ffi_test_variadic_unregistered is valid only as the unregistered I(I,I)@2.
 */

static int32_t ffi_test_variadic_calls;

int32_t ffi_test_variadic_calls_count(void) { return ffi_test_variadic_calls; }

/* Selector 0 consumes no tail value and answers 77; selector 1 answers one promoted int. */
int32_t ffi_test_variadic_i32(int32_t selector, ...) {
    ffi_test_variadic_calls++;
    int32_t result = 77;
    if (selector == 1) {
        va_list tail;
        va_start(tail, selector);
        result = va_arg(tail, int);
        va_end(tail);
    }
    return result;
}

/* Selector 0 consumes no tail value and answers -1.0; selector 1 answers one promoted double. */
double ffi_test_variadic_f64(int32_t selector, ...) {
    ffi_test_variadic_calls++;
    double result = -1.0;
    if (selector == 1) {
        va_list tail;
        va_start(tail, selector);
        result = va_arg(tail, double);
        va_end(tail);
    }
    return result;
}

static uint32_t ffi_test_variadic_u32;
static int64_t ffi_test_variadic_i64;
static uint64_t ffi_test_variadic_u64;
static size_t ffi_test_variadic_size;

/*
 * Selector 1 consumes a uint32_t, an int64_t, a uint64_t and a size_t, keeps
 * them for the queries below and answers 4; any other selector consumes
 * nothing and answers 0.
 */
int32_t ffi_test_variadic_wide(int32_t selector, ...) {
    ffi_test_variadic_calls++;
    if (selector != 1) {
        return 0;
    }
    va_list tail;
    va_start(tail, selector);
    ffi_test_variadic_u32 = va_arg(tail, uint32_t);
    ffi_test_variadic_i64 = va_arg(tail, int64_t);
    ffi_test_variadic_u64 = va_arg(tail, uint64_t);
    ffi_test_variadic_size = va_arg(tail, size_t);
    va_end(tail);
    return 4;
}

/* The int64_t kept by ffi_test_variadic_wide. */
int64_t ffi_test_variadic_wide_signed(void) { return ffi_test_variadic_i64; }

/* A kept unsigned value: 0 the uint32_t, 1 the uint64_t, 2 the size_t. */
uint64_t ffi_test_variadic_wide_unsigned(int64_t which) {
    switch (which) {
    case 0: return ffi_test_variadic_u32;
    case 1: return ffi_test_variadic_u64;
    case 2: return ffi_test_variadic_size;
    default: return 0;
    }
}

/*
 * Selector 1 consumes six int64_t and nine double tail values interleaved
 * with a typed pointer to octets and a NUL-terminated string, more values
 * than the integer and floating-point argument registers, so the last ones
 * travel on the stack. Tail position 2k+1 holds (k+1) * 2^40, negated for
 * odd k, and position 2k+2 holds k + 1.5 (k = 0..5); then the pointer
 * (first octet 42), 7.5, the UTF-8 string "variadic " plus U+00E9, 8.5
 * and 9.5. Answers 0 when every value matches, else the 1-based tail
 * position of the first mismatch; any other selector consumes nothing and
 * answers -1.
 */
int32_t ffi_test_variadic_mixed(int32_t selector, ...) {
    ffi_test_variadic_calls++;
    if (selector != 1) {
        return -1;
    }
    va_list tail;
    va_start(tail, selector);
    int32_t mismatch = 0;
    int32_t position = 0;
    for (int64_t index = 0; index < 6; index++) {
        int64_t expected = (index + 1) * INT64_C(1099511627776) * (index % 2 == 0 ? 1 : -1);
        int64_t integer = va_arg(tail, int64_t);
        double real = va_arg(tail, double);
        position++;
        if (mismatch == 0 && integer != expected) {
            mismatch = position;
        }
        position++;
        if (mismatch == 0 && real != (double)index + 1.5) {
            mismatch = position;
        }
    }
    const uint8_t *octets = va_arg(tail, const uint8_t *);
    position++;
    if (mismatch == 0 && (octets == NULL || octets[0] != 42)) {
        mismatch = position;
    }
    double seventh = va_arg(tail, double);
    position++;
    if (mismatch == 0 && seventh != 7.5) {
        mismatch = position;
    }
    const char *text = va_arg(tail, const char *);
    position++;
    if (mismatch == 0 && (text == NULL || strcmp(text, "variadic \xc3\xa9") != 0)) {
        mismatch = position;
    }
    double eighth = va_arg(tail, double);
    position++;
    if (mismatch == 0 && eighth != 8.5) {
        mismatch = position;
    }
    double ninth = va_arg(tail, double);
    position++;
    if (mismatch == 0 && ninth != 9.5) {
        mismatch = position;
    }
    va_end(tail);
    return mismatch;
}

/*
 * A fixed out before the boundary: consumes one promoted int, writes it plus
 * 1000 into output and answers selector + 1.
 */
int32_t ffi_test_variadic_out(int32_t *output, int32_t selector, ...) {
    ffi_test_variadic_calls++;
    va_list tail;
    va_start(tail, selector);
    int32_t value = va_arg(tail, int);
    va_end(tail);
    *output = value + 1000;
    return selector + 1;
}

/*
 * One pointer tail value read according to selector: 0 a typed pointer to
 * octets (its first octet), 1 an ffi_test_counter (its value), 2 a
 * NUL-terminated string (its octet length); -1 for NULL, which is never
 * dereferenced, and -2 for an unknown selector.
 */
int32_t ffi_test_variadic_pointer(int32_t selector, ...) {
    ffi_test_variadic_calls++;
    va_list tail;
    va_start(tail, selector);
    int32_t result = -2;
    if (selector == 0) {
        const uint8_t *octets = va_arg(tail, const uint8_t *);
        result = octets == NULL ? -1 : octets[0];
    } else if (selector == 1) {
        const ffi_test_counter *counter = va_arg(tail, const ffi_test_counter *);
        result = counter == NULL ? -1 : (int32_t)counter->value;
    } else if (selector == 2) {
        const char *text = va_arg(tail, const char *);
        result = text == NULL ? -1 : (int32_t)strlen(text);
    }
    va_end(tail);
    return result;
}

/* Four 16-bit members: the layout of a terminal window-size record. */
typedef struct ffi_test_variadic_quad {
    uint16_t rows;
    uint16_t columns;
    uint16_t width;
    uint16_t height;
} ffi_test_variadic_quad;

_Static_assert(sizeof(ffi_test_variadic_quad) == 8, "quad size");
_Static_assert(_Alignof(ffi_test_variadic_quad) == 2, "quad alignment");
_Static_assert(sizeof(unsigned long) == 8, "LP64 unsigned long");

/*
 * The LP64 physical shape of ioctl, I(I,L,P)@2: one pointer tail value
 * addressing a quad, filled with values derived from fd and request. Answers
 * 0, or -1 for NULL, which is never dereferenced. Only the ABI is exercised.
 */
int32_t ffi_test_variadic_request(int32_t fd, unsigned long request, ...) {
    ffi_test_variadic_calls++;
    va_list tail;
    va_start(tail, request);
    ffi_test_variadic_quad *quad = va_arg(tail, ffi_test_variadic_quad *);
    va_end(tail);
    if (quad == NULL) {
        return -1;
    }
    quad->rows = (uint16_t)(fd + 1);
    quad->columns = (uint16_t)(request & 0xFFFF);
    quad->width = 640;
    quad->height = 65535;
    return 0;
}

/*
 * A fixed by-value group and a fixed int before the boundary, one promoted
 * int tail value and a by-value group result: {a + delta, b * 2, tail}.
 */
ffi_test_group_large ffi_test_variadic_group(ffi_test_memory_inner value, int32_t delta, ...) {
    ffi_test_variadic_calls++;
    va_list tail;
    va_start(tail, delta);
    int32_t extra = va_arg(tail, int);
    va_end(tail);
    ffi_test_group_large result = {(int64_t)value.a + delta, (int64_t)(value.b * 2.0), extra};
    return result;
}

/* Valid only as I(I,I)@2, deliberately unregistered: answers first + second, reads no tail. */
int32_t ffi_test_variadic_unregistered(int32_t first, int32_t second, ...) {
    ffi_test_variadic_calls++;
    return first + second;
}

/* One numbered C fact per query about the variadic fixtures; -1 when unknown. */
int64_t ffi_test_variadic_layout(int64_t query) {
    switch (query) {
    case 0: return (int64_t)sizeof(ffi_test_variadic_quad);
    case 1: return (int64_t)_Alignof(ffi_test_variadic_quad);
    case 2: return (int64_t)offsetof(ffi_test_variadic_quad, columns);
    case 3: return (int64_t)offsetof(ffi_test_variadic_quad, height);
    default: return -1;
    }
}
