// SPDX-License-Identifier: GPL-3.0-only
#include "bridge.h"

#include <android/keycodes.h>
#include <ghostty/vt.h>
#include <stdlib.h>

struct Vt {
    GhosttyTerminal terminal;
    GhosttyRenderState render;
    GhosttyRenderStateRowIterator rows;
    GhosttyRenderStateRowCells cells;
    GhosttyKeyEncoder encoder;
    GhosttyKeyEvent event;
    void *output;
    int32_t *snapshot;
    size_t capacity;
};

#define OK(call) ((call) == GHOSTTY_SUCCESS)
#define RENDER(key, out) ghostty_render_state_get(vt->render, GHOSTTY_RENDER_STATE_DATA_##key, out)
#define CELL(key, out) ghostty_render_state_row_cells_get(vt->cells, GHOSTTY_RENDER_STATE_ROW_CELLS_DATA_##key, out)
#define OPT(key, value) ghostty_terminal_set(vt->terminal, GHOSTTY_TERMINAL_OPT_##key, value)

static void reply(GhosttyTerminal terminal, void *userdata, const uint8_t *bytes, size_t len) {
    (void)terminal;
    vireo_output(userdata, bytes, len);
}

void vireo_vt_free(Vt *vt) {
    if (vt->event) ghostty_key_event_free(vt->event);
    if (vt->encoder) ghostty_key_encoder_free(vt->encoder);
    if (vt->cells) ghostty_render_state_row_cells_free(vt->cells);
    if (vt->rows) ghostty_render_state_row_iterator_free(vt->rows);
    if (vt->render) ghostty_render_state_free(vt->render);
    if (vt->terminal) ghostty_terminal_free(vt->terminal);
    free(vt->snapshot);
    free(vt);
}

Vt *vireo_vt_new(uint16_t cols, uint16_t rows, void *output) {
    Vt *vt = calloc(1, sizeof(*vt));
    if (!vt) return NULL;
    const GhosttyColorRgb foreground = { 230, 224, 242 };
    const GhosttyColorRgb background = { 18, 16, 24 };
    const GhosttyColorRgb cursor = { 207, 188, 255 };
    if (!OK(ghostty_terminal_new(NULL, &vt->terminal, cols, rows)) ||
        !OK(ghostty_render_state_new(NULL, &vt->render)) ||
        !OK(ghostty_render_state_row_iterator_new(NULL, &vt->rows)) ||
        !OK(ghostty_render_state_row_cells_new(NULL, &vt->cells)) ||
        !OK(ghostty_key_encoder_new(NULL, &vt->encoder)) ||
        !OK(ghostty_key_event_new(NULL, &vt->event)) ||
        !OK(OPT(USERDATA, output)) ||
        !OK(OPT(WRITE_PTY, (const void *)reply)) ||
        !OK(OPT(COLOR_FOREGROUND, &foreground)) ||
        !OK(OPT(COLOR_BACKGROUND, &background)) ||
        !OK(OPT(COLOR_CURSOR, &cursor))) {
        vireo_vt_free(vt);
        return NULL;
    }
    vt->output = output;
    return vt;
}

static GhosttyColorRgb rgb(int32_t color) {
    return (GhosttyColorRgb){ (uint8_t)(color >> 16), (uint8_t)(color >> 8), (uint8_t)color };
}

bool vireo_vt_theme(Vt *vt, const int32_t *colors, size_t length, int cursor_style, bool apply_cursor) {
    // colors holds foreground, background, cursor, then the 16 ANSI colors. The 256-color cube
    // and grayscale ramp keep libghostty's defaults.
    if (length < 19) return false;
    GhosttyColorRgb palette[256];
    if (!OK(ghostty_terminal_get(vt->terminal, GHOSTTY_TERMINAL_DATA_COLOR_PALETTE_DEFAULT, palette))) {
        return false;
    }
    for (size_t i = 0; i < 16; i++) palette[i] = rgb(colors[3 + i]);
    const GhosttyColorRgb foreground = rgb(colors[0]);
    const GhosttyColorRgb background = rgb(colors[1]);
    const GhosttyColorRgb cursor = rgb(colors[2]);
    const GhosttyCursorStyle style = (GhosttyCursorStyle)cursor_style;
    if (!OK(OPT(COLOR_FOREGROUND, &foreground)) || !OK(OPT(COLOR_BACKGROUND, &background)) ||
        !OK(OPT(COLOR_CURSOR, &cursor)) || !OK(OPT(COLOR_PALETTE, palette)) ||
        !OK(OPT(DEFAULT_CURSOR_STYLE, &style))) {
        return false;
    }
    // DECSCUSR 0 applies the new default shape; only sent when the preference changes so an
    // application's own cursor request is kept otherwise.
    if (apply_cursor) ghostty_terminal_vt_write(vt->terminal, (const uint8_t *)"\033[0 q", 5);
    return true;
}

void vireo_vt_feed(Vt *vt, const uint8_t *bytes, size_t length) {
    ghostty_terminal_vt_write(vt->terminal, bytes, length);
}

bool vireo_vt_resize(Vt *vt, uint16_t cols, uint16_t rows, uint32_t width, uint32_t height) {
    return OK(ghostty_terminal_resize(vt->terminal, cols, rows, width, height));
}

bool vireo_vt_scroll(Vt *vt, int rows) {
    GhosttyTerminalScrollViewport behavior = {
        .tag = rows == 0 ? GHOSTTY_TERMINAL_SCROLL_VIEWPORT_BOTTOM :
                           GHOSTTY_TERMINAL_SCROLL_VIEWPORT_DELTA,
        .value = { .delta = rows },
    };
    return OK(ghostty_terminal_scroll_viewport(vt->terminal, behavior));
}

static bool read_paste(void *userdata, GhosttyString mime, GhosttyWriter writer) {
    (void)mime;
    const GhosttyString *text = userdata;
    return text->len == 0 || writer.write(writer.userdata, text->ptr, text->len);
}

int vireo_vt_paste(Vt *vt, const uint8_t *data, size_t length, bool confirmed) {
    static const GhosttyString mime = { (const uint8_t *)"text/plain", sizeof("text/plain") - 1 };
    GhosttyString text = { data, length };
    GhosttyPaste paste = GHOSTTY_INIT_SIZED(GhosttyPaste);
    paste.location = GHOSTTY_CLIPBOARD_LOCATION_STANDARD;
    paste.source = GHOSTTY_PASTE_SOURCE_CLIPBOARD;
    paste.mimes = &mime;
    paste.mimes_len = 1;
    paste.reader = (GhosttyMimeReader){ .read = read_paste, .userdata = &text };
    paste.allow_unsafe = confirmed;
    switch (ghostty_terminal_paste(vt->terminal, &paste, NULL)) {
        case GHOSTTY_SUCCESS: return 0;
        case GHOSTTY_REJECTED: return 1;
        default: return -1;
    }
}

static GhosttyKey translate_key(int key) {
    switch (key) {
        case AKEYCODE_ENTER:
        case AKEYCODE_NUMPAD_ENTER: return GHOSTTY_KEY_ENTER;
        case AKEYCODE_DEL: return GHOSTTY_KEY_BACKSPACE;
        case AKEYCODE_FORWARD_DEL: return GHOSTTY_KEY_DELETE;
        case AKEYCODE_ESCAPE: return GHOSTTY_KEY_ESCAPE;
        case AKEYCODE_TAB: return GHOSTTY_KEY_TAB;
        case AKEYCODE_DPAD_UP: return GHOSTTY_KEY_ARROW_UP;
        case AKEYCODE_DPAD_DOWN: return GHOSTTY_KEY_ARROW_DOWN;
        case AKEYCODE_DPAD_LEFT: return GHOSTTY_KEY_ARROW_LEFT;
        case AKEYCODE_DPAD_RIGHT: return GHOSTTY_KEY_ARROW_RIGHT;
        case AKEYCODE_MOVE_HOME: return GHOSTTY_KEY_HOME;
        case AKEYCODE_MOVE_END: return GHOSTTY_KEY_END;
        case AKEYCODE_INSERT: return GHOSTTY_KEY_INSERT;
        case AKEYCODE_PAGE_UP: return GHOSTTY_KEY_PAGE_UP;
        case AKEYCODE_PAGE_DOWN: return GHOSTTY_KEY_PAGE_DOWN;
        default:
            if (key >= AKEYCODE_F1 && key <= AKEYCODE_F12) {
                return (GhosttyKey)(GHOSTTY_KEY_F1 + key - AKEYCODE_F1);
            }
            return GHOSTTY_KEY_UNIDENTIFIED;
    }
}

bool vireo_vt_key(Vt *vt, int android_key, uint16_t modifiers) {
    GhosttyKey key = translate_key(android_key);
    uint8_t bytes[128];
    size_t len;
    if (key == GHOSTTY_KEY_UNIDENTIFIED ||
        !OK(ghostty_key_encoder_set_from_terminal(vt->encoder, vt->terminal)) ||
        !OK(ghostty_key_event_set_action(vt->event, GHOSTTY_KEY_ACTION_PRESS)) ||
        !OK(ghostty_key_event_set_key(vt->event, key)) ||
        !OK(ghostty_key_event_set_mods(vt->event, modifiers)) ||
        !OK(ghostty_key_encoder_encode(vt->encoder, vt->event, bytes, sizeof(bytes), &len))) {
        return false;
    }
    vireo_output(vt->output, bytes, len);
    return true;
}

static int32_t argb(GhosttyColorRgb color) {
    return (int32_t)(0xff000000u | ((uint32_t)color.r << 16) |
                     ((uint32_t)color.g << 8) | color.b);
}

static bool reserve(Vt *vt, size_t count) {
    if (count <= vt->capacity) return true;
    if (count > 4 * 1024 * 1024) return false;
    size_t capacity = count * 2;
    int32_t *data = realloc(vt->snapshot, capacity * sizeof(*data));
    if (!data) return false;
    vt->snapshot = data;
    vt->capacity = capacity;
    return true;
}

const int32_t *vireo_vt_snapshot(Vt *vt, size_t *length) {
    uint16_t cols, rows, x = 0, y = 0;
    bool visible = false, wide = false;
    GhosttyCursorStyle cursor;
    GhosttyRenderStateColors colors = GHOSTTY_INIT_SIZED(GhosttyRenderStateColors);
    if (!OK(ghostty_render_state_update(vt->render, vt->terminal)) ||
        !OK(RENDER(COLS, &cols)) || !OK(RENDER(ROWS, &rows)) ||
        !OK(RENDER(COLORS, &colors)) ||
        !OK(RENDER(CURSOR_VISUAL_STYLE, &cursor)) ||
        !OK(RENDER(CURSOR_VISIBLE, &visible)) ||
        !OK(RENDER(ROW_ITERATOR, &vt->rows))) return NULL;

    visible = visible && OK(RENDER(CURSOR_VIEWPORT_X, &x)) && OK(RENDER(CURSOR_VIEWPORT_Y, &y));
    if (visible) RENDER(CURSOR_VIEWPORT_WIDE_TAIL, &wide);

    // Header, then one wrap flag per row followed by its cell descriptors and codepoints.
    const int32_t header[] = {
        cols, rows, argb(colors.background),
        visible ? (int32_t)y * cols + x - (wide && x > 0) : -1,
        cursor, argb(colors.cursor_has_value ? colors.cursor : colors.foreground), wide ? 2 : 1,
    };
    size_t at = sizeof(header) / sizeof(*header);
    if (!reserve(vt, at + rows + (size_t)cols * rows * 5)) return NULL;
    for (size_t i = 0; i < at; i++) vt->snapshot[i] = header[i];

    for (uint16_t row = 0; row < rows; row++) {
        GhosttyRow raw_row;
        bool wrapped;
        if (!ghostty_render_state_row_iterator_next(vt->rows) ||
            !OK(ghostty_render_state_row_get(vt->rows, GHOSTTY_RENDER_STATE_ROW_DATA_RAW, &raw_row)) ||
            !OK(ghostty_row_get(raw_row, GHOSTTY_ROW_DATA_WRAP, &wrapped)) ||
            !OK(ghostty_render_state_row_get(vt->rows, GHOSTTY_RENDER_STATE_ROW_DATA_CELLS,
                                             &vt->cells)) || !reserve(vt, at + 1)) return NULL;
        vt->snapshot[at++] = wrapped;
        for (uint16_t col = 0; col < cols; col++) {
            if (!ghostty_render_state_row_cells_next(vt->cells)) return NULL;
            GhosttyCell raw;
            GhosttyCellWide width;
            GhosttyStyle style;
            uint32_t count;
            if (!OK(CELL(RAW, &raw)) || !OK(ghostty_cell_get(raw, GHOSTTY_CELL_DATA_WIDE, &width)) ||
                !OK(CELL(STYLE, &style)) || !OK(CELL(GRAPHEMES_LEN, &count)) ||
                !reserve(vt, at + 5 + count)) return NULL;
            GhosttyColorRgb fg, bg;
            if (!OK(CELL(FG_COLOR, &fg))) fg = colors.foreground;
            if (!OK(CELL(BG_COLOR, &bg))) bg = colors.background;
            vt->snapshot[at++] = argb(style.flags & GHOSTTY_STYLE_FLAG_INVERSE ? bg : fg);
            vt->snapshot[at++] = argb(style.flags & GHOSTTY_STYLE_FLAG_INVERSE ? fg : bg);
            vt->snapshot[at++] = style.flags;
            switch (width) {
                case GHOSTTY_CELL_WIDE_WIDE: vt->snapshot[at++] = 2; break;
                case GHOSTTY_CELL_WIDE_SPACER_TAIL: vt->snapshot[at++] = 0; break;
                case GHOSTTY_CELL_WIDE_SPACER_HEAD: vt->snapshot[at++] = -1; break;
                default: vt->snapshot[at++] = 1; break;
            }
            vt->snapshot[at++] = (int32_t)count;
            if (count) {
                GhosttyCodepointBuffer graphemes = { .ptr = (uint32_t *)(vt->snapshot + at), .cap = count };
                if (!OK(CELL(GRAPHEMES_BUF, &graphemes))) return NULL;
                at += count;
            }
        }
    }
    *length = at;
    return vt->snapshot;
}
