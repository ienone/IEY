#include "media_controls.h"

#include <flutter/method_channel.h>
#include <flutter/standard_method_codec.h>
#include <systemmediatransportcontrolsinterop.h>
#include <winrt/Windows.Foundation.h>
#include <winrt/Windows.Media.h>
#include <winrt/Windows.Storage.Streams.h>

#include <algorithm>
#include <chrono>
#include <limits>
#include <optional>
#include <string>
#include <variant>

namespace {
using flutter::EncodableMap;
using flutter::EncodableValue;
using namespace winrt::Windows::Media;
using winrt::Windows::Foundation::Uri;
using winrt::Windows::Storage::Streams::RandomAccessStreamReference;
using std::chrono::milliseconds;
constexpr UINT kButton = WM_APP + 0x149;
constexpr UINT kSeek = WM_APP + 0x14a;

// StandardMessageCodec encodes small Dart ints as int32, large ones as int64.
// Guard type and presence before accessing the STL variant in no-exceptions builds.
template <class T>
const T* Field(const EncodableMap& fields, const char* key) {
  const auto it = fields.find(EncodableValue(key));
  return it == fields.end() ? nullptr : std::get_if<T>(&it->second);
}

std::optional<int64_t> Integer(const EncodableMap& fields, const char* key) {
  if (auto value = Field<int32_t>(fields, key)) return *value;
  if (auto value = Field<int64_t>(fields, key)) return *value;
  return std::nullopt;
}

winrt::hstring Text(const EncodableMap& fields, const char* key) {
  if (auto value = Field<std::string>(fields, key)) {
    return winrt::to_hstring(*value);
  }
  return {};
}

const char* Command(SystemMediaTransportControlsButton button) {
  switch (button) {
    case SystemMediaTransportControlsButton::Play:
      return "play";
    case SystemMediaTransportControlsButton::Pause:
      return "pause";
    case SystemMediaTransportControlsButton::Stop:
      return "stop";
    case SystemMediaTransportControlsButton::Next:
      return "next";
    case SystemMediaTransportControlsButton::Previous:
      return "previous";
    default:
      return nullptr;
  }
}
}  // namespace

struct MediaControls::Impl {
  flutter::MethodChannel<EncodableValue> channel;
  SystemMediaTransportControls controls{nullptr};
  SystemMediaTransportControls::ButtonPressed_revoker buttons;
  SystemMediaTransportControls::PlaybackPositionChangeRequested_revoker seeks;
  HWND window;
  WPARAM generation = 0;
  int64_t track = -1;
  bool can_seek = false;

  Impl(HWND hwnd, flutter::BinaryMessenger* messenger)
      : channel(messenger, "studio.iey.music/player",
                &flutter::StandardMethodCodec::GetInstance()),
        window(hwnd) {
    channel.SetMethodCallHandler(
        [this](const flutter::MethodCall<EncodableValue>& call,
               std::unique_ptr<flutter::MethodResult<EncodableValue>> result) {
          if (call.method_name() != "state") {
            result->NotImplemented();
            return;
          }
          try {
            const auto* args = call.arguments();
            if (!args || std::holds_alternative<std::monostate>(*args)) {
              Clear();
            } else {
              const auto* fields = std::get_if<EncodableMap>(args);
              if (!fields || !Update(*fields)) {
                result->Error("invalid_media_state");
                return;
              }
            }
            result->Success();
          } catch (const winrt::hresult_error&) {
            Clear();
            result->Error("system_media_unavailable");
          }
        });
  }

  ~Impl() {
    channel.SetMethodCallHandler(nullptr);
    Clear();
  }

  void Clear() noexcept {
    if (!controls) return;
    ++generation;
    buttons.revoke();
    seeks.revoke();
    try {
      controls.IsEnabled(false);
      controls.PlaybackStatus(MediaPlaybackStatus::Closed);
      auto display = controls.DisplayUpdater();
      display.ClearAll();
      display.Update();
    } catch (const winrt::hresult_error&) {
      // The session can already be closed during window destruction.
    }
    controls = nullptr;
    track = -1;
  }

  void Attach() {
    const auto factory = winrt::get_activation_factory<
        SystemMediaTransportControls, ISystemMediaTransportControlsInterop>();
    winrt::check_hresult(factory->GetForWindow(
        window, winrt::guid_of<SystemMediaTransportControls>(),
        winrt::put_abi(controls)));
    controls.IsPlayEnabled(true);
    controls.IsPauseEnabled(true);
    controls.IsStopEnabled(true);
    controls.IsNextEnabled(true);
    controls.IsPreviousEnabled(true);
    // No native pointers or engine references outlive the Flutter window.
    buttons = controls.ButtonPressed(
        winrt::auto_revoke,
        [hwnd = window, id = generation](auto const&, auto const& args) {
          PostMessage(hwnd, kButton, id, static_cast<LPARAM>(args.Button()));
        });
    seeks = controls.PlaybackPositionChangeRequested(
        winrt::auto_revoke,
        [hwnd = window, id = generation](auto const&, auto const& args) {
          auto position = std::chrono::duration_cast<milliseconds>(
              args.RequestedPlaybackPosition());
          PostMessage(hwnd, kSeek, id, static_cast<LPARAM>(position.count()));
        });
    controls.IsEnabled(true);
  }

  bool Update(const EncodableMap& fields) {
    const auto key = Integer(fields, "key");
    const auto duration = Integer(fields, "duration");
    const auto position = Integer(fields, "position");
    const auto seek = Field<bool>(fields, "canSeek");
    const auto playing = Field<bool>(fields, "playing");
    // WinRT converts milliseconds to 100 ns ticks.
    constexpr auto max_ms = std::numeric_limits<int64_t>::max() / 10000;
    if (!key || !duration || *duration < 0 || *duration > max_ms ||
        !position || !seek || !playing || !Field<std::string>(fields, "title")) {
      return false;
    }
    if (!controls) Attach();
    if (track != *key) {
      auto display = controls.DisplayUpdater();
      display.ClearAll();
      display.Type(MediaPlaybackType::Music);
      auto music = display.MusicProperties();
      music.Title(Text(fields, "title"));
      music.Artist(Text(fields, "artist"));
      music.AlbumTitle(Text(fields, "album"));
      const auto cover = Text(fields, "cover");
      if (!cover.empty()) {
        try {
          display.Thumbnail(RandomAccessStreamReference::CreateFromUri(Uri(cover)));
        } catch (const winrt::hresult_error&) {
          // A bad artwork URL must not disable transport commands.
        }
      }
      display.Update();
      track = *key;
    }
    can_seek = *seek;
    SystemMediaTransportControlsTimelineProperties timeline;
    timeline.StartTime(milliseconds(0));
    timeline.MinSeekTime(milliseconds(0));
    timeline.EndTime(milliseconds(*duration));
    timeline.MaxSeekTime(milliseconds(can_seek ? *duration : 0));
    timeline.Position(milliseconds(std::clamp<int64_t>(*position, 0, *duration)));
    controls.UpdateTimelineProperties(timeline);
    controls.PlaybackStatus(*playing ? MediaPlaybackStatus::Playing
                                     : MediaPlaybackStatus::Paused);
    return true;
  }
};

MediaControls::MediaControls(HWND window, flutter::BinaryMessenger* messenger)
    : impl_(std::make_unique<Impl>(window, messenger)) {}

MediaControls::~MediaControls() = default;

bool MediaControls::HandleMessage(UINT message, WPARAM wparam, LPARAM lparam) {
  if (message != kButton && message != kSeek) return false;
  if (!impl_->controls || impl_->generation != wparam) return true;
  if (message == kSeek) {
    if (impl_->can_seek) {
      impl_->channel.InvokeMethod("seek", std::make_unique<EncodableValue>(
                                             static_cast<int64_t>(lparam)));
    }
  } else if (auto command =
                 Command(static_cast<SystemMediaTransportControlsButton>(lparam))) {
    impl_->channel.InvokeMethod(command, nullptr);
  }
  return true;
}
