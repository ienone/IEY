#include "media_controls.h"

#include <flutter/method_channel.h>
#include <flutter/standard_method_codec.h>
#include <systemmediatransportcontrolsinterop.h>
#include <winrt/Windows.Foundation.h>
#include <winrt/Windows.Media.h>
#include <winrt/Windows.Storage.Streams.h>

#include <algorithm>
#include <chrono>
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

winrt::hstring Text(const EncodableMap& fields, const char* key) {
  auto entry = fields.find(EncodableValue(key));
  if (entry != fields.end()) {
    if (auto value = std::get_if<std::string>(&entry->second)) {
      return winrt::to_hstring(*value);
    }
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
      : channel(messenger, "studio.iey.music.flutter/player",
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
            const auto* fields = std::get_if<EncodableMap>(call.arguments());
            if (fields) {
              Update(*fields);
            } else {
              Clear();
            }
            result->Success();
          } catch (const winrt::hresult_error&) {
            Clear();
            result->Error("system_media_unavailable");
          } catch (const std::exception&) {
            result->Error("invalid_media_state");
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

  void Update(const EncodableMap& fields) {
    if (!controls) Attach();
    const auto key = fields.at(EncodableValue("key")).LongValue();
    if (track != key) {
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
      track = key;
    }
    can_seek = std::get<bool>(fields.at(EncodableValue("canSeek")));
    const auto duration = fields.at(EncodableValue("duration")).LongValue();
    const auto position = fields.at(EncodableValue("position")).LongValue();
    SystemMediaTransportControlsTimelineProperties timeline;
    timeline.StartTime(milliseconds(0));
    timeline.MinSeekTime(milliseconds(0));
    timeline.EndTime(milliseconds(duration));
    timeline.MaxSeekTime(milliseconds(can_seek ? duration : 0));
    timeline.Position(milliseconds(std::clamp<int64_t>(position, 0, duration)));
    controls.UpdateTimelineProperties(timeline);
    controls.PlaybackStatus(std::get<bool>(fields.at(EncodableValue("playing")))
                                ? MediaPlaybackStatus::Playing
                                : MediaPlaybackStatus::Paused);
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
