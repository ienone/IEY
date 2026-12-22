#define MA_NO_DECODING
#define MA_NO_ENCODING
#define MA_NO_RESOURCE_MANAGER
#define MA_NO_NODE_GRAPH
#define MA_NO_ENGINE
#define MA_NO_GENERATION
#define MA_NO_NULL
#define MINIAUDIO_IMPLEMENTATION
#include "vendor/miniaudio.h"

typedef void (*render_fn)(void*, float*, ma_uint32);
typedef void (*stopped_fn)(void*);
typedef struct {
    ma_device device;
    render_fn render;
    void* user;
    stopped_fn stopped;
    void* listener;
} iey_output;

static void on_notification(const ma_device_notification* notification) {
    if (notification->type != ma_device_notification_type_stopped) return;
    iey_output* state = (iey_output*)notification->pDevice->pUserData;
    state->stopped(state->listener);
}

static void on_output(ma_device* device, void* output, const void* input, ma_uint32 frames) {
    iey_output* state = (iey_output*)device->pUserData;
    (void)input;
    state->render(state->user, (float*)output, frames);
}

ma_result iey_output_open(iey_output** out, void* user, render_fn render,
                          void* listener, stopped_fn stopped, ma_uint32 rate) {
    iey_output* state = calloc(1, sizeof(*state));
    if (!state) return MA_OUT_OF_MEMORY;
    state->render = render;
    state->user = user;
    state->listener = listener;
    state->stopped = stopped;
    ma_device_config cfg = ma_device_config_init(ma_device_type_playback);
    cfg.playback.format = ma_format_f32;
    cfg.playback.channels = 2;
    cfg.sampleRate = rate;
    cfg.dataCallback = on_output;
    cfg.notificationCallback = on_notification;
    cfg.pUserData = state;
    ma_result result = ma_device_init(NULL, &cfg, &state->device);
    if (result == MA_SUCCESS) {
        result = ma_device_start(&state->device);
        if (result != MA_SUCCESS) ma_device_uninit(&state->device);
    }
    if (result != MA_SUCCESS) { free(state); return result; }
    *out = state;
    return MA_SUCCESS;
}

void iey_output_close(iey_output* state) {
    ma_device_uninit(&state->device);
    free(state);
}

ma_result iey_converter_open(ma_data_converter** out, ma_uint32 mask, ma_uint32 from, ma_uint32 to) {
    ma_channel map[32];
    ma_uint32 count = 0;
    for (ma_uint32 bit = 0; bit < 32; ++bit) {
        if (mask & ((ma_uint32)1 << bit)) map[count++] = (ma_channel)(bit + MA_CHANNEL_FRONT_LEFT);
    }
    if (count == 1) map[0] = MA_CHANNEL_MONO;
    ma_data_converter_config cfg = ma_data_converter_config_init(ma_format_f32, ma_format_f32, count, 2, from, to);
    cfg.pChannelMapIn = map;
    ma_data_converter* converter = malloc(sizeof(*converter));
    if (!converter) return MA_OUT_OF_MEMORY;
    ma_result result = ma_data_converter_init(&cfg, NULL, converter);
    if (result != MA_SUCCESS) { free(converter); return result; }
    *out = converter;
    return MA_SUCCESS;
}

ma_result iey_converter_output_frames(const ma_data_converter* converter, ma_uint64 input_frames, ma_uint64* output_frames) {
    return ma_data_converter_get_expected_output_frame_count(converter, input_frames, output_frames);
}

ma_result iey_convert(ma_data_converter* converter, const float* in, ma_uint64* input_frames, float* out, ma_uint64* output_frames) {
    return ma_data_converter_process_pcm_frames(converter, in, input_frames, out, output_frames);
}

void iey_converter_close(ma_data_converter* converter) {
    ma_data_converter_uninit(converter, NULL);
    free(converter);
}
