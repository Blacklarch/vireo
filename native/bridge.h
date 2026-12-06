// SPDX-License-Identifier: GPL-3.0-only
#pragma once

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

typedef struct Session Session;
typedef struct Vt Vt;

// args and env are NUL-terminated strings packed back to back; args includes argv[0].
int vireo_start(uint16_t cols, uint16_t rows, uint16_t width, uint16_t height,
                const char *program, const uint8_t *args, size_t args_len,
                const uint8_t *env, size_t env_len, const char *cwd, Session **session);
int vireo_start_socket(uint16_t cols, uint16_t rows, uint16_t width, uint16_t height,
                       int fd, Session **session);
void vireo_send(Session *session, const uint8_t *data, size_t len);
bool vireo_key(Session *session, int key, uint16_t modifiers);
int vireo_resize(Session *session, uint16_t cols, uint16_t rows, uint16_t width, uint16_t height);
int vireo_pump(Session *session);
int vireo_wait(Session *session, int timeout_ms);
void vireo_wake(Session *session);
Vt *vireo_terminal(Session *session);
int vireo_pid(Session *session);
void vireo_close(Session *session);
void vireo_output(void *output, const uint8_t *data, size_t len);

bool vireo_vt_scroll(Vt *vt, int rows);
int vireo_vt_paste(Vt *vt, const uint8_t *data, size_t length, bool confirmed);
const int32_t *vireo_vt_snapshot(Vt *vt, size_t *length);
bool vireo_vt_theme(Vt *vt, const int32_t *colors, size_t length, int cursor_style, bool apply_cursor);
