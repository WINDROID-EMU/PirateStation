// SPDX-License-Identifier: CC-BY-NC-ND-4.0
#pragma once

#include "recomp_net/input.h"

#include <array>
#include <atomic>
#include <cstdint>
#include <mutex>
#include <string>
#include <thread>
#include <vector>

struct RNetLanBeacon;
struct RNetSession;

namespace AndroidNetplay {

struct NetplayPadState
{
  std::uint16_t buttons = 0;
  std::uint16_t reserved = 0;
  std::array<std::uint8_t, 4> axes = {0x80, 0x80, 0x80, 0x80};
};

class NetplaySession final
{
public:
  static constexpr std::uint32_t kDefaultSessionId = 0x50534131u;

  static NetplaySession& Get();

  bool StartHost(std::uint16_t port, std::uint8_t input_delay, std::uint32_t session_id = 0);
  bool JoinHost(const std::string& endpoint, std::uint16_t bind_port, std::uint8_t input_delay,
                std::uint32_t session_id = 0);
  void Pump();
  bool TryAdmit();
  void Advance();
  bool BeginFrame(std::uint32_t core_frame);
  void EndFrame(std::uint32_t core_frame);
  void Leave();

  void SetLocalButton(int button, bool pressed);
  void SetLocalAxis(int axis, float value);
  bool GetResolvedPad(int slot, NetplayPadState* out) const;
  std::uint32_t GetSessionId() const;
  void AnnounceLanEndpoint(const std::string& endpoint);
  std::string DiscoverLanHost();

  bool NeedsHostSnapshot() const;
  void SetHostSnapshot(const std::uint8_t* data, std::size_t size);
  bool TakePendingGuestSnapshot(std::vector<std::uint8_t>* out_raw_state);
  void MarkGuestSnapshotLoaded();
  bool IsGuestSyncPending() const;

  std::string GetStatus() const;
  bool IsActive() const;

private:
  NetplaySession() = default;
  ~NetplaySession();
  NetplaySession(const NetplaySession&) = delete;
  NetplaySession& operator=(const NetplaySession&) = delete;

  void LeaveLocked();
  void StopSyncThreadsLocked();
  void HostStateServerLoop(std::uint16_t tcp_port);
  void GuestStateClientLoop(std::string host, std::uint16_t tcp_port);

  static void SampleLocal(std::uint32_t tick, RNetInputSample* out, void* context);
  static void Publish(std::uint32_t tick, const RNetInputSample* by_slot, int slots, void* context);

  mutable std::mutex m_mutex;
  RNetSession* m_session = nullptr;
  RNetLanBeacon* m_beacon_pub = nullptr;
  RNetLanBeacon* m_beacon_sub = nullptr;
  bool m_frame_in_flight = false;
  std::uint32_t m_session_id = kDefaultSessionId;
  std::uint32_t m_core_frame = 0;
  std::uint32_t m_last_published_tick = 0;
  std::uint32_t m_published_frames = 0;
  NetplayPadState m_local_pad{};
  std::array<NetplayPadState, 2> m_resolved_pads{};
  std::string m_role;
  std::string m_last_error;

  std::atomic<bool> m_sync_stop{false};
  std::thread m_sync_thread;
  int m_listen_fd = -1;
  bool m_need_host_snapshot = false;
  std::uint32_t m_host_raw_size = 0;
  std::vector<std::uint8_t> m_host_compressed_state;
  bool m_guest_sync_in_progress = false;
  bool m_guest_has_pending_state = false;
  bool m_guest_state_loaded = false;
  std::vector<std::uint8_t> m_guest_raw_state;
  std::string m_sync_status;
};

} // namespace AndroidNetplay
